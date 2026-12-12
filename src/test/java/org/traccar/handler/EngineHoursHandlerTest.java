package org.traccar.handler;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import io.netty.channel.ChannelHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.Test;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.database.IdentityManager;
import org.traccar.model.Attribute;
import org.traccar.model.Device;
import org.traccar.model.Position;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EngineHoursHandlerTest {

    private static Attribute attribute(long id, String name, String type, String expression) {
        Attribute attribute = new Attribute();
        attribute.setId(id);
        attribute.setAttribute(name);
        attribute.setType(type);
        attribute.setExpression(expression);
        return attribute;
    }

    private static IdentityManager mockIdentityManager(Device device, AtomicReference<Position> lastRef) {
        return (IdentityManager) Proxy.newProxyInstance(
                IdentityManager.class.getClassLoader(),
                new Class<?>[] {IdentityManager.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getById":
                            return device;
                        case "getLastPosition":
                            return lastRef.get();
                        case "lookupAttributeString":
                            return "ignition,power";
                        default:
                            return null;
                    }
                });
    }

    private static void runPipeline(Position position, ChannelHandler... handlers) {
        EmbeddedChannel channel = new EmbeddedChannel(handlers);
        try {
            channel.writeInbound(position);
            assertEquals(position, channel.readInbound());
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    public void testComputedIgnitionByVoltageAndDownstreamTripAlarm() {

        Config config = new Config();
        config.setString(Keys.PROCESSING_COMPUTED_ATTRIBUTES_DEVICE_ATTRIBUTES, "true");

        Device device = new Device();
        device.setId(1);
        device.set("ignitionVoltage", 13.0);
        device.set("minTripDistance", 5);

        AtomicReference<Position> lastRef = new AtomicReference<>();
        IdentityManager identityManager = mockIdentityManager(device, lastRef);

        List<Attribute> attributes = Arrays.asList(
                attribute(84, "ignition", "boolean", "power > ignitionVoltage"),
                attribute(78, "alarm", "string",
                        "tripDistance ? (tripDistance > minTripDistance * 1000 ? 'alarmTripDistance' : null) : null"));

        CopyAttributesHandler copy = new CopyAttributesHandler(identityManager);
        ComputedAttributesHandler computed = new ComputedAttributesHandler(config, identityManager, null) {
            @Override
            protected Position handlePosition(Position position) {
                applyAttributes(attributes, position);
                return position;
            }
        };
        EngineHoursHandler engineHours = new EngineHoursHandler(config, identityManager, null, computed) {
            @Override
            protected Collection<Attribute> getDeviceAttributes(long deviceId) {
                return attributes;
            }
        };

        // Position 1: decoder reports unwired ignition=false, power=14.2V -> computed ignition=true
        Position p1 = new Position("teltonika");
        p1.setDeviceId(1);
        p1.setTime(new Date(1_000_000L));
        p1.setSpeed(10);
        p1.set(Position.KEY_IGNITION, false);
        p1.set(Position.KEY_POWER, 14.2);
        p1.set(Position.KEY_DISTANCE, 0.0);

        runPipeline(p1, copy, engineHours, computed);
        assertTrue(p1.getBoolean(Position.KEY_IGNITION));
        lastRef.set(p1);

        // Position 2 (+60s, 6km): decoder again reports raw ignition=false, omits power (copied from p1)
        Position p2 = new Position("teltonika");
        p2.setDeviceId(1);
        p2.setTime(new Date(1_060_000L));
        p2.setSpeed(20);
        p2.set(Position.KEY_IGNITION, false);
        p2.set(Position.KEY_DISTANCE, 6000.0);

        runPipeline(p2, copy, engineHours, computed);
        assertTrue(p2.getBoolean(Position.KEY_IGNITION));
        assertEquals(60_000L, p2.getLong(Position.KEY_HOURS));
        assertEquals(60_000L, p2.getLong(Position.KEY_TRIP_TIME));
        assertEquals(6000.0, p2.getDouble(Position.KEY_TRIP_DISTANCE), 0.001);
        assertEquals("alarmTripDistance", p2.getString(Position.KEY_ALARM));
        lastRef.set(p2);

        // Position 3 (+60s): decoder omits ignition (CopyAttributes copies true), power drops to 12.2V -> false
        // EngineHoursHandler evaluates false immediately so ON->OFF interval is not overcounted
        Position p3 = new Position("teltonika");
        p3.setDeviceId(1);
        p3.setTime(new Date(1_120_000L));
        p3.setSpeed(0);
        p3.set(Position.KEY_POWER, 12.2);
        p3.set(Position.KEY_DISTANCE, 100.0);

        runPipeline(p3, copy, engineHours, computed);
        assertFalse(p3.getBoolean(Position.KEY_IGNITION));
        assertEquals(60_000L, p3.getLong(Position.KEY_HOURS));
        assertEquals(0L, p3.getLong(Position.KEY_TRIP_TIME));
        assertEquals(0.0, p3.getDouble(Position.KEY_TRIP_DISTANCE), 0.001);
        assertNull(p3.getString(Position.KEY_ALARM));

    }

    @Test
    public void testInvertedIgnitionExpressionIsNotDoubleFlipped() {

        Config config = new Config();
        Device device = new Device();
        device.setId(1);

        AtomicReference<Position> lastRef = new AtomicReference<>();
        IdentityManager identityManager = mockIdentityManager(device, lastRef);
        List<Attribute> attributes = Collections.singletonList(
                attribute(1, "ignition", "boolean", "!ignition"));

        ComputedAttributesHandler computed = new ComputedAttributesHandler(config, identityManager, null) {
            @Override
            protected Position handlePosition(Position position) {
                applyAttributes(attributes, position);
                return position;
            }
        };
        EngineHoursHandler engineHours = new EngineHoursHandler(config, identityManager, null, computed) {
            @Override
            protected Collection<Attribute> getDeviceAttributes(long deviceId) {
                return attributes;
            }
        };

        Position p1 = new Position("teltonika");
        p1.setDeviceId(1);
        p1.setTime(new Date(1_000_000L));
        p1.set(Position.KEY_IGNITION, false);
        runPipeline(p1, engineHours, computed);
        assertTrue(p1.getBoolean(Position.KEY_IGNITION));
        lastRef.set(p1);

        Position p2 = new Position("teltonika");
        p2.setDeviceId(1);
        p2.setTime(new Date(1_030_000L));
        p2.set(Position.KEY_IGNITION, false);
        runPipeline(p2, engineHours, computed);
        assertTrue(p2.getBoolean(Position.KEY_IGNITION));
        assertEquals(30_000L, p2.getLong(Position.KEY_HOURS));

    }

}
