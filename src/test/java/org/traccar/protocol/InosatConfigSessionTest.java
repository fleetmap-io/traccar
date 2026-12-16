package org.traccar.protocol;

import org.junit.Test;
import org.traccar.helper.DataConverter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Expected answers are the bytes the C# ConfigSaver sent in real sessions (the same for every unit); unit data is
 * synthetic.
 */
public class InosatConfigSessionTest {

    private static byte[] hex(String value) {
        return DataConverter.parseHex(value);
    }

    private static String answer(InosatConfigSession session, String message) throws Exception {
        byte[] answer = session.handle(hex(message));
        return answer != null ? DataConverter.printHex(answer).toUpperCase() : null;
    }

    private static final class Storage implements InosatConfigSession.Storage {
        private final List<Map<String, Object>> saves = new ArrayList<>();
        private final long deviceId;

        private Storage(long deviceId) {
            this.deviceId = deviceId;
        }

        @Override
        public long deviceId(String imei) {
            assertEquals("351234567890123", imei);
            if (deviceId < 0) {
                throw new IllegalStateException("no device");
            }
            return deviceId;
        }

        @Override
        public void save(Map<String, Object> fields) {
            saves.add(new LinkedHashMap<>(fields));
        }

        private Map<String, Object> last() {
            return saves.get(saves.size() - 1);
        }
    }

    private static final String IDENTIFICATION = "090000000F017A035123456789012365991FB9530903000151756563"
            + "74656C5F4C746400000000005175656374656C5F4D393500000000004D393546415230324130380000000000"
            + "33353132333435363738393031323300" + "00F2";
    private static final String LOCATION = "0900000025017A0351234567890123";
    private static final String GENERAL = "0900000003017A0351234567890123010000AAAAAAAAAAAA3519100000010AAAAA0101"
            + "00000058020090101E000000293C003C002C01100E111FB90053FFFCFF3F0000002A3939233A3A3A3A00050842";
    private static final String GPRS = "0900000008017A03512345678901230100000AA182233A3A3A3A3A3A3A3A3A3A3A3A3A3A3A"
            + "3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A0100010AB9";
    private static final String EXTRA_GPRS = "090000000A017A03512345678901230100000A696E7465726E6574000000000000"
            + "0000000000000000000000000000000000006770732E6578616D706C652E636F6D000000000000000000000000000000FD";
    private static final String DRIVING = "090000001D017A03512345678901233C0028003C000200D007050000000000000000000A"
            + "0A0ADB270006B4780008050A008D03B43C0000000F0000013E031E40420F00020302011012130007930099472B";
    private static final String RESET = "0900000020017A03512345678901237F031E00000000000000000000000000000000000000000000"
            + "00000000000000000000000000000000000000000000000000000000000000000000000000000000C8";
    private static final String COM_PORT = "0900000026017A03512345678901230000000003000102000000000000AC";
    private static final String WHITELIST = "090000002B017A0351234567890123000200499602D2000000002A86";
    private static final String XPERT_VEHICLE = "090000001A017A03512345678901235D270438302D30433B313435303B3131"
            + "35303B313535303B313235303B39353B302E363B302E343B3286";
    private static final String XPERT_FIRMWARE = "090000001A017A03512345678901235D0A01465720312E372E353BFF";

    @Test
    public void testSession() throws Exception {
        Storage storage = new Storage(42);
        InosatConfigSession session = new InosatConfigSession(false, storage);

        assertEquals("FE0900000108FF", answer(session, IDENTIFICATION));
        assertEquals("FE090000030AFF", answer(session, LOCATION));
        assertEquals("FE0900000900FF", answer(session, GENERAL));
        assertEquals("FE090000151CFF", answer(session, GPRS));
        assertEquals("FE0900001B12FF", answer(session, EXTRA_GPRS));
        assertTrue(storage.saves.isEmpty());
        assertEquals("FE0900002128FF", answer(session, DRIVING));
        assertEquals("Basic--", session.getSaved());
        assertEquals("FE090000272EFF", answer(session, RESET)); // firmware 8121: COM port configuration
        assertEquals("FE0900002A23FF", answer(session, COM_PORT));
        assertEquals("FE0900005D0A01045BFF", answer(session, WHITELIST));
        assertEquals("Basic+RFIDs", session.getSaved());
        assertEquals("FE0900005D0A01015EFF", answer(session, XPERT_VEHICLE));
        assertNull(answer(session, XPERT_FIRMWARE));
        assertEquals("Basic+RFIDs+Xpert", session.getSaved());
        assertEquals(42, session.getDeviceId());

        Map<String, Object> f = storage.last();
        assertEquals(InosatConfigSession.NOW, f.get("LastSavedConfig"));
        assertEquals(42L, f.get("deviceid"));
        assertEquals(12, f.get("unittypeid"));
        assertEquals("Quectel_Ltd\0\0\0\0\0", f.get("gpsmanuf"));
        assertEquals(30, f.get("RecordingPeriocidityNational"));
        assertEquals(90, f.get("MaxSpeed"));
        assertEquals(0, f.get("DigitalPort1Enabled"));
        assertEquals(1, f.get("DigitalPort2Enabled"));
        assertEquals("351910000001", f.get("ConfiguredPhoneNumber"));
        assertEquals(1, f.get("UDP"));
        assertEquals(0, f.get("SocketAlwaysOpen"));
        assertEquals(9090, f.get("ConfiguredServerPortNumber"));
        assertEquals("internet", f.get("ConfiguredGprsAPN"));
        assertEquals("gps.example.com", f.get("ConfiguredServerAddress"));
        assertEquals(2000, f.get("DriverKeyBuzzerFrequency"));
        assertEquals(1, f.get("DistanceTravelled"));
        assertEquals("03:30:00", f.get("24hResetTime"));
        assertEquals(3, f.get("RS485PortFunction"));
        assertEquals("1234567890,42", f.get("RfidMask"));
        assertEquals(1, f.get("ConfigureRfidMask"));
        assertEquals(12, f.get("CanProtocolId"));
        assertEquals(1, f.get("CanBusEnabled"));
        assertEquals(2, f.get("TachoProtocolId"));
        assertEquals("1.7.5", f.get("inoxpertfirmware"));
    }

    @Test
    public void testUnknownDevice() throws Exception {
        InosatConfigSession session = new InosatConfigSession(false, new Storage(-1));
        answer(session, IDENTIFICATION);
        answer(session, LOCATION);
        answer(session, GENERAL);
        answer(session, GPRS);
        answer(session, EXTRA_GPRS);
        assertThrows(IllegalStateException.class, () -> session.handle(hex(DRIVING)));
        assertNull(session.getSaved());
    }

    @Test
    public void testUndecodedDrivingV2() throws Exception {
        InosatConfigSession session = new InosatConfigSession(false, new Storage(42));
        answer(session, IDENTIFICATION);
        // a V2 driving answer that cannot be decoded: ask the V1 one
        assertEquals("FE090000161FFF", answer(session, "090000001D017A0351234567890123"));
    }

    @Test
    public void testOpenSession() throws Exception {
        Storage storage = new Storage(7);
        InosatConfigSession session = new InosatConfigSession(true, storage);

        assertEquals("0F0F0A2188DB04", answer(session, "0A035123456789012392D2048C21FF530300015175656374656C5F4C7464"
                + "00000000005175656374656C5F4D393500000000004D393546415230324130380000000000811234"));
        assertEquals("0F0F0A250C9B04", answer(session, "0A035123456789012324"));
        assertEquals("0F0F0A274EBB04", answer(session,
                "0A035123456789012321000002000000007800003C003C0000003C003C0058020F000001010A1234"));
        assertEquals("0F0F0A3098D904", answer(session,
                "0A035123456789012322036770732E6578616D706C652E636F6D008723696E7465726E65740000001234"));
        assertEquals("Open Basic", session.getSaved());
        int saves = storage.saves.size();
        // vehicle and driving configuration: read, not saved (as the ConfigSaver)
        assertNull(answer(session, "0A0351234567890123260D000E0620030E067E048601FA005F00001234"));
        assertEquals(saves, storage.saves.size());
        assertEquals("Open Basic", session.getSaved());

        Map<String, Object> f = storage.last();
        assertEquals(12, f.get("unittypeid"));
        assertEquals(120, f.get("MaxSpeed"));
        assertEquals("gps.example.com", f.get("ConfiguredServerAddress"));
        assertEquals(9095, f.get("ConfiguredServerPortNumber"));
        assertEquals("internet", f.get("ConfiguredGprsAPN"));
        assertNull(f.get("CanProtocolId"));
    }

    @Test
    public void testHelpers() {
        assertFalse(InosatConfigSession.hasDrivingConfiguration(41000));
        assertFalse(InosatConfigSession.hasDrivingConfiguration(52029));
        assertTrue(InosatConfigSession.hasDrivingConfiguration(52030));
        assertTrue(InosatConfigSession.hasDrivingConfiguration(8121));
        assertEquals("00:00:00", InosatConfigSession.resetTime(255, 255));
        assertEquals("24:05:00", InosatConfigSession.resetTime(24, 5));

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("deviceid", 1L);
        fields.put("LastSavedConfig", InosatConfigSession.NOW);
        fields.put("24hResetTime", "03:30:00");
        assertEquals("INSERT INTO bo_device_details (`deviceid`, `LastSavedConfig`, `24hResetTime`)"
                + " VALUES (?, now(), ?) ON DUPLICATE KEY UPDATE `deviceid` = ?, `LastSavedConfig` = now(),"
                + " `24hResetTime` = ?", InosatConfigSaver.DatabaseStorage.insertSql(fields));
    }

}
