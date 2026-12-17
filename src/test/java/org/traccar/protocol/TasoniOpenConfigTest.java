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
public class TasoniOpenConfigTest {

    private static byte[] hex(String value) {
        return DataConverter.parseHex(value);
    }

    @Test
    public void testEncodeGeneral() {
        TasoniOpenConfig.General c = new TasoniOpenConfig.General();
        c.ignitionType = 2;
        c.maximumSpeed = 90;
        c.gpsResetTimeout = 600;
        c.digitalPorts[0] = 3;
        c.digitalPorts[4] = 2;
        assertArrayEquals(hex("0A24000002000000005A00003C003C0000003C002C0158020F030201010A33B1"),
                TasoniOpenConfig.encodeGeneral(c));
    }

    @Test
    public void testEncodeGprs() {
        TasoniOpenConfig.Gprs c = new TasoniOpenConfig.Gprs();
        c.allowRoaming = true;
        c.allowUdp = true; // never sent
        c.serverAddress = "gps.example.com";
        c.serverPort = 9095;
        c.accessPoint = "internet";
        assertArrayEquals(hex("0A26036770732E6578616D706C652E636F6D008723696E7465726E65740000001758"),
                TasoniOpenConfig.encodeGprs(c));
    }

    @Test
    public void testEncodeVehicle() {
        TasoniOpenConfig.Vehicle c = new TasoniOpenConfig.Vehicle();
        c.vehicleId = 13;
        c.hasTachograph = true;
        c.highRpm = 1550;
        c.lowRpm = 800;
        c.highRpmEco = 1550;
        c.lowRpmEco = 1150;
        c.harshBrakingThreshold = 390;
        c.harshAccelerationThreshold = 250;
        c.highEngineTemperature = 95;
        c.tachoProtocolId = 2;
        assertArrayEquals(hex("0A2F0D800E0620030E067E048601FA005F0002CC55"), TasoniOpenConfig.encodeVehicle(c));
    }

    @Test
    public void testRequestFrame() {
        assertArrayEquals(hex("0F0F0A250C9B04"),
                TasoniOpenConfig.frame(TasoniOpenConfig.request(TasoniOpenConfig.OUT_GET_UNIT_CONFIGURATION)));
        // STX, ETX and DLE are escaped
        assertArrayEquals(hex("0F0F01050F0504050504"), TasoniOpenConfig.frame(hex("010F0405")));
    }

    @Test
    public void testTechnicalSms() {
        assertEquals("2Z?C1043<DUi;T0e<Soh<0248mVeN6FiLWFk0000IOA",
                TasoniOpenConfig.technicalSms("192.0.2.10", 9092, 1234, "internet", "", ""));
    }

    @Test
    public void testDecodeGeneral() {
        TasoniOpenConfig.General c = (TasoniOpenConfig.General) TasoniOpenConfig.decode(hex(
                "0A035123456789012321000002000000007800003C003C0000003C003C0058020F000001010A1234"));
        assertEquals(2, c.ignitionType);
        assertEquals(120, c.maximumSpeed);
        assertEquals(60, c.routeRecordingNationalTimer);
        assertEquals(60, c.gprsSendingRoamingTimer);
        assertEquals(600, c.gpsResetTimeout);
        assertTrue(c.routeCompression);
        assertTrue(c.recordHeadingChangeEvents);
        assertFalse(c.recordTemperatureChangeEvents);
        assertArrayEquals(new int[5], c.digitalPorts);
        assertEquals(10, c.gprsCloseSocketTimeout);
    }

    @Test
    public void testDecodeGprs() {
        TasoniOpenConfig.Gprs c = (TasoniOpenConfig.Gprs) TasoniOpenConfig.decode(hex(
                "0A035123456789012322036770732E6578616D706C652E636F6D008723696E7465726E65740000001234"));
        assertTrue(c.allowNational);
        assertTrue(c.allowRoaming);
        assertFalse(c.allowUdp);
        assertEquals("gps.example.com", c.serverAddress);
        assertEquals(9095, c.serverPort);
        assertEquals("internet", c.accessPoint);
        assertEquals("", c.userName);
        assertEquals("", c.password);
    }

    @Test
    public void testDecodeVehicle() {
        TasoniOpenConfig.Vehicle c = (TasoniOpenConfig.Vehicle) TasoniOpenConfig.decode(hex(
                "0A0351234567890123260D000E0620030E067E048601FA005F00001234"));
        assertTrue(c.canBusEnabled);
        assertEquals(13, c.vehicleId);
        assertFalse(c.hasTachograph);
        assertEquals(1550, c.highRpm);
        assertEquals(800, c.lowRpm);
        assertEquals(1150, c.lowRpmEco);
        assertEquals(390, c.harshBrakingThreshold);
        assertEquals(250, c.harshAccelerationThreshold);
        assertEquals(95, c.highEngineTemperature);
        assertEquals(0, c.tachoProtocolId);
    }

    @Test
    public void testDecodeIdentification() {
        TasoniOpenConfig.Identification c = (TasoniOpenConfig.Identification) TasoniOpenConfig.decode(hex(
                "0A035123456789012392D2048C21FF530300015175656374656C5F4C746400000000005175656374656C5F4D3935"
                + "00000000004D393546415230324130380000000000811234"));
        assertEquals("351234567890123", c.imei);
        assertEquals(1234, c.tempId);
        assertEquals(8588, c.firmware);
        assertEquals(83, c.bootloader);
        assertEquals(83, c.protocolVersion);
        assertEquals(3, c.motherBoardVersion);
        assertEquals(1, c.gpsModel);
        assertEquals("Quectel_Ltd\0\0\0\0\0", c.gpsManufacturer);
        assertEquals("Quectel_M95\0\0\0\0\0", c.gsmModelDescription);
        assertEquals("M95FAR02A08\0\0\0\0\0", c.gsmRevision);
    }

    @Test
    public void testDecodeOther() {
        // a location is not a configuration message
        assertNull(TasoniOpenConfig.decode(hex("0A035123456789012324")));
        // other protocol versions are refused
        assertThrows(IllegalArgumentException.class, () -> TasoniOpenConfig.decode(hex(
                "0B0351234567890123260D000E0620030E067E048601FA005F00001234")));
    }

}
