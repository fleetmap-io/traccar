package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import org.junit.Test;
import org.traccar.ProtocolTest;
import org.traccar.model.Position;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class InosatProtocolDecoderTest extends ProtocolTest {

    // protocol 4.3 batch: location (type 22), driving data xpert 20 s later, end of route
    private static final String BATCH =
            "FE0900010016017D0123456789012345051020300512263842123400908567812305670328AFF6231052000012D687"
            + "017E091565FFFE090001000D017D012345678901234524312C2612051020502C01232C312C313530302E342C38"
            + "302E352C302C302C3435362E372C302C302C302AD5FFFE0900010002017D012345678901234500029AFF";

    private List<Position> decodeBatch(InosatProtocolDecoder decoder, String hex) throws Exception {
        InosatFrameDecoder frames = new InosatFrameDecoder();
        ByteBuf buf = binary(hex);
        List<Position> positions = new ArrayList<>();
        Object frame;
        while ((frame = frames.decode(null, null, buf)) != null) {
            Object decoded = decoder.decode(null, null, frame);
            if (decoded != null) {
                for (Object position : (List<?>) decoded) {
                    positions.add((Position) position);
                }
            }
        }
        return positions;
    }

    @Test
    public void testDecode() throws Exception {

        InosatProtocolDecoder decoder = new InosatProtocolDecoder(null);

        // expected values are what the old Receiver sent to OsmAnd for the same bytes:
        // /?id=123456789012345&lat=38.702056884765625&lon=-9.142796516418457&timestamp=1796466030&ignition=true
        // &heading=123&event=5&valid=true&do1=true&fuel=45.670002&fuelUsed=&rpm=1500&voltage=125&intVoltage=126
        // &sats=9&gsmSignal=21&incDistance=&odometer=&source=us-nlb&speed=30.615551167893873&driverUniqueId=1234567
        // &do2=false&di2=true&di3=false&di4=false&di5=false&di6=true&temp1=20&temp2=175&temp3=-5&rawXpert=...
        List<Position> positions = decodeBatch(decoder, BATCH);
        assertEquals(1, positions.size());
        Position position = positions.get(0);

        assertEquals("osmand", position.getProtocol());
        assertEquals(1796466030000L, position.getFixTime().getTime());
        assertEquals(38.702056884765625, position.getLatitude(), 0);
        assertEquals(-9.142796516418457, position.getLongitude(), 0);
        assertEquals(123, position.getCourse(), 0);
        assertEquals(30.615551167893873, position.getSpeed(), 0);
        assertTrue(position.getValid());

        assertEquals(true, position.getAttributes().get(Position.KEY_IGNITION));
        assertEquals(5.0, position.getAttributes().get(Position.KEY_EVENT));
        assertEquals(true, position.getAttributes().get("do1"));
        assertEquals(false, position.getAttributes().get("do2"));
        assertEquals(45.670002, position.getAttributes().get(Position.KEY_FUEL_LEVEL));
        assertEquals(1500.0, position.getAttributes().get(Position.KEY_RPM));
        assertEquals(125.0, position.getAttributes().get("voltage"));
        assertEquals(126.0, position.getAttributes().get("intVoltage"));
        assertEquals(9.0, position.getAttributes().get("sats"));
        assertEquals(21.0, position.getAttributes().get("gsmSignal"));
        assertEquals("1234567", position.getAttributes().get(Position.KEY_DRIVER_UNIQUE_ID));
        assertEquals(true, position.getAttributes().get("di2"));
        assertEquals(false, position.getAttributes().get("di3"));
        assertEquals(true, position.getAttributes().get("di6"));
        assertEquals(20.0, position.getAttributes().get("temp1"));
        assertEquals(175.0, position.getAttributes().get("temp2"));
        assertEquals(-5.0, position.getAttributes().get("temp3"));
        assertEquals("1,20261205102050,0123,1,1500.4,80.5,0,0,456.7,0,0,0",
                position.getAttributes().get("rawXpert"));
        assertFalse(position.getAttributes().containsKey("fuelUsed"));
        assertFalse(position.getAttributes().containsKey(Position.KEY_ODOMETER));
        assertNull(position.getAttributes().get("source")); // only when inosat.source is set
    }

    @Test
    public void testXpertWithoutPosition() throws Exception {

        InosatProtocolDecoder decoder = new InosatProtocolDecoder(null);

        // only the xpert and the end of route: stored on its own, at the last known location
        List<Position> positions = decodeBatch(decoder, BATCH.substring(BATCH.indexOf("FFFE090001000D") + 2));
        assertEquals(1, positions.size());
        assertEquals("1,20261205102050,0123,1,1500.4,80.5,0,0,456.7,0,0,0",
                positions.get(0).getAttributes().get("rawXpert"));
        assertTrue(positions.get(0).getOutdated());
    }

    @Test
    public void testNothingBeforeEndOfRoute() throws Exception {

        InosatProtocolDecoder decoder = new InosatProtocolDecoder(null);

        // without the end of route nothing is decoded yet
        assertTrue(decodeBatch(decoder, BATCH.substring(0, BATCH.indexOf("FFFE0900010002") + 2)).isEmpty());
    }

    @Test
    public void testEndOfRouteAck() {

        // version 9: 09 00 00 07 00 00 checksum 0E
        assertArrayEquals(new byte[] {(byte) 0xFE, 9, 0, 0, 7, 0, 0, 0x0E, (byte) 0xFF},
                InosatProtocolDecoder.endOfRouteAck(9));
        // checksum 0xFE must be escaped
        byte[] ack = InosatProtocolDecoder.endOfRouteAck(0xF9);
        assertEquals("fef90000070000fefeff", ByteBufUtil.hexDump(ack));
    }

}
