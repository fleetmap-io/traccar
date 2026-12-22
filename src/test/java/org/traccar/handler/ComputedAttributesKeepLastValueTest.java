package org.traccar.handler;

import java.util.Collections;
import java.util.Date;
import java.util.List;

import org.junit.Test;
import org.traccar.TestIdentityManager;
import org.traccar.config.Config;
import org.traccar.database.IdentityManager;
import org.traccar.model.Attribute;
import org.traccar.model.Device;
import org.traccar.model.Position;

import static org.junit.Assert.assertEquals;

public class ComputedAttributesKeepLastValueTest {

    // TestIdentityManager is final, has no last position and a fixed copyAttributes, so delegate to it
    private static final class LastPositionIdentityManager implements IdentityManager {

        private final IdentityManager delegate = new TestIdentityManager();
        private Position last;

        @Override
        public long addUnknownDevice(String uniqueId) {
            return delegate.addUnknownDevice(uniqueId);
        }

        @Override
        public Device getById(long id) {
            return delegate.getById(id);
        }

        @Override
        public Device getByUniqueId(String uniqueId) throws Exception {
            return delegate.getByUniqueId(uniqueId);
        }

        @Override
        public String getDevicePassword(long id, String protocol, String defaultPassword) {
            return delegate.getDevicePassword(id, protocol, defaultPassword);
        }

        @Override
        public Position getLastPosition(long deviceId) {
            return last;
        }

        @Override
        public boolean isLatestPosition(Position position) {
            return delegate.isLatestPosition(position);
        }

        @Override
        public boolean lookupAttributeBoolean(
                long deviceId, String attributeName, boolean defaultValue, boolean lookupServer, boolean lookupConfig) {
            return delegate.lookupAttributeBoolean(deviceId, attributeName, defaultValue, lookupServer, lookupConfig);
        }

        @Override
        public String lookupAttributeString(
                long deviceId, String attributeName, String defaultValue, boolean lookupServer, boolean lookupConfig) {
            if ("processing.copyAttributes".equals(attributeName)) {
                return "ignition,fuel,odometer,driverState,fuelUsed,power,blocked,driverUniqueId";
            }
            return delegate.lookupAttributeString(deviceId, attributeName, defaultValue, lookupServer, lookupConfig);
        }

        @Override
        public int lookupAttributeInteger(
                long deviceId, String attributeName, int defaultValue, boolean lookupServer, boolean lookupConfig) {
            return delegate.lookupAttributeInteger(deviceId, attributeName, defaultValue, lookupServer, lookupConfig);
        }

        @Override
        public long lookupAttributeLong(
                long deviceId, String attributeName, long defaultValue, boolean lookupServer, boolean lookupConfig) {
            return delegate.lookupAttributeLong(deviceId, attributeName, defaultValue, lookupServer, lookupConfig);
        }

        @Override
        public double lookupAttributeDouble(
                long deviceId, String attributeName, double defaultValue, boolean lookupServer, boolean lookupConfig) {
            return delegate.lookupAttributeDouble(deviceId, attributeName, defaultValue, lookupServer, lookupConfig);
        }
    }

    private static Attribute attribute(long id, String name, String type, String expression) {
        Attribute attribute = new Attribute();
        attribute.setId(id);
        attribute.setAttribute(name);
        attribute.setType(type);
        attribute.setExpression(expression);
        return attribute;
    }

    private static final Attribute FUEL_USED = attribute(68, "fuelUsed", "number", "io107 ? io107 * 0.1 : null");

    /** What the Teltonika decoder leaves: fuelUsed from IO83, plus io107 when the packet has it. */
    private static Position decoded(long time, double io83, Integer io107) {
        Position position = new Position();
        position.setDeviceId(398960);
        position.setTime(new Date(time));
        position.set(Position.KEY_FUEL_USED, io83);
        if (io107 != null) {
            position.set("io107", io107);
        }
        return position;
    }

    private static Position process(
            ComputedAttributesHandler handler, LastPositionIdentityManager manager, List<Attribute> attributes,
            Position position) {
        handler.applyAttributes(attributes, position);
        manager.last = position;
        return position;
    }

    @Test
    public void testFuelUsedStaysOnComputedCounterWhenInputMissing() {

        LastPositionIdentityManager manager = new LastPositionIdentityManager();
        ComputedAttributesHandler handler = new ComputedAttributesHandler(new Config(), manager, null);
        List<Attribute> attributes = Collections.singletonList(FUEL_USED);

        // 74764-B-72 on 13/12: IO83 is ~808 L above IO107 * 0.1, then IO107 is missing while parked
        assertEquals(9259.1, process(handler, manager, attributes,
                decoded(1000, 10068.0, 92591)).getDouble(Position.KEY_FUEL_USED), 0.001);
        assertEquals(9259.1, process(handler, manager, attributes,
                decoded(2000, 10068.0, null)).getDouble(Position.KEY_FUEL_USED), 0.001);
        assertEquals(9259.1, process(handler, manager, attributes,
                decoded(3000, 10068.0, null)).getDouble(Position.KEY_FUEL_USED), 0.001);
        assertEquals(9259.2, process(handler, manager, attributes,
                decoded(4000, 10068.1, 92592)).getDouble(Position.KEY_FUEL_USED), 0.001);

    }

    @Test
    public void testDecoderValueStaysBeforeFirstComputedValue() {

        LastPositionIdentityManager manager = new LastPositionIdentityManager();
        ComputedAttributesHandler handler = new ComputedAttributesHandler(new Config(), manager, null);
        List<Attribute> attributes = Collections.singletonList(FUEL_USED);

        // no IO107 ever (e.g. after a restart, or a device without it): IO83 is used, not frozen
        manager.last = decoded(500, 10000.0, null);
        assertEquals(10068.0, process(handler, manager, attributes,
                decoded(1000, 10068.0, null)).getDouble(Position.KEY_FUEL_USED), 0.001);
        assertEquals(10069.0, process(handler, manager, attributes,
                decoded(2000, 10069.0, null)).getDouble(Position.KEY_FUEL_USED), 0.001);

    }

    @Test
    public void testOnlyNumberAttributesInCopyAttributes() {

        LastPositionIdentityManager manager = new LastPositionIdentityManager();
        ComputedAttributesHandler handler = new ComputedAttributesHandler(new Config(), manager, null);
        // alarm is not in copyAttributes: a computed alarm returning null must not repeat the last alarm
        List<Attribute> attributes = Collections.singletonList(
                attribute(65, "alarm", "string", "io246 ? (io246 == 1 ? \"tow\" : null) : null"));

        Position first = new Position();
        first.setDeviceId(1);
        first.setTime(new Date(1000));
        first.set("io246", 1);
        assertEquals("tow", process(handler, manager, attributes, first).getString(Position.KEY_ALARM));

        Position second = new Position();
        second.setDeviceId(1);
        second.setTime(new Date(2000));
        second.set(Position.KEY_ALARM, "powerCut");
        assertEquals("powerCut", process(handler, manager, attributes, second).getString(Position.KEY_ALARM));

    }

}
