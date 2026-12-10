package org.traccar.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.forward.AmqpEventPublisher;
import org.traccar.model.Event;
import org.traccar.model.Position;

import javax.ws.rs.client.AsyncInvoker;
import java.util.Map;
import java.util.Set;

/**
 * Publishes events to RabbitMQ (exchange E, key PE, queue PushEvents) for the EventsProcessor, with the SQS
 * queue 'event.forward.sqsFallbackUrl' as fallback. Same message body and same filter as
 * {@link SqsEventForwarder}, so going back is only 'event.forward.type' sqs.
 */
public class AmqpEventForwarder extends EventForwarder {

    private static final Logger LOGGER = LoggerFactory.getLogger(AmqpEventForwarder.class);

    private final AmqpEventPublisher publisher;

    public AmqpEventForwarder() {
        publisher = new AmqpEventPublisher(Context.getConfig());
    }

    @Override
    protected void executeRequest(
            Event event, Position position, Set<Long> users, Set<Long> notifications, AsyncInvoker invoker) {
        if (SqsEventForwarder.ignored(event.getType())) {
            return;
        }
        Map<String, Object> payload = preparePayload(event, position, users, notifications);
        String body;
        try {
            body = Context.getObjectMapper().writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            LOGGER.error("AMQP event forward serialization error", e);
            return;
        }
        publisher.publish(body, event.getDeviceId(), event.getType());
    }

}
