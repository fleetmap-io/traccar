package org.traccar.forward;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;
import org.traccar.config.Config;
import org.traccar.config.Keys;

import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AmqpPositionForwarderTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private AmqpPositionForwarder.Prepared prepare(String json) throws Exception {
        JsonNode root = mapper.readTree(json);
        AmqpPositionForwarder.Prepared prepared = new AmqpPositionForwarder.Prepared(NodeJson.write(root));
        AmqpPositionForwarder.prepareIntegrations(root, prepared);
        AmqpPositionForwarder.prepareSource(root, prepared);
        return prepared;
    }

    @Test
    public void testIntegrations() throws Exception {
        AmqpPositionForwarder.Prepared prepared = prepare(
                "{\"position\":{\"attributes\":{}},\"device\":{\"attributes\":{\"integration\":\" MovUp ,, abc,\"}}}");
        assertEquals(Arrays.asList("I-movup", "I-abc"), prepared.getCc());
        assertEquals(Arrays.asList("movup", "abc"), prepared.getIntegrations());

        assertNull(prepare("{\"position\":{\"attributes\":{}},\"device\":{\"attributes\":{\"integration\":\" , \"}}}").getCc());
        assertNull(prepare("{\"position\":{\"attributes\":{}},\"device\":{\"attributes\":{\"integration\":\"\"}}}").getCc());
        assertNull(prepare("{\"position\":{\"attributes\":{}},\"device\":{\"attributes\":{}}}").getCc());
        assertNull(prepare("{\"position\":{\"attributes\":{}},\"device\":null}").getCc());
    }

    @Test
    public void testSource() throws Exception {
        // ||= 'eu-west-3': only falsy values are replaced; the message for SQS keeps the original
        AmqpPositionForwarder.Prepared prepared = prepare(
                "{\"position\":{\"attributes\":{\"speed\":1.0}},\"device\":{\"attributes\":{}}}");
        assertEquals("{\"position\":{\"attributes\":{\"speed\":1,\"source\":\"eu-west-3\"}},"
                + "\"device\":{\"attributes\":{}}}", prepared.getBody());
        assertEquals("{\"position\":{\"attributes\":{\"speed\":1}},\"device\":{\"attributes\":{}}}", prepared.getMessage());
        assertEquals("{\"position\":{\"attributes\":{\"source\":\"eu-west-3\",\"a\":1}},\"device\":{\"attributes\":{}}}",
                prepare("{\"position\":{\"attributes\":{\"source\":0,\"a\":1}},\"device\":{\"attributes\":{}}}").getBody());
        assertEquals("{\"position\":{\"attributes\":{\"source\":\"gps2\"}},\"device\":{\"attributes\":{}}}",
                prepare("{\"position\":{\"attributes\":{\"source\":\"gps2\"}},\"device\":{\"attributes\":{}}}").getBody());
    }

    @Test
    public void testFailures() throws Exception {
        // where eb-node-express threw: integration error happens before CC headers exist
        JsonNode root = mapper.readTree(
                "{\"position\":{\"attributes\":{}},\"device\":{\"attributes\":{\"integration\":5}}}");
        AmqpPositionForwarder.Prepared prepared = new AmqpPositionForwarder.Prepared(NodeJson.write(root));
        try {
            AmqpPositionForwarder.prepareIntegrations(root, prepared);
            fail();
        } catch (IllegalArgumentException expected) {
            assertNull(prepared.getCc());
        }
        // missing position.attributes fails after CC headers exist (so push-locations-queue gets it too)
        root = mapper.readTree("{\"position\":{},\"device\":{\"attributes\":{\"integration\":\"x\"}}}");
        prepared = new AmqpPositionForwarder.Prepared(NodeJson.write(root));
        AmqpPositionForwarder.prepareIntegrations(root, prepared);
        try {
            AmqpPositionForwarder.prepareSource(root, prepared);
            fail();
        } catch (IllegalArgumentException expected) {
            assertEquals(Arrays.asList("I-x"), prepared.getCc());
        }
    }

    /** Records SQS sends; fails the first {@code failures} sends to each queue. */
    private static class TestForwarder extends AmqpPositionForwarder {

        private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
        private final Map<String, Integer> failures = new HashMap<>();

        TestForwarder(Config config, Map<String, Integer> failures) {
            super(config, new ObjectMapper());
            this.failures.putAll(failures);
        }

        @Override
        protected void sendToSqs(String queueUrl, String body) {
            synchronized (failures) {
                int left = failures.getOrDefault(queueUrl, 0);
                if (left > 0) {
                    failures.put(queueUrl, left - 1);
                    throw new IllegalStateException("sqs down");
                }
            }
            sent.add(queueUrl);
        }
    }

    private static Config config(boolean positionsUrl) throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort(); // closed again: connections are refused at once
        }
        Config config = new Config();
        config.setString(Keys.FORWARD_AMQP_URL, "amqp://127.0.0.1:" + port);
        config.setString(Keys.FORWARD_AMQP_SQS_DLQ_URL, "dlq");
        if (positionsUrl) {
            config.setString(Keys.FORWARD_AMQP_SQS_POSITIONS_URL, "positions");
        }
        return config;
    }

    private static Map<String, Object> payload(String integration) throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = new ObjectMapper().readValue("{\"position\":{\"attributes\":{}},"
                + "\"device\":{\"attributes\":{\"integration\":\"" + integration + "\"}}}", Map.class);
        return payload;
    }

    @Test
    public void testMissingPositionsUrlDoesNotStopTraccar() throws Exception {
        // Traccar keeps starting; positions with integrations go only to the DLQ
        TestForwarder forwarder = new TestForwarder(config(false), Collections.emptyMap());
        forwarder.forward(payload("abc")).get(30, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList("dlq"), forwarder.sent);
    }

    @Test
    public void testBadUrlDoesNotStopTraccar() throws Exception {
        for (String url : Arrays.asList(null, "", "not a url")) {
            Config config = new Config();
            if (url != null) {
                config.setString(Keys.FORWARD_AMQP_URL, url);
            }
            config.setString(Keys.FORWARD_AMQP_SQS_DLQ_URL, "dlq");
            config.setString(Keys.FORWARD_AMQP_SQS_POSITIONS_URL, "positions");
            TestForwarder forwarder = new TestForwarder(config, Collections.emptyMap());
            forwarder.forward(payload("")).get(30, TimeUnit.SECONDS);
            assertEquals(Collections.singletonList("dlq"), forwarder.sent);
        }
    }

    @Test
    public void testBrokerDownGoesToSqs() throws Exception {
        TestForwarder forwarder = new TestForwarder(config(true), Collections.emptyMap());
        forwarder.forward(payload("")).get(30, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList("dlq"), forwarder.sent);
        forwarder.sent.clear();
        forwarder.forward(payload("abc")).get(30, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("dlq", "positions"), forwarder.sent);
    }

    @Test
    public void testSqsSendsRetriedSeparately() throws Exception {
        // the second queue fails twice: retried on its own, the DLQ gets the position only once
        Map<String, Integer> failures = new HashMap<>();
        failures.put("positions", 2);
        TestForwarder forwarder = new TestForwarder(config(true), failures);
        forwarder.forward(payload("abc")).get(30, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("dlq", "positions"), forwarder.sent);
    }

    @Test
    public void testBrokerAndSqsDownFails() throws Exception {
        // the future fails, so WebDataHandler retries the position
        Map<String, Integer> failures = new HashMap<>();
        failures.put("dlq", 3);
        TestForwarder forwarder = new TestForwarder(config(true), failures);
        try {
            forwarder.forward(payload("")).get(30, TimeUnit.SECONDS);
            fail();
        } catch (ExecutionException expected) {
            assertTrue(forwarder.sent.isEmpty());
        }
    }

}
