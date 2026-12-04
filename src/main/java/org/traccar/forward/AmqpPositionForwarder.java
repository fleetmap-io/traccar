package org.traccar.forward;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ConfirmListener;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Publishes positions to RabbitMQ the way eb-node-express /pushPositions did, so it can be switched off
 * without any change for the consumers (RabbitProcessor, integration queues):
 *
 * <ol>
 * <li>device.attributes.integration ("a, B") gives CC headers [I-a, I-b], and queues i-a, i-b bound to
 * exchange E with keys I-a, I-b are declared (once per process);</li>
 * <li>position.attributes.source is set to 'eu-west-3' when falsy;</li>
 * <li>the message (same JSON text as Node's JSON.stringify) is published to exchange E, key P, persistent,
 * and only counts as sent once the broker confirms it; one more attempt on a fresh connection;</li>
 * <li>if anything above fails, the original message goes to SQS rabbit-dlq and, when CC headers were set,
 * also to push-locations-queue; only if SQS fails too is the position reported as failed, so Traccar's
 * forward.retry kicks in (as with an HTTP 500 from eb-node-express).</li>
 * </ol>
 *
 * Like eb-node-express, every (re)connection declares exchange E (direct), queues Positions and Events with
 * their z_dead_ dead-letter queues, and the P / E bindings.
 */
public class AmqpPositionForwarder {

    private static final Logger LOGGER = LoggerFactory.getLogger(AmqpPositionForwarder.class);

    private static final String EXCHANGE = "E";
    private static final String POSITIONS_KEY = "P";
    private static final String DEFAULT_SOURCE = "eu-west-3";
    private static final int ATTEMPTS = 2;
    private static final int SQS_ATTEMPTS = 3;
    private static final long SQS_RETRY_DELAY = 200;

    private final ObjectMapper objectMapper;
    private final ConnectionFactory factory;
    // a bad URL must not stop Traccar from starting: positions then go to the SQS fallback
    private final IOException configError;
    private final String connectionName;
    private final String sqsDlqUrl;
    private final String sqsPositionsUrl;
    private final SqsClient sqs;

    // all channel work happens on this thread, in arrival order
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "amqp-position-forwarder");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService fallbackExecutor;

    private final Set<String> integrationQueues = new HashSet<>();
    private final ConcurrentNavigableMap<Long, CompletableFuture<Void>> unconfirmed = new ConcurrentSkipListMap<>();
    private Connection connection;
    private Channel channel;

    public AmqpPositionForwarder(Config config, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        factory = new ConnectionFactory();
        IOException error = null;
        try {
            // separate from forward.url (the eb-node-express URL), so rolling back is only forward.type
            factory.setUri(config.getString(Keys.FORWARD_AMQP_URL));
        } catch (Exception e) {
            error = new IOException("forward.amqp.url missing or invalid", e);
            LOGGER.error("{}: positions will go to the SQS fallback", error.getMessage());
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
        // reconnect ourselves on the next message, as eb-node-express did
        factory.setAutomaticRecoveryEnabled(false);
        factory.setConnectionTimeout(10000);
        connectionName = config.getString(Keys.FORWARD_AMQP_CONNECTION_NAME, "traccar-positions");

        sqsDlqUrl = config.getString(Keys.FORWARD_AMQP_SQS_DLQ_URL);
        String positionsUrl = config.getString(Keys.FORWARD_AMQP_SQS_POSITIONS_URL);
        if (positionsUrl == null || positionsUrl.isEmpty()) {
            positionsUrl = null;
        }
        sqsPositionsUrl = positionsUrl;
        if (sqsDlqUrl != null && !sqsDlqUrl.isEmpty()) {
            if (sqsPositionsUrl == null) {
                // not a reason to stop Traccar: the DLQ still gets every failed position
                LOGGER.error("forward.amqp.sqsPositionsUrl not set: failed positions of devices with integrations"
                        + " will go only to the DLQ");
            }
        }
        sqs = createSqsClient(config);
        int threads = config.getInteger(Keys.FORWARD_AMQP_SQS_THREADS, 4);
        fallbackExecutor = Executors.newFixedThreadPool(threads > 0 ? threads : 4);
    }

    private SqsClient createSqsClient(Config config) {
        if (sqsDlqUrl == null || sqsDlqUrl.isEmpty()) {
            LOGGER.error("forward.amqp.sqsDlqUrl not set: positions that fail to publish will only be retried");
            return null;
        }
        try {
            String region = config.getString(Keys.FORWARD_AMQP_SQS_REGION, "us-east-1");
            return SqsClient.builder()
                    .region(Region.of(region.isEmpty() ? "us-east-1" : region))
                    .httpClientBuilder(UrlConnectionHttpClient.builder())
                    .build();
        } catch (RuntimeException e) {
            // not a reason to stop Traccar: positions that fail to publish are then only retried
            LOGGER.error("SQS client not created, positions that fail to publish will only be retried: {}",
                    describe(e));
            return null;
        }
    }

    /** Serializes now (the Position object keeps changing in the pipeline) and publishes asynchronously. */
    public CompletableFuture<Void> forward(Map<String, Object> payload) {
        JsonNode root;
        try {
            root = objectMapper.readTree(objectMapper.writeValueAsString(payload));
        } catch (IOException e) {
            CompletableFuture<Void> failed = new CompletableFuture<>();
            failed.completeExceptionally(e);
            return failed;
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        executor.execute(() -> process(root, result));
        return result;
    }

    /** What /pushPositions does with JSON.parse(body), in the same order (failures included). */
    static final class Prepared {
        private final String message; // JSON.stringify(req.body) before any change: what goes to SQS
        private List<String> cc; // rabbitHeaders.CC, null when there are none
        private List<String> integrations = Collections.emptyList();
        private String body; // what goes to RabbitMQ

        Prepared(String message) {
            this.message = message;
        }

        String getMessage() {
            return message;
        }

        List<String> getCc() {
            return cc;
        }

        List<String> getIntegrations() {
            return integrations;
        }

        String getBody() {
            return body;
        }
    }

    static Prepared prepareIntegrations(JsonNode root, Prepared prepared) {
        JsonNode device = root.get("device");
        if (truthy(device)) {
            JsonNode attributes = device.get("attributes");
            if (attributes == null || attributes.isNull()) {
                throw new IllegalArgumentException("device.attributes missing");
            }
            JsonNode integration = attributes.get("integration");
            if (truthy(integration)) {
                if (!integration.isTextual()) {
                    throw new IllegalArgumentException("device.attributes.integration is not a string");
                }
                List<String> integrations = new ArrayList<>();
                for (String item : integration.textValue().split(",", -1)) {
                    String name = jsTrim(item).toLowerCase(Locale.ROOT);
                    if (!name.isEmpty()) {
                        integrations.add(name);
                    }
                }
                if (!integrations.isEmpty()) {
                    List<String> cc = new ArrayList<>();
                    for (String name : integrations) {
                        cc.add("I-" + name);
                    }
                    prepared.cc = cc;
                    prepared.integrations = integrations;
                }
            }
        }
        return prepared;
    }

    static void prepareSource(JsonNode root, Prepared prepared) {
        JsonNode position = root.get("position");
        JsonNode attributes = position == null ? null : position.get("attributes");
        if (attributes == null || attributes.isNull()) {
            throw new IllegalArgumentException("position.attributes missing");
        }
        if (attributes.isObject() && !truthy(attributes.get("source"))) {
            ((ObjectNode) attributes).put("source", DEFAULT_SOURCE);
        }
        prepared.body = NodeJson.write(root);
    }

    private void process(JsonNode root, CompletableFuture<Void> result) {
        Prepared prepared = new Prepared(NodeJson.write(root));
        try {
            prepareIntegrations(root, prepared);
            for (String integration : prepared.getIntegrations()) {
                ensureIntegrationQueue(integration);
            }
            prepareSource(root, prepared);
        } catch (Exception e) {
            fallback(prepared, e, result);
            return;
        }
        publish(prepared, 1, result);
    }

    private void publish(Prepared prepared, int attempt, CompletableFuture<Void> result) {
        CompletableFuture<Void> confirmed;
        try {
            confirmed = publish(prepared.getBody().getBytes(StandardCharsets.UTF_8), prepared.getCc());
        } catch (Exception e) {
            confirmed = new CompletableFuture<>();
            confirmed.completeExceptionally(e);
        }
        confirmed.whenCompleteAsync((ignored, error) -> {
            if (error == null) {
                result.complete(null);
            } else if (attempt < ATTEMPTS) {
                disconnect(); // next attempt on a fresh connection, like reCreateChannel
                publish(prepared, attempt + 1, result);
            } else {
                disconnect();
                fallback(prepared, error, result);
            }
        }, executor);
    }

    private CompletableFuture<Void> publish(byte[] body, List<String> cc) throws IOException {
        Channel current = channel();
        AMQP.BasicProperties.Builder properties = new AMQP.BasicProperties.Builder().deliveryMode(2);
        if (cc != null) {
            Map<String, Object> headers = new HashMap<>();
            headers.put("CC", cc);
            properties.headers(headers);
        }
        CompletableFuture<Void> confirmed = new CompletableFuture<>();
        long sequence = current.getNextPublishSeqNo();
        unconfirmed.put(sequence, confirmed);
        try {
            current.basicPublish(EXCHANGE, POSITIONS_KEY, properties.build(), body);
        } catch (IOException | RuntimeException e) {
            unconfirmed.remove(sequence);
            throw e;
        }
        return confirmed;
    }

    private void fallback(Prepared prepared, Throwable error, CompletableFuture<Void> result) {
        if (sqs == null) {
            result.completeExceptionally(error);
            return;
        }
        fallbackExecutor.execute(() -> {
            try {
                // each send retried on its own, so a failure of the second does not send the first again
                sendToSqsWithRetry(sqsDlqUrl, prepared.getMessage());
                if (prepared.getCc() != null && sqsPositionsUrl != null) {
                    sendToSqsWithRetry(sqsPositionsUrl, prepared.getMessage());
                }
                LOGGER.error("AMQP position forward failed, sent to SQS: {}", describe(error));
                result.complete(null);
            } catch (Exception e) {
                LOGGER.error("AMQP position forward failed and SQS fallback failed: {} / {}",
                        describe(error), describe(e));
                result.completeExceptionally(e);
            }
        });
    }

    private void sendToSqsWithRetry(String queueUrl, String body) throws InterruptedException {
        for (int attempt = 1;; attempt++) {
            try {
                sendToSqs(queueUrl, body);
                return;
            } catch (RuntimeException e) {
                if (attempt >= SQS_ATTEMPTS) {
                    throw e;
                }
                Thread.sleep(SQS_RETRY_DELAY * attempt);
            }
        }
    }

    protected void sendToSqs(String queueUrl, String body) {
        sqs.sendMessage(SendMessageRequest.builder().queueUrl(queueUrl).messageBody(body).build());
    }

    private void ensureIntegrationQueue(String integration) throws IOException {
        String queue = "i-" + integration;
        if (integrationQueues.contains(queue)) {
            return;
        }
        Channel current = channel();
        try {
            current.queueDeclare(queue, true, false, false, null);
            current.queueBind(queue, EXCHANGE, "I-" + integration);
        } catch (IOException | RuntimeException e) {
            disconnect(); // a failed declaration closes the channel
            throw e;
        }
        integrationQueues.add(queue);
    }

    private Channel channel() throws IOException {
        if (configError != null) {
            throw configError;
        }
        if (channel != null && channel.isOpen()) {
            return channel;
        }
        disconnect();
        try {
            connection = factory.newConnection(connectionName);
            connection.addBlockedListener(
                    reason -> LOGGER.error("AMQP connection blocked: {}", reason),
                    () -> LOGGER.error("AMQP connection unblocked"));
            Channel created = connection.createChannel();
            created.confirmSelect();
            created.addConfirmListener(new ConfirmListener() {
                @Override
                public void handleAck(long sequence, boolean multiple) {
                    confirm(sequence, multiple, null);
                }

                @Override
                public void handleNack(long sequence, boolean multiple) {
                    confirm(sequence, multiple, new IOException("message nacked by broker"));
                }
            });
            created.addShutdownListener(cause -> {
                if (!cause.isInitiatedByApplication()) {
                    LOGGER.error("AMQP channel closed: {}", cause.getMessage());
                }
                failUnconfirmed(cause);
            });
            declareQueues(created);
            channel = created;
            return channel;
        } catch (Exception e) {
            disconnect();
            throw e instanceof IOException ? (IOException) e : new IOException("AMQP connect failed", e);
        }
    }

    // rabbit.js createQueues(): E direct; Positions/P and Events/E, each dead-lettering to z_dead_<queue>
    private static void declareQueues(Channel channel) throws IOException {
        channel.exchangeDeclare(EXCHANGE, BuiltinExchangeType.DIRECT, true, false, null);
        declareQueue(channel, "Positions", POSITIONS_KEY);
        declareQueue(channel, "Events", "E");
    }

    private static void declareQueue(Channel channel, String queue, String routingKey) throws IOException {
        String deadLetter = "z_dead_" + queue;
        channel.queueDeclare(deadLetter, true, false, false, null);
        Map<String, Object> arguments = new HashMap<>();
        arguments.put("x-dead-letter-exchange", "");
        arguments.put("x-dead-letter-routing-key", deadLetter);
        channel.queueDeclare(queue, true, false, false, arguments);
        channel.queueBind(queue, EXCHANGE, routingKey);
    }

    private void confirm(long sequence, boolean multiple, Exception error) {
        Map<Long, CompletableFuture<Void>> confirmed = multiple
                ? unconfirmed.headMap(sequence, true)
                : unconfirmed.subMap(sequence, true, sequence, true);
        for (CompletableFuture<Void> future : confirmed.values()) {
            if (error == null) {
                future.complete(null);
            } else {
                future.completeExceptionally(error);
            }
        }
        confirmed.clear();
    }

    private void failUnconfirmed(Exception cause) {
        for (Long sequence : unconfirmed.keySet()) {
            CompletableFuture<Void> future = unconfirmed.remove(sequence);
            if (future != null) {
                future.completeExceptionally(cause);
            }
        }
    }

    private void disconnect() {
        Connection current = connection;
        connection = null;
        channel = null;
        if (current != null) {
            current.abort(1000);
        }
        failUnconfirmed(new IOException("AMQP connection closed"));
    }

    private static String describe(Throwable error) {
        Throwable cause = error;
        while ((cause.getMessage() == null || cause instanceof java.util.concurrent.CompletionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
    }

    static boolean truthy(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return false;
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            double value = node.doubleValue();
            return value != 0 && !Double.isNaN(value);
        }
        if (node.isTextual()) {
            return !node.textValue().isEmpty();
        }
        return true;
    }

    /** String.prototype.trim: ECMAScript WhiteSpace and LineTerminator characters. */
    static String jsTrim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && jsWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && jsWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean jsWhitespace(char c) {
        switch (c) {
            case '\t':
            case '\n':
            case '\u000B':
            case '\f':
            case '\r':
            case ' ':
            case ' ':
            case ' ':
            case ' ':
            case ' ':
            case ' ':
            case ' ':
            case '　':
            case '﻿':
                return true;
            default:
                return c >= ' ' && c <= ' ';
        }
    }

}
