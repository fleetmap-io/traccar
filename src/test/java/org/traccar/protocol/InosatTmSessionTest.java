package org.traccar.protocol;

import org.junit.Test;
import org.traccar.helper.DataConverter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The TMService steps with synthetic unit data. The bytes of each step come from the encoders, which were checked
 * against the C# library; whole sessions were replayed against the TMService logs.
 */
public class InosatTmSessionTest {

    private static final String HEADER = "09000000%02X017A0351234567890123";

    private static byte[] message(int type, String contents) {
        return DataConverter.parseHex(String.format(HEADER, type) + contents + "00");
    }

    private static final String IDENTIFICATION = "65991FB9530903000151756563"
            + "74656C5F4C746400000000005175656374656C5F4D393500000000004D393546415230324130380000000000"
            + "33353132333435363738393031323300";

    private static final class Storage implements InosatTmSession.Storage {
        private final Map<String, Object> row;
        private final List<Object[]> updates = new ArrayList<>();
        private boolean requested;

        private Storage(Map<String, Object> row) {
            this.row = row;
        }

        @Override
        public long deviceId(String imei) {
            assertEquals("351234567890123", imei);
            return 7;
        }

        @Override
        public Map<String, Object> configuration(long deviceId, boolean open) {
            assertEquals(7, deviceId);
            return row;
        }

        @Override
        public boolean requestConfiguration(long deviceId) {
            requested = true;
            return true;
        }

        @Override
        public void update(String sql, Object... values) {
            updates.add(new Object[] {sql, values});
        }

        private String connectionLog() {
            StringBuilder result = new StringBuilder();
            for (Object[] update : updates) {
                String sql = (String) update[0];
                if (sql.contains("concat(connectionlog,?)")) {
                    result.append(((Object[]) update[1])[0]);
                } else if (sql.contains("';OK'")) {
                    result.append(";OK");
                }
            }
            return result.toString();
        }

        private Object[] last() {
            return updates.get(updates.size() - 1);
        }
    }

    private static Map<String, Object> row() {
        Map<String, Object> r = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        r.put("phone", "351910000000");
        r.put("apn", "internet");
        r.put("RecordingPeriocidityNational", 60);
        r.put("RecordingPeriodRoaming", 60);
        r.put("MaxSpeed", 120);
        r.put("LocationsWithIgnitionOff", 0);
        r.put("StorePowerSupplyChanges", 1);
        for (int i = 1; i <= 5; i++) {
            r.put("DigitalPort" + i + "Enabled", i == 1 ? 1 : 0);
        }
        r.put("ImmobilizationType", 1);
        r.put("LowConsumptionTimeOut", 0);
        r.put("RecordingPeriodSpeeding", 0);
        r.put("SendingPeriodNational", 30);
        r.put("SendingPeriodRoaming", 300);
        r.put("GpsResetTimout", 600);
        r.put("IgnitionType", 0);
        r.put("port", null);
        r.put("server", null);
        r.put("UDP", 0);
        r.put("GprsNational", 1);
        r.put("Roaming", 0);
        r.put("CloseSocketTimeout", 10);
        r.put("SocketAlwaysOpen", 1);
        r.put("AnalogPortProfile", 0);
        r.put("VehicleType", 0);
        r.put("IAmAliveTimer", 2);
        r.put("StopNavigator", true);
        r.put("WakeupOnMovement", false);
        r.put("MobiagProfile", 0);
        r.put("HasTaximeter", 0);
        r.put("BrakeSensorTimer", 0);
        r.put("PeripheralsPowerEnable", 0);
        r.put("RotationSensorTimeout", 180);
        r.put("ConfigureAccelerometer", 0);
        r.put("AccelerometerFrontFace", null);
        r.put("HarshBrakingAlarm", 0);
        r.put("HarshAccelerationAlarm", 0);
        r.put("HarshCorneringAlarm", 0);
        r.put("DriverKeyBuzzerTimerON", 6);
        r.put("DriverKeyBuzzerTimerOFF", 180);
        r.put("DriverKeyBuzzerSpeedValue", 0);
        r.put("HeadingChangesStore", 1);
        r.put("DriverKeyBuzzerFrequency", 2000);
        r.put("SatelliteActivationTimeout", 0);
        r.put("ImmobilizationDelay", 0);
        r.put("HarshAccelerationLevel", 40);
        r.put("HarshBrakeLevel", 60);
        r.put("HarshTurnLevel", 60);
        r.put("RotationSensorDetection", 0);
        r.put("TemperatureChangesStore", 0);
        r.put("DistanceTravelled", 0);
        r.put("CanProtocolId", 1);
        r.put("CanBusEnabled", 1);
        r.put("TachoProtocolId", 0);
        r.put("HasThermoking", 0);
        r.put("LowRpm", 800);
        r.put("HighRpm", 1550);
        r.put("EcoLow", 1150);
        r.put("EcoHigh", 1450);
        r.put("HarshBrakeLevelXpert", 390);
        r.put("HarshAccelerationLevelXpert", 250);
        r.put("HighTemperature", 95);
        r.put("AlternatorPoles", 0);
        r.put("24hResetEnabled", 1);
        r.put("24hResetTime", "13:30:00");
        r.put("RS485PortFunction", 0);
        r.put("UartaPortFunction", 0);
        r.put("UartaSubFunction", 0);
        r.put("UartbPortFunction", 0);
        r.put("UartbSubFunction", 0);
        r.put("RfidMask", "1234567890,");
        return r;
    }

    /** Type of a framed 4.x answer, or the Xpert command for Xpert answers. */
    private static String step(byte[] answer) {
        if (answer == null) {
            return null;
        }
        int type = answer[4] & 0xFF;
        return type == 0x5D ? "xpert " + (answer[7] & 0xFF) : String.valueOf(type);
    }

    @Test
    public void testSession() {
        Storage storage = new Storage(row());
        InosatTmSession session = new InosatTmSession(false, storage);

        byte[] answer = session.handle(message(0x0F, IDENTIFICATION));
        assertEquals("FE090000030AFF", DataConverter.printHex(answer).toUpperCase());
        Object[] connected = (Object[]) storage.updates.get(0)[1];
        assertEquals(8121, connected[1]); // firmware
        String raw = (String) connected[8];
        assertTrue(raw.startsWith("{\"AnswerUnidentifiedVoicePhoneNumber\":false,"));
        assertTrue(raw.contains("\"UnitPhoneNumber\":\"351910000000\""));
        assertTrue(raw.contains("{\"ServerAddress\":\"nlbgps.pinme.io\",\"AccessPoint\":\"internet\","));
        assertTrue(raw.endsWith("\"CanBusEnabled\":true,\"SendAlternatorPoles\":false,\"AlternatorPoles\":0}"));

        assertEquals("4", step(session.handle(message(0x03, "")))); // set general
        assertEquals("8", step(session.handle(message(0x03, "")))); // set GPRS
        assertEquals("16", step(session.handle(message(0x08, "")))); // set extra GPRS
        assertEquals("27", step(session.handle(message(0x0A, "")))); // get driving V2
        assertEquals("28", step(session.handle(message(0x1D, "")))); // set driving V2
        byte[] reset = session.handle(message(0x1D, ""));
        assertEquals("32", step(reset));
        assertEquals("7F0D1E", DataConverter.printHex(reset).toUpperCase().substring(10, 16)); // 13:30, all days
        assertEquals("FE0900002B22FF", DataConverter.printHex(session.handle(message(0x20, ""))).toUpperCase());
        assertEquals("41", step(session.handle(message(0x2C, "")))); // whitelist insert
        assertEquals("xpert 4", step(session.handle(message(0x2A, "")))); // vehicle, with the get command
        assertEquals("xpert 20", step(session.handle(message(0x1A, "5D270438302D30433B313435303B3131"
                + "35303B313535303B313235303B39353B302E363B302E343B32"))));
        assertEquals("xpert 1", step(session.handle(message(0x1A, "5D0114"))));
        assertFalse(session.isDone());
        assertNull(session.handle(message(0x1A, "5D0A01465720312E372E353B")));
        assertTrue(session.isDone());

        assertEquals(";sent GeneralConfiguration;sent Configuration;sent GprsConfiguration;sent ExtraGprsConfiguration"
                + ";sent DrivingAndXpertConfiguration;sent DrivingAndXpertExtraGprsConfiguration"
                + ";sent Reset24HConfiguration;sent SetDriverKey WhiteList Erase"
                + ";sent SetDriverKey WhiteList Insert, batch:1 from 1"
                + ";sent SetDriverKey WhiteList Insert: finished or empty list;sent CanBusConfiguration"
                + ";sent GetFirmwareVersion;OK", storage.connectionLog());
        Object[] firmware = storage.updates.get(storage.updates.size() - 2);
        assertEquals("1.7.5", ((Object[]) firmware[1])[0]);
        assertTrue(((String) storage.last()[0]).contains("'Configuration OK'"));
    }

    @Test
    public void testNoCanBus() {
        Map<String, Object> row = row();
        row.put("CanBusEnabled", 0);
        row.put("24hResetEnabled", 0);
        row.put("RfidMask", "");
        Storage storage = new Storage(row);
        InosatTmSession session = new InosatTmSession(false, storage);
        session.handle(message(0x0F, IDENTIFICATION));
        for (int type : new int[] {0x03, 0x03, 0x08, 0x0A, 0x1D}) {
            session.handle(message(type, ""));
        }
        assertEquals("FE0900002B22FF", DataConverter.printHex(session.handle(message(0x1D, ""))).toUpperCase());
        assertNull(session.handle(message(0x2C, "")));
        assertTrue(session.isDone());
        assertTrue(storage.connectionLog().endsWith(
                ";sent SetDriverKey WhiteList Insert: finished or empty list;OK"));
    }

    @Test
    public void testNoConfiguration() {
        Storage storage = new Storage(null);
        InosatTmSession session = new InosatTmSession(false, storage);
        assertNull(session.handle(message(0x0F, IDENTIFICATION)));
        assertTrue(storage.requested);
        assertTrue(session.isDone());
        assertTrue(storage.updates.isEmpty());
    }

    @Test
    public void testClosed() {
        Storage storage = new Storage(row());
        InosatTmSession session = new InosatTmSession(false, storage);
        session.handle(message(0x0F, IDENTIFICATION));
        session.fail(InosatTmSession.CLOSED);
        session.fail(InosatTmSession.TIMED_OUT); // already over
        assertEquals(InosatTmSession.CLOSED, ((Object[]) storage.last()[1])[0]);
        assertNull(session.handle(message(0x03, "")));
    }

    @Test
    public void testUnexpectedMessage() {
        Storage storage = new Storage(row());
        InosatTmSession session = new InosatTmSession(false, storage);
        session.handle(message(0x0F, IDENTIFICATION));
        assertNull(session.handle(message(0x25, ""))); // a location: the TMService ended with success
        assertTrue(((String) storage.last()[0]).contains("'Configuration OK'"));
    }

}
