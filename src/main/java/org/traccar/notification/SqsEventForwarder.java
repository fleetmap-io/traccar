package org.traccar.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.model.Event;
import org.traccar.model.Position;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

import javax.ws.rs.client.AsyncInvoker;
import javax.ws.rs.client.Entity;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sends events straight to an SQS queue (event.forward.url = queue URL) instead of POSTing them
 * to eb-node-express /push, which only filtered device* events and put the rest on this same queue.
 * The message body is the same JSON the json forwarder posts (same ObjectMapper), so the consumer
 * (Lambda event-and-locations-consumer) needs no change.
 *
 * On SQS failure, falls back to HTTP POST at event.forward.sqs.fallbackUrl (the previous
 * event.forward.url) when that key is set.
 *
 * Credentials come from the AWS default chain (AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY env vars
 * or ~/.aws/credentials); only sqs:SendMessage on the queue is needed.
 */
public class SqsEventForwarder extends EventForwarder {

    private static final Logger LOGGER = LoggerFactory.getLogger(SqsEventForwarder.class);

    private final String queueUrl;
    private final String fallbackUrl;
    private final SqsClient sqs;
    private final ExecutorService executor;

    public SqsEventForwarder() {
        queueUrl = Context.getConfig().getString("event.forward.url");
        fallbackUrl = Context.getConfig().getString("event.forward.sqs.fallbackUrl");
        sqs = SqsClient.builder()
                .region(Region.of(Context.getConfig().getString("event.forward.sqs.region", "us-east-1")))
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        executor = Executors.newFixedThreadPool(Context.getConfig().getInteger("event.forward.sqs.threads", 4));
    }

    // same filter eb-node-express /push applied before sending to SQS
    static boolean ignored(String type) {
        if (type == null) {
            return false;
        }
        switch (type) {
            case Event.TYPE_DEVICE_ONLINE:
            case Event.TYPE_DEVICE_OFFLINE:
            case Event.TYPE_DEVICE_MOVING:
            case Event.TYPE_DEVICE_STOPPED:
            case Event.TYPE_DEVICE_UNKNOWN:
                return true;
            default:
                return false;
        }
    }

    @Override
    protected void executeRequest(
            Event event, Position position, Set<Long> users, Set<Long> notifications, AsyncInvoker invoker) {
        if (ignored(event.getType())) {
            return;
        }
        Map<String, Object> payload = preparePayload(event, position, users, notifications);
        String body;
        try {
            body = Context.getObjectMapper().writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            LOGGER.error("SQS event forward serialization error", e);
            return;
        }
        executor.execute(() -> {
            try {
                sqs.sendMessage(SendMessageRequest.builder().queueUrl(queueUrl).messageBody(body).build());
            } catch (Exception e) {
                LOGGER.error("SQS event forward error: device {} type {}: {}",
                        event.getDeviceId(), event.getType(), e.getMessage());
                fallbackHttp(event, payload);
            }
        });
    }

    private void fallbackHttp(Event event, Map<String, Object> payload) {
        if (fallbackUrl == null || fallbackUrl.isEmpty()) {
            return;
        }
        try {
            Context.getClient().target(fallbackUrl).request().async().post(Entity.json(payload));
            LOGGER.error("SQS event forward fell back to HTTP {} for device {} type {}",
                    fallbackUrl, event.getDeviceId(), event.getType());
        } catch (Exception e) {
            LOGGER.error("SQS HTTP fallback error: device {} type {}: {}",
                    event.getDeviceId(), event.getType(), e.getMessage());
        }
    }

}
