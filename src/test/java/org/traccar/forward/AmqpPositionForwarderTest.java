package org.traccar.forward;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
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

}
