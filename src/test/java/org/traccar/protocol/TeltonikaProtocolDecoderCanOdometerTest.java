package org.traccar.protocol;

import org.junit.After;
import org.junit.Test;
import org.traccar.Context;
import org.traccar.ProtocolTest;
import org.traccar.TestIdentityManager;
import org.traccar.database.IdentityManager;
import org.traccar.model.Device;
import org.traccar.model.Position;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class TeltonikaProtocolDecoderCanOdometerTest extends ProtocolTest {

    // TestIdentityManager is final and has no last position, so delegate to it and answer getLastPosition
    private static final class LastPositionIdentityManager implements IdentityManager {

        private final IdentityManager delegate = new TestIdentityManager();
        private final Position last;
        private final String odometerSource;

        LastPositionIdentityManager(Position last, String odometerSource) {
            this.last = last;
            this.odometerSource = odometerSource;
        }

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
            if ("odometerSource".equals(attributeName) && odometerSource != null) {
                return odometerSource;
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

    // IO16 = 0x00FAC335, IO87 = 1677721500 (CAN "not available")
    private static final String SENTINEL =
            "00000000000000388e010000019abd75b80000fb78550013f7b1c0003200000a000000000003000100ef0000000002001000fac335005763ffff9c00000000010000e696";

    // same record with a valid IO87 = 0x087AB7D4 (142,260,180 m)
    private static final String VALID_CAN = SENTINEL.replace("005763ffff9c", "0057087ab7d4");

    // VALID_CAN at 50 km/h (speed 0x0032)
    private static final String MOVING_CAN = VALID_CAN.replace("003200000a0000", "003200000a0032");

    private static Position last(long odometer, long io16) {
        Position position = new Position();
        position.set(Position.KEY_ODOMETER, odometer);
        position.set("io16", io16);
        return position;
    }

    @SuppressWarnings("unchecked")
    private Position decode(Position last) throws Exception {
        return decode(last, null, SENTINEL);
    }

    @SuppressWarnings("unchecked")
    private Position decode(Position last, String odometerSource, String data) throws Exception {
        Context.init(new LastPositionIdentityManager(last, odometerSource), Context.getMediaManager());
        TeltonikaProtocolDecoder decoder = new TeltonikaProtocolDecoder(null, false);
        verifyNull(decoder, binary("000F313233343536373839303132333435"));
        return ((List<Position>) decoder.decode(null, null, binary(data))).get(0);
    }

    @After
    public void tearDown() {
        Context.init(new TestIdentityManager(), Context.getMediaManager());
        TeltonikaProtocolDecoder.clearCanOdometerDevices();
    }

    @Test
    public void testInvalidCanAfterCanOdometerDropsIo16() throws Exception {
        // last position used CAN (odometer != io16): drop the IO16 fallback, copyAttributes keeps the CAN value
        Position position = decode(last(142015060L, 0x00FAC335L));
        assertFalse(position.getAttributes().containsKey(Position.KEY_ODOMETER));
        assertEquals(0x63FFFF9CL, position.getLong("io87Invalid"));
        assertEquals(0x00FAC335L, position.getLong("io16"));
    }

    @Test
    public void testInvalidCanWithoutCanKeepsIo16() throws Exception {
        // last position's odometer was IO16 (no CAN on this device): keep IO16
        assertEquals(0x00FAC335L, decode(last(0x00FAC335L, 0x00FAC335L)).getLong(Position.KEY_ODOMETER));
        // no last position: keep IO16
        assertEquals(0x00FAC335L, decode(null).getLong(Position.KEY_ODOMETER));
    }

    @Test
    public void testCanOdometerSourceNeverUsesIo16() throws Exception {
        // odometerSource=can: even when the last position was on IO16, IO16 never becomes the odometer
        Position position = decode(last(0x00FAC335L, 0x00FAC335L), "can", SENTINEL);
        assertFalse(position.getAttributes().containsKey(Position.KEY_ODOMETER));
        assertEquals(0x00FAC335L, position.getLong("io16"));
        position = decode(null, "can", SENTINEL);
        assertFalse(position.getAttributes().containsKey(Position.KEY_ODOMETER));
    }

    @Test
    public void testCanOdometerSourceUsesValidIo87() throws Exception {
        assertEquals(0x087AB7D4L, decode(null, "can", VALID_CAN).getLong(Position.KEY_ODOMETER));
        // without the flag a valid IO87 still wins over IO16
        assertEquals(0x087AB7D4L, decode(null, null, VALID_CAN).getLong(Position.KEY_ODOMETER));
    }

    @Test
    public void testValidIo87WhileMovingFlagsDevice() throws Exception {
        // a valid IO87 while moving: from then on IO16 never becomes the odometer, even with no CAN last position
        assertEquals(0x087AB7D4L, decode(null, null, MOVING_CAN).getLong(Position.KEY_ODOMETER));
        Position position = decode(last(0x00FAC335L, 0x00FAC335L), null, SENTINEL);
        assertFalse(position.getAttributes().containsKey(Position.KEY_ODOMETER));
        assertEquals(0x00FAC335L, position.getLong("io16"));
        assertFalse(decode(null, null, SENTINEL).getAttributes().containsKey(Position.KEY_ODOMETER));
        // valid IO87 still used
        assertEquals(0x087AB7D4L, decode(null, null, VALID_CAN).getLong(Position.KEY_ODOMETER));
    }

    @Test
    public void testValidIo87WhileParkedDoesNotFlagDevice() throws Exception {
        // parked (e.g. wake-up value): not flagged, IO16 fallback still applies for a device last on IO16
        assertEquals(0x087AB7D4L, decode(null, null, VALID_CAN).getLong(Position.KEY_ODOMETER));
        assertEquals(0x00FAC335L, decode(last(0x00FAC335L, 0x00FAC335L), null, SENTINEL).getLong(Position.KEY_ODOMETER));
    }

}
