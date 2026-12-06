package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import org.junit.Test;
import org.traccar.ProtocolTest;
import org.traccar.model.Position;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class InosatOpenProtocolDecoderTest extends ProtocolTest {

    // location (type 0x24, with escaped 0x05 bytes), xpert 20 s later, end of route
    private static final String BATCH =
            "0F0F0A0123456789012345240505103030050512263842123400090845677B002C02090328F6050510540012D687007D7E15"
            + "9001000000040F0F0A012345678901234523103050050512262C0124312C303132332C312C313530302E342C38302E352C"
            + "302C302C3435362E372C302C302C302A0000040F0F0A0123456789012345200000000004";

    private List<Position> decodeBatch(InosatOpenProtocolDecoder decoder, String hex) throws Exception {
        InosatOpenFrameDecoder frames = new InosatOpenFrameDecoder();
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

        InosatOpenProtocolDecoder decoder = new InosatOpenProtocolDecoder(null);

        // expected values are what the old Receiver sent to OsmAnd for the same bytes:
        // /?id=123456789012345&lat=38.702056884765625&lon=-9.140945434570312&timestamp=1796466630&ignition=true
        // &heading=123&event=5&valid=true&do1=true&fuel=0&fuelUsed=&rpm=1&voltage=126&intVoltage=0&sats=9
        // &gsmSignal=21&incDistance=&odometer=&source=us-nlb&speed=30.02159744822953&driverUniqueId=1234567
        // &do2=false&di2=false&di3=true&di4=false&di5=false&di6=false&temp1=20&temp2=-5&temp3=0&rawXpert=...
        List<Position> positions = decodeBatch(decoder, BATCH);
        assertEquals(1, positions.size());
        Position position = positions.get(0);

        assertEquals("osmand", position.getProtocol());
        assertEquals(1796466630000L, position.getFixTime().getTime());
        assertEquals(38.702056884765625, position.getLatitude(), 0);
        assertEquals(-9.140945434570312, position.getLongitude(), 0);
        assertEquals(123, position.getCourse(), 0);
        assertEquals(30.02159744822953, position.getSpeed(), 0);
        assertTrue(position.getValid());

        assertEquals(true, position.getAttributes().get(Position.KEY_IGNITION));
        assertEquals(5.0, position.getAttributes().get(Position.KEY_EVENT));
        assertEquals(true, position.getAttributes().get("do1"));
        assertEquals(false, position.getAttributes().get("do2"));
        assertEquals(0.0, position.getAttributes().get(Position.KEY_FUEL_LEVEL));
        assertEquals(1.0, position.getAttributes().get(Position.KEY_RPM));
        assertEquals(126.0, position.getAttributes().get("voltage"));
        assertEquals(0.0, position.getAttributes().get("intVoltage"));
        assertEquals(9.0, position.getAttributes().get("sats"));
        assertEquals(21.0, position.getAttributes().get("gsmSignal"));
        assertEquals("1234567", position.getAttributes().get(Position.KEY_DRIVER_UNIQUE_ID));
        assertEquals(false, position.getAttributes().get("di2"));
        assertEquals(true, position.getAttributes().get("di3"));
        assertEquals(false, position.getAttributes().get("di6"));
        assertEquals(20.0, position.getAttributes().get("temp1"));
        assertEquals(-5.0, position.getAttributes().get("temp2"));
        assertEquals(0.0, position.getAttributes().get("temp3"));
        assertEquals("1,20261205103050,144,0123,1,1500.4,80.5,0,0,456.7,0,0,0",
                position.getAttributes().get("rawXpert"));
        assertFalse(position.getAttributes().containsKey(Position.KEY_ODOMETER));
    }

    @Test
    public void testNothingBeforeEndOfRoute() throws Exception {

        InosatOpenProtocolDecoder decoder = new InosatOpenProtocolDecoder(null);

        assertTrue(decodeBatch(decoder, BATCH.substring(0, BATCH.lastIndexOf("0F0F0A"))).isEmpty());
    }

    @Test
    public void testEndOfRouteAck() {

        // CRC-16/XMODEM check value
        assertEquals(0x31C3, InosatOpenProtocolDecoder.crc16("123456789".getBytes()));
        // 0A 23 00 00 and the CRC low byte first, framed
        int crc = InosatOpenProtocolDecoder.crc16(new byte[] {0x0A, 0x23, 0, 0});
        assertEquals(String.format("0f0f0a230000%02x%02x04", crc & 0xFF, crc >> 8),
                ByteBufUtil.hexDump(InosatOpenProtocolDecoder.openEndOfRouteAck()));
    }

}
