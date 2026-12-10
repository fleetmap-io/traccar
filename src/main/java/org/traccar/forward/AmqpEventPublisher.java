package org.traccar.forward;

import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.MessageProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Publishes event messages (the JSON the event forwarder builds) to RabbitMQ exchange E, routing key PE,
 * queue PushEvents, where the EventsProcessor reads them.
 *
 * <p>A message counts as sent once the broker confirms it; one more attempt is made on a fresh connection.
 * If both fail, the message goes to the SQS fallback queue (read by the EventsProcessor too); only if SQS
 * also fails (3 attempts) is the event logged as an error and dropped.
 *
 * <p>After a failed attempt, Rabbit is left alone for a few seconds and events go straight to SQS, so a
 * broker that does not answer cannot build up a backlog of connection timeouts.
 *
 * <p>Configuration problems never stop Traccar: they are logged and events go to the fallback.
 */
public class AmqpEventPublisher {

    private static final Logger LOGGER = LoggerFactory.getLogger(AmqpEventPublisher.class);

    static final String EXCHANGE = "E";
    static final String ROUTING_KEY = "PE";
    static final String QUEUE = "PushEvents";
    static final String DEAD_QUEUE = "z_dead_" + QUEUE;

    private static final int ATTEMPTS = 2;
    private static final long CONFIRM_TIMEOUT = 5000;
    private static final long PAUSE_AFTER_FAILURE = 5000;
    private static final int SQS_ATTEMPTS = 3;
    private static final long SQS_RETRY_DELAY = 200;

    private final ConnectionFactory factory;
    private final IOException configError;
    private final String connectionName;
    private final String fallbackUrl;
    private final SqsClient sqs;

    // all channel work happens on this thread, in arrival order
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "amqp-event-publisher");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService fallbackExecutor;

    private Connection connection;
    private Channel channel;
    private long pausedUntil;

    public AmqpEventPublisher(Config config) {
        factory = new ConnectionFactory();
        IOException error = null;
        try {
            // same broker and credentials as the position forwarder
            factory.setUri(config.getString(Keys.FORWARD_AMQP_URL));
        } catch (Exception e) {
            error = new IOException("forward.amqp.url missing or invalid", e);
            LOGGER.error("{}: events will go to the SQS fallback", error.getMessage());
        }
        configError = error;
        String username = config.getString(Keys.FORWARD_AMQP_USERNAME);
        if (username != null && !username.isEmpty()) {
            factory.setUsername(username);
        }
        String password = config.getString(Keys.FORWARD_AMQP_PASSWORD);
        if (password != null && !password.isEmpty()) {
            factory.setPassword(password);
        }
        factory.setAutomaticRecoveryEnabled(false);
        factory.setConnectionTimeout(10000);
        connectionName = "traccar-events";

        String url = config.getString(Keys.EVENT_FORWARD_SQS_FALLBACK_URL);
        fallbackUrl = url == null || url.isEmpty() ? null : url;
        sqs = createSqsClient(config);
        // daemon threads, like the publisher thread, so they never keep the JVM alive
        fallbackExecutor = Executors.newFixedThreadPool(4, r -> {
            Thread thread = new Thread(r, "amqp-event-sqs-fallback");
            thread.setDaemon(true);
            return thread;
        });
    }

    private SqsClient createSqsClient(Config config) {
        if (fallbackUrl == null) {
            LOGGER.error("event.forward.sqsFallbackUrl not set: events that fail to publish will be dropped");
            return null;
        }
        try {
            String region = config.getString(Keys.FORWARD_AMQP_SQS_REGION, "us-east-1");
            return SqsClient.builder()
                    .region(Region.of(region.isEmpty() ? "us-east-1" : region))
                    .httpClientBuilder(UrlConnectionHttpClient.builder())
                    .build();
        } catch (RuntimeException e) {
            LOGGER.error("SQS client not created, events that fail to publish will be dropped: {}", describe(e));
            return null;
        }
    }

    /** Publishes asynchronously; never throws. */
    public void publish(String body, long deviceId, String type) {
        executor.execute(() -> process(body, deviceId, type));
    }

    private void process(String body, long deviceId, String type) {
        Exception error = configError;
        if (error == null && System.currentTimeMillis() < pausedUntil) {
            error = new IOException("AMQP paused after a recent failure");
        }
        if (error == null) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
                try {
                    Channel current = channel();
                    current.basicPublish(EXCHANGE, ROUTING_KEY, MessageProperties.PERSISTENT_BASIC, bytes);
                    current.waitForConfirmsOrDie(CONFIRM_TIMEOUT);
                    return;
                } catch (Exception e) {
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    disconnect(); // next attempt on a fresh connection
                    error = e;
                }
            }
            pausedUntil = System.currentTimeMillis() + PAUSE_AFTER_FAILURE;
        }
        fallback(body, deviceId, type, error);
    }

    private void fallback(String body, long deviceId, String type, Exception error) {
        if (sqs == null) {
            LOGGER.error("AMQP event forward failed, event dropped: device {} type {}: {}",
                    deviceId, type, describe(error));
            return;
        }
        fallbackExecutor.execute(() -> {
            for (int attempt = 1;; attempt++) {
                try {
                    sendToSqs(fallbackUrl, body);
                    LOGGER.warn("AMQP event forward failed, sent to SQS: device {} type {}: {}",
                            deviceId, type, describe(error));
                    return;
                } catch (RuntimeException e) {
                    if (attempt >= SQS_ATTEMPTS) {
                        LOGGER.error("AMQP event forward failed and SQS fallback failed, event dropped:"
                                + " device {} type {}: {} / {}", deviceId, type, describe(error), describe(e));
                        return;
                    }
                }
                try {
                    Thread.sleep(SQS_RETRY_DELAY * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
    }

    protected void sendToSqs(String queueUrl, String body) {
        sqs.sendMessage(SendMessageRequest.builder().queueUrl(queueUrl).messageBody(body).build());
    }

    private Channel channel() throws IOException {
        if (channel != null && channel.isOpen()) {
            return channel;
        }
        disconnect();
        try {
            connection = factory.newConnection(connectionName);
            connection.addBlockedListener(
                    reason -> LOGGER.error("AMQP events connection blocked: {}", reason),
                    () -> LOGGER.error("AMQP events connection unblocked"));
            Channel created = connection.createChannel();
            created.confirmSelect();
            declareQueue(created);
            channel = created;
            return channel;
        } catch (Exception e) {
            disconnect();
            throw e instanceof IOException ? (IOException) e : new IOException("AMQP connect failed", e);
        }
    }

    // same declaration as the EventsProcessor, so whichever starts first creates them
    private static void declareQueue(Channel channel) throws IOException {
        channel.exchangeDeclare(EXCHANGE, BuiltinExchangeType.DIRECT, true, false, null);
        channel.queueDeclare(DEAD_QUEUE, true, false, false, null);
        Map<String, Object> arguments = new HashMap<>();
        arguments.put("x-dead-letter-exchange", "");
        arguments.put("x-dead-letter-routing-key", DEAD_QUEUE);
        channel.queueDeclare(QUEUE, true, false, false, arguments);
        channel.queueBind(QUEUE, EXCHANGE, ROUTING_KEY);
    }

    private void disconnect() {
        Connection current = connection;
        connection = null;
        channel = null;
        if (current != null) {
            current.abort(1000);
        }
    }

    private static String describe(Throwable error) {
        Throwable cause = error;
        while (cause.getMessage() == null && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
    }

}
