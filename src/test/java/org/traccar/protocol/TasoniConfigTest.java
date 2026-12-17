package org.traccar.protocol;

import org.junit.Test;
import org.traccar.helper.DataConverter;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Expected bytes and values come from the C# UnitProtocol library (TMService / ConfigSaver) run on the same input.
 * Unit data is synthetic.
 */
public class TasoniConfigTest {

    private static final int V43 = TasoniConfig.V43;

    private static byte[] hex(String value) {
        return DataConverter.parseHex(value);
    }

    @Test
    public void testEncodeGeneral() {
        TasoniConfig.General c = new TasoniConfig.General();
        c.unitPhoneNumber = "351910000001";
        c.periodicity = 30;
        c.maxSpeedAllowed = 90;
        c.lowConsumptionTimeout = 600;
        c.ignitionType = 1;
        c.digitalPorts[0].autoStoreOnOffToOn = false;
        c.digitalPorts[0].autoStoreOnOnToOff = false;
        assertArrayEquals(hex("09000004010000AAAAAAAAAAAA3519100000010AAAAA010100000058020090101E000000293C003C"
                + "002C01100E00FFFCFF3F0000002A3939233A3A3A3A0000002F"), TasoniConfig.encodeGeneral(V43, c));
    }

    @Test
    public void testEncodeGprs() {
        TasoniConfig.Gprs c = new TasoniConfig.Gprs();
        c.serverPortNumber = 9090;
        c.allowUdp = true;
        c.alwaysOpenedDisabled = true;
        assertArrayEquals(hex("090000080100000AA182233A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A"
                + "3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A0100010A3A"), TasoniConfig.encodeGprs(V43, c));
    }

    @Test
    public void testEncodeExtraGprs() {
        TasoniConfig.ExtraGprs c = new TasoniConfig.ExtraGprs();
        c.accessPoint = "internet";
        c.serverAddress = "gps.example.com";
        assertArrayEquals(hex("090000100100000A696E7465726E6574000000000000000000000000000000000000000000006770"
                + "732E6578616D706C652E636F6D00000000000000000000000000000064"),
                TasoniConfig.encodeExtraGprs(V43, c));
    }

    @Test
    public void testEncodeDriving() {
        TasoniConfig.Driving c = new TasoniConfig.Driving();
        c.vehicleType = 2;
        c.harshBrakingAlarm = true;
        c.maxDistance = 5000;
        assertArrayEquals(hex("0900001C3C0028003C0000000000000000000000000000000A0A0A0206B4780008050A006D01B43C"
                + "0000000F000001000000881300000089"), TasoniConfig.encodeDriving(V43, c));
    }

    @Test
    public void testEncodeOthers() {
        TasoniConfig.Vehicle vehicle = new TasoniConfig.Vehicle();
        vehicle.hasTachograph = true;
        vehicle.canProtocolId = 12;
        vehicle.tachoProtocolId = 2;
        assertArrayEquals(hex("0900005D0A1214800C060E04E205AA047E003C0028005F02A6"),
                TasoniConfig.encodeVehicle(V43, vehicle));

        assertArrayEquals(hex("090000290200499602D2000000002A07"),
                TasoniConfig.encodeWhitelistInsert(V43, new String[] {"1234567890", "42"}));

        TasoniConfig.Reset24h reset = new TasoniConfig.Reset24h();
        reset.dayOfWeek = 127;
        reset.hours = 3;
        reset.minutes = 30;
        byte[] encoded = TasoniConfig.encodeReset24h(V43, reset);
        assertEquals(70, encoded.length);
        assertArrayEquals(hex("090000207F031E"), java.util.Arrays.copyOf(encoded, 7));
        assertEquals(0x4B, encoded[69]);

        assertEquals("0700006204=205696>7465726>65743:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:"
                + "3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:3:<000020:23840500051>00835?",
                TasoniConfig.technicalSms("192.0.2.10", 9092, 1234, "internet", "", ""));
    }

    @Test
    public void testFrame() {
        assertArrayEquals(hex("FE0900FEFE01FEFF02FF"), TasoniConfig.frame(hex("0900FE01FF02")));
    }

    @Test
    public void testDecodeIdentification() {
        byte[] message = hex("090000000F017A035123456789012365991FB953090300015175656374656C5F4C74640000000000"
                + "5175656374656C5F4D393500000000004D3935464152303241303800000000003335313233343536"
                + "373839303132330000F2");
        assertEquals("351234567890123", TasoniConfig.imei(message));
        TasoniConfig.Identification c = (TasoniConfig.Identification) TasoniConfig.decode(message);
        assertEquals(26009, c.tempId);
        assertEquals(8121, c.firmware);
        assertEquals(83, c.bootloader);
        assertEquals(9, c.protocolVersion);
        assertEquals("Quectel_Ltd\0\0\0\0\0", c.gpsManufacturer);
        assertEquals("351234567890123", c.gsmImei);
    }

    @Test
    public void testDecodeGeneral() {
        TasoniConfig.General c = (TasoniConfig.General) TasoniConfig.decode(hex("0900000003017A0351234567890123"
                + "010000AAAAAAAAAAAA3519100000010AAAAA010100000058020090101E000000293C003C002C0110"
                + "0E111FB90053FFFCFF3F0000002A3939233A3A3A3A00050842"));
        assertEquals("351910000001", c.unitPhoneNumber);
        assertEquals("", c.commDevicePhoneNumber);
        assertEquals("0", c.networkId);
        assertEquals(90, c.maxSpeedAllowed);
        assertEquals(600, c.lowConsumptionTimeout);
        assertEquals(30, c.periodicity);
        assertEquals(3600, c.gpsResetTimeout);
        assertEquals(8121, c.firmwareVersion);
        assertEquals(83, c.bootLoaderVersion);
        assertTrue(c.autoSendOnIgnition);
        assertTrue(c.digitalPorts[1].autoStoreOnOffToOn);
        assertFalse(c.digitalPorts[0].autoStoreOnOffToOn);
        assertEquals("*99#", c.connectionString);
        assertTrue(c.allowRoamingVoice);
    }

    @Test
    public void testDecodeGprsAndExtraGprs() {
        TasoniConfig.Gprs gprs = (TasoniConfig.Gprs) TasoniConfig.decode(hex(
                "0900000008017A03512345678901230100000AA182233A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A"
                + "3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A3A0100010AB9"));
        assertEquals(9090, gprs.serverPortNumber);
        assertTrue(gprs.allowUdp);
        assertTrue(gprs.alwaysOpenedDisabled);
        assertEquals("", gprs.userName);

        TasoniConfig.ExtraGprs extra = (TasoniConfig.ExtraGprs) TasoniConfig.decode(hex(
                "090000000A017A03512345678901230100000A696E7465726E657400000000000000000000000000"
                + "0000000000000000006770732E6578616D706C652E636F6D000000000000000000000000000000FD"));
        assertEquals("internet", extra.accessPoint);
        assertEquals("gps.example.com", extra.serverAddress);
        assertEquals("00000", extra.networkId);
    }

    @Test
    public void testDecodeDriving() {
        TasoniConfig.Driving c = (TasoniConfig.Driving) TasoniConfig.decode(hex("090000001D017A03512345678901233C"
                + "0028003C000200D007050000000000000000000A0A0ADB270006B4780008050A008D03B43C000000"
                + "0F0000013E031E40420F00020302011012130007930099472B"));
        assertTrue(c.v2);
        assertEquals(2000, c.driverKeyBuzzerFrequency);
        assertTrue(c.accelerometerWakeUp);
        assertEquals(10203, c.xpertFirmwareVersion);
        assertTrue(c.distanceTravelled);
        assertEquals(0, c.rotationProfile);
        assertTrue(c.harshBrakingAlarm);
        assertTrue(c.monday);
        assertFalse(c.sunday);
        assertEquals(3, c.hours);
        assertEquals(2, c.accelerometerFrontFace);
        assertEquals(-0.1213f, c.xOffset, 0);
        assertEquals(0.9947f, c.zOffset, 0);
    }

    @Test
    public void testDecodeXpertAndWhitelist() {
        TasoniConfig.XpertResponse firmware = (TasoniConfig.XpertResponse) TasoniConfig.decode(hex(
                "090000001A017A03512345678901235D0A01465720312E372E353BFF"));
        assertEquals(TasoniConfig.XPERT_GET_FIRMWARE, firmware.command);
        assertEquals("1.7.5", firmware.content);

        TasoniConfig.XpertResponse response = (TasoniConfig.XpertResponse) TasoniConfig.decode(hex(
                "090000001A017A03512345678901235D270438302D30433B313435303B313135303B313535303B31"
                + "3235303B39353B302E363B302E343B3286"));
        TasoniConfig.Vehicle vehicle = (TasoniConfig.Vehicle) response.content;
        assertTrue(vehicle.hasTachograph);
        assertEquals(12, vehicle.canProtocolId);
        assertEquals(60, vehicle.harshBrakingThreshold);
        assertEquals(40, vehicle.harshAccelerationThreshold);
        assertEquals(2, vehicle.tachoProtocolId);

        TasoniConfig.Whitelist whitelist = (TasoniConfig.Whitelist) TasoniConfig.decode(hex(
                "090000002B017A0351234567890123000200499602D2000000002A86"));
        assertArrayEquals(new String[] {"1234567890", "42"}, whitelist.rfids);
        assertEquals(0, whitelist.remain);
    }

    @Test
    public void testDecodeOthers() {
        TasoniConfig.Reset24h reset = (TasoniConfig.Reset24h) TasoniConfig.decode(hex("0900000020017A035123456789"
                + "01237F031E0000000000000000000000000000000000000000000000000000000000000000000000"
                + "000000000000000000000000000000000000000000000000000000C8"));
        assertTrue(reset.resetEnabled);
        assertEquals(30, reset.minutes);

        TasoniConfig.ComPort port = (TasoniConfig.ComPort) TasoniConfig.decode(hex("0900000026017A03512345678901"
                + "230000000003000102000000000000AC"));
        assertEquals(3, port.rs485PortFunction);
        assertEquals(2, port.uartaSubFunction);

        assertNull(TasoniConfig.decode(hex("090000002C017A0351234567890123AB"))); // whitelist erase answer
        assertThrows(IllegalArgumentException.class, () -> TasoniConfig.decode(hex("0900000003017A0351234567890123")));
    }

    @Test
    public void testServerAddress() throws Exception {
        assertEquals("192.0.2.1", TasoniConfigSaver.ipv4("192.0.2.1").getHostAddress());
        assertEquals("127.0.0.1", TasoniConfigSaver.ipv4("localhost").getHostAddress());
        assertThrows(java.net.UnknownHostException.class, () -> TasoniConfigSaver.ipv4(""));
        assertThrows(java.net.UnknownHostException.class, () -> TasoniConfigSaver.ipv4("::1"));
    }

    @Test
    public void testSmsErrorHasNoAddress() {
        for (String url : new String[] {"http://localhost:1/sms?token=secret", "http://local host/sms?token=secret"}) {
            Exception error = assertThrows(java.io.IOException.class, () -> TasoniConfigSaver.get(url));
            assertFalse(error.getMessage().contains("secret"));
            assertNull(error.getCause());
        }
    }

}
