package org.traccar.protocol;

import java.nio.charset.StandardCharsets;

/**
 * Tasoni protocol 4.1-4.3 configuration messages: what the old TMService sends to configure a unit and what the
 * old ConfigSaver reads back from it. Ported from the UnitProtocol C# library (Serializer, SerializerHelper,
 * UnitRecord, XpertRemoteCommandResponse, SerializationUtils) keeping its byte layout and quirks, so the units
 * get exactly the same bytes and the same values are read. Protocols before 4.1 and the ICP (open) protocol are
 * not ported: no unit used them for configuration in the last 90 days.
 *
 * Messages built here are unescaped (version up to the checksum); {@link #frame} adds the 0xFE/0xFF framing.
 * Strings are UTF-8, as .NET Encoding.Default.
 */
final class TasoniConfig {

    static final int V41 = 7;
    static final int V42 = 8;
    static final int V43 = 9;

    // incoming message types
    static final int TYPE_ROUTE_EXTRACTION_END = 2;
    static final int TYPE_GENERAL = 3;
    static final int TYPE_GPRS = 8;
    static final int TYPE_EXTRA_GPRS = 10;
    static final int TYPE_IDENTIFICATION = 15;
    static final int TYPE_DRIVING = 16;
    static final int TYPE_XPERT_COMMAND = 26;
    static final int TYPE_DRIVING_V2 = 29;
    static final int TYPE_IMPACT_SENSOR = 31;
    static final int TYPE_RESET_24H = 32;
    static final int TYPE_COM_PORT = 38;
    static final int TYPE_WHITELIST_INSERT = 42;
    static final int TYPE_WHITELIST_EXTRACT = 43;
    static final int TYPE_WHITELIST_ERASE = 44;

    // outgoing message types
    static final int OUT_GET_LOCATION = 1;
    static final int OUT_GET_CONFIGURATION = 3;
    static final int OUT_SET_CONFIGURATION = 4;
    static final int OUT_SET_GPRS = 8;
    static final int OUT_GET_GPRS = 9;
    static final int OUT_XPERT_COMMAND = 10;
    static final int OUT_SET_EXTRA_GPRS = 16;
    static final int OUT_GET_EXTRA_GPRS = 21;
    static final int OUT_GET_DRIVING = 22;
    static final int OUT_GET_DRIVING_V2 = 27;
    static final int OUT_SET_DRIVING_V2 = 28;
    static final int OUT_SET_RESET_24H = 32;
    static final int OUT_GET_RESET_24H = 33;
    static final int OUT_SET_COM_PORT = 38;
    static final int OUT_GET_COM_PORT = 39;
    static final int OUT_WHITELIST_INSERT = 41;
    static final int OUT_WHITELIST_EXTRACT = 42;
    static final int OUT_WHITELIST_ERASE = 43;

    // Xpert remote commands
    static final int XPERT_GET_FIRMWARE = 0x01;
    static final int XPERT_GET_VEHICLE = 0x04;
    static final int XPERT_SET_ALTERNATOR_POLES = 0x05;
    static final int XPERT_SET_VEHICLE = 0x14;

    /** Ids per whitelist insert message and per whitelist extract answer. */
    static final int WHITELIST_BATCH = 12;

    private static final int XPERT_MESSAGE_ID = 0x5D;
    private static final byte FILL = 0x3A;
    private static final byte BCD_FILL = (byte) 0xAA;

    private TasoniConfig() {
    }

    static final class DigitalPort {
        boolean typeInput = true;
        boolean autoStoreOnOffToOn = true;
        boolean autoStoreOnOnToOff = true;
        boolean autoSendOnOffToOn;
        boolean autoSendOnOnToOff;
        boolean voiceAnswerButton;
    }

    /** General configuration (C# ConfigurationV41). */
    static final class General {
        int simCardSlot = 1;
        int clientNumber;
        String commDevicePhoneNumber = "";
        String unitPhoneNumber = "351919999999";
        String networkId = "00000";
        int immobilizationType = 1;
        int ignitionType;
        int gprsUdpToTcpTimeout;
        int gprsTcpToUdpTimeout;
        int shutdownVoltage;
        int lowConsumptionTimeout;
        int maxSpeedAllowed = 120;
        int immobilizationSpeed = 10;
        int periodicity = 60;
        int periodicitySpeeding;
        boolean routeCompressed = true;
        boolean answerRoamingData;
        boolean allowRoamingData;
        boolean storeRunningOnInternalBatteryChanges = true;
        boolean autoSendOnRunningOnInternalBattery;
        boolean storeDisconnectedGpsAntennaChanges = true;
        boolean autoSendOnDisconnectedGpsAntenna;
        int periodicityRoaming = 60;
        int periodicitySendGprs = 60;
        int periodicitySendGprsRoaming = 300;
        int gpsResetTimeout = 3600;
        boolean autoSendOnFirstLocation;
        boolean autoSendOnSimChange;
        boolean autoSendOnShutdown;
        boolean autoSendOnSpeeding;
        boolean autoSendOnIgnition;
        boolean allowSmsOnRoaming;
        boolean autoSendOnImmobilized;
        int firmwareVersion;
        int bootLoaderVersion;
        DigitalPort[] digitalPorts = new DigitalPort[11];
        String connectionString = "*99#";
        int voiceRingingVolume;
        boolean allowRoamingVoice;
        boolean answerRoamingVoice;
        boolean answerUnidentifiedVoicePhoneNumber;
        boolean answerDifferentVoicePhoneNumber;

        General() {
            for (int i = 0; i < digitalPorts.length; i++) {
                digitalPorts[i] = new DigitalPort();
            }
        }
    }

    /** GPRS configuration (C# GprsConfigurationV41). */
    static final class Gprs {
        int simCardSlot = 1;
        String networkId = "00000";
        boolean allowNational = true;
        boolean allowRoaming;
        boolean usePackRoaming;
        boolean allowUdp;
        boolean alwaysOpenedDisabled;
        int serverPortNumber = 9090;
        String userName = "";
        String password = "";
        int reconnectTimeout = 1;
        int resendTimeout;
        int reopenSocketTimeout = 1;
        int recloseSocketTimeout = 10;
    }

    /** Extra GPRS configuration (C# ExtraGprsConfigurationV41). */
    static final class ExtraGprs {
        int simCardSlot = 1;
        String networkId = "00000";
        String accessPoint = "";
        String serverAddress = "gps.pinme.io";
    }

    /** Driving and Xpert configuration (C# DrivingAndXpertExtraGprsConfiguration and its V2). */
    static final class Driving {
        boolean v2 = true;
        int harshBrakingThreshold = 60;
        int harshAccelerationThreshold = 40;
        int harshCorneringThreshold = 60;
        int xpertHighRpmEco = 1450;
        int xpertLowRpmEco = 1150;
        int xpertHighRpm = 1550;
        int xpertLowRpm = 1250;
        int xpertHighEngTemperature = 95;
        int xpertFmsHarshBrakeThreshold = 290;
        int xpertFmsHarshAccelerationThreshold = 155;
        int pdopFilterThreshold = 10;
        int hdopFilterThreshold = 10;
        int vdopFilterThreshold = 10;
        int xpertFirmwareVersion;
        int timeOn = 6;
        int timeOff = 180;
        int speedLimitValue = 120;
        int aliveTimer = 8;
        int wakeUpTimer = 5;
        int brakeSensorTimer = 10;
        int analogConfiguration;
        boolean enclosureOpenedStore = true;
        boolean enclosureOpenedSms;
        boolean aliveLocationStore = true;
        boolean headingChangesStore = true;
        boolean temperatureChangesStore;
        boolean speedingFilter = true;
        boolean headingFilter = true;
        boolean speedLimitFilter;
        boolean peripheralsPowerEnable;
        boolean harshBrakingAlarm;
        boolean harshAccelerationAlarm;
        boolean harshCorneringAlarm;
        boolean speedLimitAlarm;
        boolean concreteMixerDrumMode;
        boolean navigatorFw1750;
        boolean speedingBuzzerAlarm;
        int vehicleType;
        // V2 only
        int rotationProfile = 3;
        boolean distanceTravelled;
        int rotationSensorTimeout = 180;
        int fuelSamples = 60;
        int input1;
        int input2;
        int output;
        int timeout = 15;
        int satelliteActivationTimeout;
        int ignitionEnable = 1;
        boolean sunday;
        boolean monday;
        boolean tuesday;
        boolean wednesday;
        boolean thursday;
        boolean friday;
        boolean saturday;
        int hours;
        int minutes;
        int maxDistance = 1000000;
        int accelerometerFrontFace;
        int turnAxis = 3;
        int accelAxis = 2;
        int brakeAxis = 1;
        float xOffset = 101213;
        float yOffset = 793;
        float zOffset = 9947;
        boolean navigatorDisabled;
        boolean accelerometerWakeUp;
        boolean mobiagProfile;
        boolean hasTaximeter;
        int driverKeyBuzzerFrequency;
        int immobilizationDelay;
    }

    /** Xpert vehicle configuration (C# DrivingAndXpertVehicleConfiguration). */
    static final class Vehicle {
        boolean hasTachograph;
        boolean hasThermoking;
        int canProtocolId;
        int xpertLowRpm = 1250;
        int xpertHighRpm = 1550;
        int xpertLowRpmEco = 1150;
        int xpertHighRpmEco = 1450;
        int harshBrakingThreshold = 60;
        int xpertHighEngTemperature = 95;
        int harshAccelerationThreshold = 40;
        int tachoProtocolId;
        int alternatorPoles;
    }

    static final class Reset24h {
        boolean resetEnabled;
        int dayOfWeek;
        int hours;
        int minutes;
    }

    static final class ComPort {
        int can1PortFunction;
        int can1SubFunction;
        int can2PortFunction;
        int can2SubFunction;
        int rs485PortFunction;
        int rs485SubFunction;
        int uartaPortFunction;
        int uartaSubFunction;
        int uartbPortFunction;
        int uartbSubFunction;
    }

    /** Unit identification message (C# UnitIdentMessage). */
    static final class Identification {
        int tempId;
        int firmware;
        int bootloader;
        int protocolVersion;
        int motherBoardVersion;
        int gsmModel;
        int gpsModel;
        String gpsManufacturer;
        String gsmModelDesc;
        String gsmRevision;
        String gsmImei;
    }

    /** Whitelist extract answer: up to 12 ids, remain is the total when the unit has more than 12. */
    static final class Whitelist {
        String[] rfids = new String[0];
        int remain;
    }

    /** Xpert remote command answer; content is the firmware string or a {@link Vehicle}, null otherwise. */
    static final class XpertResponse {
        int length;
        int command;
        Object content;
        String rawContent;
        boolean undecoded;
    }

    // ---------------------------------------------------------------- framing

    /** Message: version, client 0, type, argument, XOR checksum. */
    static byte[] message(int version, int type, byte[] argument) {
        byte[] message = new byte[5 + argument.length];
        message[0] = (byte) version;
        message[3] = (byte) type;
        System.arraycopy(argument, 0, message, 4, argument.length);
        message[message.length - 1] = checksum(message, message.length - 1);
        return message;
    }

    static byte[] request(int version, int type) {
        return message(version, type, new byte[0]);
    }

    /** Xpert remote command: message id 0x5D, type 10, length, command, argument, XOR checksum. */
    static byte[] xpertCommand(int version, int command, byte[] argument) {
        byte[] message = new byte[8 + argument.length];
        message[0] = (byte) version;
        message[3] = XPERT_MESSAGE_ID;
        message[4] = OUT_XPERT_COMMAND;
        message[5] = (byte) (argument.length + 1);
        message[6] = (byte) command;
        System.arraycopy(argument, 0, message, 7, argument.length);
        message[message.length - 1] = checksum(message, message.length - 1);
        return message;
    }

    /** Escapes 0xFE and 0xFF with 0xFE and adds the 0xFE start and 0xFF end bytes. */
    static byte[] frame(byte[] message) {
        int escapes = 0;
        for (byte b : message) {
            if (b == (byte) TasoniFrameDecoder.START || b == (byte) TasoniFrameDecoder.END) {
                escapes++;
            }
        }
        byte[] result = new byte[message.length + escapes + 2];
        int i = 0;
        result[i++] = (byte) TasoniFrameDecoder.START;
        for (byte b : message) {
            if (b == (byte) TasoniFrameDecoder.START || b == (byte) TasoniFrameDecoder.END) {
                result[i++] = (byte) TasoniFrameDecoder.START;
            }
            result[i++] = b;
        }
        result[i] = (byte) TasoniFrameDecoder.END;
        return result;
    }

    private static byte checksum(byte[] data, int length) {
        byte xor = 0;
        for (int i = 0; i < length; i++) {
            xor ^= data[i];
        }
        return xor;
    }

    // ---------------------------------------------------------------- encoding

    static byte[] encodeGeneral(int version, General c) {
        boolean v42 = version == V42;
        byte[] b = new byte[v42 ? 64 : 60];
        int cursor = 0;
        b[cursor++] = (byte) c.simCardSlot;
        putBe(b, cursor, 0, 2); // client number, always 0 when sent

        int phoneLength = v42 ? 8 : 6;
        fill(b, cursor + 2, phoneLength, BCD_FILL);
        copy(bcd(c.commDevicePhoneNumber), b, cursor + 2);
        fill(b, cursor + 2 + phoneLength, phoneLength, BCD_FILL);
        copy(bcd(c.unitPhoneNumber), b, cursor + 2 + phoneLength);
        cursor += v42 ? 18 : 14;

        fill(b, cursor, 3, BCD_FILL);
        copy(bcd(String.valueOf(Integer.parseInt(c.networkId))), b, cursor);
        b[cursor + 3] = (byte) c.immobilizationType;
        b[cursor + 4] = (byte) c.ignitionType;
        b[cursor + 5] = (byte) c.gprsUdpToTcpTimeout;
        b[cursor + 6] = (byte) c.gprsTcpToUdpTimeout;
        b[cursor + 7] = (byte) c.shutdownVoltage;
        putLe(b, cursor + 8, c.lowConsumptionTimeout, 2);
        copy(bcd(padded(c.maxSpeedAllowed, 4)), b, cursor + 10);
        copy(bcd(padded(c.immobilizationSpeed, 2)), b, cursor + 12);
        cursor += 13;

        putLe(b, cursor, c.periodicity, 2);
        putLe(b, cursor + 2, c.periodicitySpeeding, 2);
        cursor += 4;

        b[cursor++] = (byte) bits(c.routeCompressed, c.answerRoamingData, c.allowRoamingData,
                c.storeRunningOnInternalBatteryChanges, c.autoSendOnRunningOnInternalBattery,
                c.storeDisconnectedGpsAntennaChanges, c.autoSendOnDisconnectedGpsAntenna);

        putLe(b, cursor, c.periodicityRoaming, 2);
        putLe(b, cursor + 2, c.periodicitySendGprs, 2);
        putLe(b, cursor + 4, c.periodicitySendGprsRoaming, 2);
        putLe(b, cursor + 6, c.gpsResetTimeout, 2);
        cursor += 8;

        b[cursor++] = (byte) bits(c.autoSendOnFirstLocation, c.autoSendOnSimChange, c.autoSendOnShutdown,
                c.autoSendOnSpeeding, c.autoSendOnIgnition, c.allowSmsOnRoaming, c.autoSendOnImmobilized);

        int types = 0;
        int store = 0;
        int send = 0;
        for (int i = 0; i < c.digitalPorts.length; i++) {
            DigitalPort port = c.digitalPorts[i];
            if (i < 8 && port.typeInput) {
                types |= 1 << i;
            }
            store |= (port.autoStoreOnOffToOn ? 1 << (i * 2) : 0) | (port.autoStoreOnOnToOff ? 1 << (i * 2 + 1) : 0);
            send |= (port.autoSendOnOffToOn ? 1 << (i * 2) : 0) | (port.autoSendOnOnToOff ? 1 << (i * 2 + 1) : 0);
            if (port.voiceAnswerButton) {
                b[cursor + 15] = (byte) (i + 1);
            }
        }
        b[cursor] = (byte) types;
        putLe(b, cursor + 1, store, 3);
        putLe(b, cursor + 4, send, 3);
        cursor += 7;

        fill(b, cursor, 8, FILL);
        copy(utf8(c.connectionString), b, cursor);
        cursor += 9; // connection string and the voice digital port

        b[cursor++] = (byte) c.voiceRingingVolume;
        // added, not set: a connection string longer than 8 bytes has already written here, as in the C# code
        b[cursor] += (c.allowRoamingVoice ? 8 : 0) + (c.answerRoamingVoice ? 16 : 0)
                + (c.answerUnidentifiedVoicePhoneNumber ? 32 : 0) + (c.answerDifferentVoicePhoneNumber ? 64 : 0);

        return message(version, OUT_SET_CONFIGURATION, b);
    }

    static byte[] encodeGprs(int version, Gprs c) {
        byte[] b = new byte[64];
        b[0] = (byte) c.simCardSlot;
        fill(b, 1, 3, FILL);
        copy(bcd(c.networkId), b, 1);
        b[4] = (byte) bits(c.allowNational, c.allowRoaming, c.usePackRoaming, false, false, c.allowUdp, false,
                c.alwaysOpenedDisabled);
        putLe(b, 5, c.serverPortNumber, 2);
        fill(b, 7, 30, FILL);
        copy(utf8(c.userName), b, 7);
        fill(b, 37, 23, FILL);
        copy(utf8(c.password), b, 37);
        putLe(b, 60, c.reconnectTimeout, 1);
        putLe(b, 61, c.resendTimeout, 1);
        putLe(b, 62, c.reopenSocketTimeout, 1);
        b[63] = (byte) c.recloseSocketTimeout;
        return message(version, OUT_SET_GPRS, b);
    }

    static byte[] encodeExtraGprs(int version, ExtraGprs c) {
        byte[] b = new byte[64];
        b[0] = (byte) c.simCardSlot;
        fill(b, 1, 3, FILL);
        copy(bcd(c.networkId), b, 1);
        copy(utf8(c.accessPoint), b, 4);
        copy(utf8(c.serverAddress), b, 34);
        return message(version, OUT_SET_EXTRA_GPRS, b);
    }

    /** Only the V2 layout is sent (TMService always used it). */
    static byte[] encodeDriving(int version, Driving c) {
        byte[] b = new byte[51];
        putLe(b, 0, c.harshBrakingThreshold, 2);
        putLe(b, 2, c.harshAccelerationThreshold, 2);
        putLe(b, 4, c.harshCorneringThreshold, 2);
        putLe(b, 6, bits(c.navigatorDisabled, c.accelerometerWakeUp, c.mobiagProfile, c.hasTaximeter), 2);
        putLe(b, 8, c.driverKeyBuzzerFrequency, 2);
        putLe(b, 10, c.immobilizationDelay, 2);
        putLe(b, 20, c.pdopFilterThreshold, 1);
        putLe(b, 21, c.hdopFilterThreshold, 1);
        putLe(b, 22, c.vdopFilterThreshold, 1);
        putLe(b, 23, c.vehicleType, 1);
        putLe(b, 24, c.timeOn, 1);
        putLe(b, 25, c.timeOff, 1);
        putLe(b, 26, c.speedLimitValue, 2);
        b[28] = (byte) c.aliveTimer;
        b[29] = (byte) c.wakeUpTimer;
        b[30] = (byte) c.brakeSensorTimer;
        b[31] = (byte) c.analogConfiguration;

        int rotation = 0;
        if (c.rotationProfile >= 0 && c.rotationProfile <= 3) {
            rotation = c.rotationProfile << 5;
        }
        putLe(b, 32, drivingBits(c) | rotation | (c.distanceTravelled ? 0x80 : 0), 2);
        b[34] = (byte) c.rotationSensorTimeout;
        b[35] = (byte) c.fuelSamples;
        b[36] = (byte) c.input1;
        b[37] = (byte) c.input2;
        b[38] = (byte) c.output;
        b[39] = (byte) c.timeout;
        putLe(b, 40, c.satelliteActivationTimeout, 2);
        b[42] = (byte) c.ignitionEnable;
        b[43] = (byte) bits(c.sunday, c.monday, c.tuesday, c.wednesday, c.thursday, c.friday, c.saturday);
        b[44] = (byte) c.hours;
        b[45] = (byte) c.minutes;
        putLe(b, 46, c.maxDistance, 4);
        b[50] = (byte) c.accelerometerFrontFace;
        return message(version, OUT_SET_DRIVING_V2, b);
    }

    static byte[] encodeReset24h(int version, Reset24h c) {
        byte[] b = new byte[65];
        putLe(b, 0, c.dayOfWeek, 1);
        putLe(b, 1, c.hours, 1);
        putLe(b, 2, c.minutes, 1);
        return message(version, OUT_SET_RESET_24H, b);
    }

    static byte[] encodeComPort(int version, ComPort c) {
        byte[] b = new byte[14];
        int[] values = {
            c.can1PortFunction, c.can1SubFunction, c.can2PortFunction, c.can2SubFunction,
            c.rs485PortFunction, c.rs485SubFunction, c.uartaPortFunction, c.uartaSubFunction,
            c.uartbPortFunction, c.uartbSubFunction};
        for (int i = 0; i < values.length; i++) {
            putLe(b, i, values[i], 1);
        }
        return message(version, OUT_SET_COM_PORT, b);
    }

    /** Whitelist insert of the given ids (at most {@link #WHITELIST_BATCH}), each as 5 bytes. */
    static byte[] encodeWhitelistInsert(int version, String[] ids) {
        byte[] b = new byte[1 + ids.length * 5];
        b[0] = (byte) ids.length;
        int cursor = 1;
        for (String id : ids) {
            String hex = String.format("%010X", Long.parseLong(id.trim()));
            byte[] key = new byte[hex.length() / 2];
            for (int i = 0; i < key.length; i++) {
                key[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
            System.arraycopy(key, 0, b, cursor, key.length);
            cursor += key.length;
        }
        return message(version, OUT_WHITELIST_INSERT, b);
    }

    static byte[] encodeVehicle(int version, Vehicle c) {
        return encodeVehicle(version, c, XPERT_SET_VEHICLE);
    }

    /** The TMService also sends the vehicle configuration with the get command ({@link #XPERT_GET_VEHICLE}). */
    static byte[] encodeVehicle(int version, Vehicle c, int command) {
        byte[] b = new byte[17];
        int first = (c.hasTachograph ? 1 << 15 : 0) + (c.hasThermoking ? 1 << 14 : 0) + c.canProtocolId;
        putShortBe(b, 0, first);
        putShortBe(b, 2, c.xpertHighRpm);
        putShortBe(b, 4, c.xpertLowRpm);
        putShortBe(b, 6, c.xpertHighRpmEco);
        putShortBe(b, 8, c.xpertLowRpmEco);
        putShortBe(b, 10, c.harshBrakingThreshold);
        putShortBe(b, 12, c.harshAccelerationThreshold);
        putShortBe(b, 14, c.xpertHighEngTemperature);
        b[16] = (byte) c.tachoProtocolId;
        return xpertCommand(version, command, b);
    }

    static byte[] encodeAlternatorPoles(int version, int poles) {
        byte[] b = new byte[2];
        putBe(b, 0, poles, 2);
        return xpertCommand(version, XPERT_SET_ALTERNATOR_POLES, b);
    }

    /**
     * Configuration SMS text: tells the unit (by its temporary id) which APN to use and which server to connect to.
     * Each nibble is written as '0' + value, so 10-15 become ':' to '?'.
     */
    static String technicalSms(String serverIp, int port, int tempId, String apn, String user, String password) {
        byte[] b = new byte[80];
        b[0] = 7;
        b[3] = 98;
        b[6] = 5;
        fill(b, 7, 60, FILL);
        b[73] = 5;
        b[75] = 5;
        b[76] = 30;
        b[78] = (byte) 131;
        System.arraycopy(utf8(apn), 0, b, 7, apn.length());
        System.arraycopy(utf8(user), 0, b, 37, user.length());
        System.arraycopy(utf8(password), 0, b, 52, password.length());
        System.arraycopy(ipv4(serverIp), 0, b, 67, 4);
        if (tempId < 0 || port < 0 || port > 0xFFFF) {
            throw new IllegalArgumentException("invalid temporary id or port");
        }
        b[5] = (byte) ((tempId % 65535) % 256);
        b[4] = (byte) ((tempId % 65535) / 256);
        b[72] = (byte) (port % 256);
        b[71] = (byte) (port / 256);
        b[79] = checksum(b, b.length);
        StringBuilder result = new StringBuilder(b.length * 2);
        for (byte value : b) {
            result.append((char) ((value & 0xFF) / 16 + '0')).append((char) ((value & 0xFF) % 16 + '0'));
        }
        return result.toString();
    }

    // ---------------------------------------------------------------- decoding

    /**
     * Decodes the contents of one unescaped message (version up to the checksum) of the types read during
     * configuration. Returns null for other types and for whitelist insert/erase answers (they carry nothing);
     * throws when the message is invalid (the C# decoder marked those records undecoded).
     */
    static Object decode(byte[] message) {
        int version = message[0] & 0xFF;
        if (version < V41 || version > V43) {
            throw new IllegalArgumentException("unsupported protocol version " + version);
        }
        int type = message[4] & 0xFF;
        switch (type) {
            case TYPE_XPERT_COMMAND:
                return decodeXpertResponse(version, message);
            case TYPE_WHITELIST_EXTRACT:
                return decodeWhitelist(version, message);
            default:
                break;
        }
        int length = contentsLength(type, version);
        if (length < 0) {
            return null;
        }
        int offset = 7 + (version == V41 ? 6 : 8);
        if (offset + length > message.length) {
            throw new IllegalArgumentException("message too short for type " + type);
        }
        byte[] contents = new byte[length];
        System.arraycopy(message, offset, contents, 0, length);
        switch (type) {
            case TYPE_GENERAL:
                return decodeGeneral(version, contents);
            case TYPE_GPRS:
                return decodeGprs(contents);
            case TYPE_EXTRA_GPRS:
                return decodeExtraGprs(contents);
            case TYPE_IDENTIFICATION:
                return decodeIdentification(contents);
            case TYPE_DRIVING:
            case TYPE_DRIVING_V2:
                return decodeDriving(contents);
            case TYPE_RESET_24H:
                return decodeReset24h(contents);
            default:
                return decodeComPort(contents);
        }
    }

    /** IMEI of a message (BCD after the header; protocol 4.3 drops the first digit). */
    static String imei(byte[] message) {
        int version = message[0] & 0xFF;
        String imei = bcd(message, 7, version == V41 ? 6 : 8);
        return version == V43 && !imei.isEmpty() ? imei.substring(1) : imei;
    }

    /** Length of the contents (after the IMEI) of a configuration message, -1 if not one. */
    static int contentsLength(int type, int version) {
        switch (type) {
            case TYPE_GENERAL:
                return version == V42 ? 68 : 64;
            case TYPE_GPRS:
            case TYPE_EXTRA_GPRS:
                return 64;
            case TYPE_IDENTIFICATION:
                return 74;
            case TYPE_DRIVING:
                return 36;
            case TYPE_DRIVING_V2:
            case TYPE_RESET_24H:
                return 65;
            case TYPE_COM_PORT:
                return 14;
            default:
                return -1;
        }
    }

    static General decodeGeneral(int version, byte[] b) {
        General c = new General();
        boolean v42 = version == V42;
        int cursor = 0;
        c.simCardSlot = b[cursor++] & 0xFF;
        c.clientNumber = (int) getBe(b, cursor, 2);
        int phoneLength = v42 ? 8 : 6;
        c.commDevicePhoneNumber = bcd(b, cursor + 2, phoneLength);
        c.unitPhoneNumber = bcd(b, cursor + 2 + phoneLength, phoneLength);
        cursor += v42 ? 18 : 14;

        c.networkId = bcdNibbles(b, cursor * 2, 5);
        c.immobilizationType = b[cursor + 3] & 0xFF;
        c.ignitionType = b[cursor + 4] & 0xFF;
        c.gprsUdpToTcpTimeout = b[cursor + 5] & 0xFF;
        c.gprsTcpToUdpTimeout = b[cursor + 6] & 0xFF;
        c.shutdownVoltage = b[cursor + 7] & 0xFF;
        c.lowConsumptionTimeout = (int) getLe(b, cursor + 8, 2);
        c.maxSpeedAllowed = Integer.parseInt(bcd(b, cursor + 10, 2));
        c.immobilizationSpeed = Integer.parseInt(bcd(b, cursor + 12, 1));
        cursor += 13;

        c.periodicity = (int) getLe(b, cursor, 2);
        c.periodicitySpeeding = (int) getLe(b, cursor + 2, 2);
        cursor += 4;

        int flags = b[cursor++] & 0xFF;
        c.routeCompressed = bit(flags, 0);
        c.answerRoamingData = bit(flags, 1);
        c.allowRoamingData = bit(flags, 2);
        c.storeRunningOnInternalBatteryChanges = bit(flags, 3);
        c.autoSendOnRunningOnInternalBattery = bit(flags, 4);
        c.storeDisconnectedGpsAntennaChanges = bit(flags, 5);
        c.autoSendOnDisconnectedGpsAntenna = bit(flags, 6);

        c.periodicityRoaming = (int) getLe(b, cursor, 2);
        c.periodicitySendGprs = (int) getLe(b, cursor + 2, 2);
        c.periodicitySendGprsRoaming = (int) getLe(b, cursor + 4, 2);
        c.gpsResetTimeout = (int) getLe(b, cursor + 6, 2);
        cursor += 8;

        flags = b[cursor++] & 0xFF;
        c.autoSendOnFirstLocation = bit(flags, 0);
        c.autoSendOnSimChange = bit(flags, 1);
        c.autoSendOnShutdown = bit(flags, 2);
        c.autoSendOnSpeeding = bit(flags, 3);
        c.autoSendOnIgnition = bit(flags, 4);
        c.allowSmsOnRoaming = bit(flags, 5);
        c.autoSendOnImmobilized = bit(flags, 6);

        c.firmwareVersion = (int) getBe(b, cursor, 2);
        c.bootLoaderVersion = (int) getBe(b, cursor + 2, 2);
        cursor += 4;

        int types = b[cursor] & 0xFF;
        int store = (b[cursor + 1] & 0xFF) + (b[cursor + 2] & 0xFF) * 256 + (b[cursor + 3] & 0xFF) * 65536;
        int send = (b[cursor + 4] & 0xFF) + (b[cursor + 5] & 0xFF) * 256 + (b[cursor + 6] & 0xFF) * 65536;
        for (int i = 0; i < c.digitalPorts.length; i++) {
            DigitalPort port = c.digitalPorts[i];
            if (i < 8) {
                port.typeInput = bit(types, i);
            }
            port.autoStoreOnOffToOn = bit(store, i * 2);
            port.autoStoreOnOnToOff = bit(store, i * 2 + 1);
            port.autoSendOnOffToOn = bit(send, i * 2);
            port.autoSendOnOnToOff = bit(send, i * 2 + 1);
            port.voiceAnswerButton = (b[cursor + 15] & 0xFF) == i + 1;
        }
        cursor += 7;

        c.connectionString = string(b, cursor, 8);
        cursor += 9;

        c.voiceRingingVolume = b[cursor++] & 0xFF;
        int voice = b[cursor] & 0xFF;
        c.allowRoamingVoice = (voice & 8) != 0;
        c.answerRoamingVoice = (voice & 16) != 0;
        c.answerUnidentifiedVoicePhoneNumber = (voice & 32) != 0;
        c.answerDifferentVoicePhoneNumber = (voice & 64) != 0;
        return c;
    }

    static Gprs decodeGprs(byte[] b) {
        Gprs c = new Gprs();
        c.simCardSlot = b[0] & 0xFF;
        c.networkId = bcd(b, 1, 3);
        if (c.networkId.length() > 5) {
            c.networkId = c.networkId.substring(0, 5);
        }
        int flags = b[4] & 0xFF;
        c.allowNational = bit(flags, 0);
        c.allowRoaming = bit(flags, 1);
        c.usePackRoaming = bit(flags, 2);
        c.allowUdp = bit(flags, 5);
        c.alwaysOpenedDisabled = bit(flags, 7);
        c.serverPortNumber = (int) getLe(b, 5, 2);
        c.userName = string(b, 7, 30);
        c.password = string(b, 37, 23);
        c.reconnectTimeout = (int) getLe(b, 60, 1);
        c.resendTimeout = (int) getLe(b, 61, 1);
        c.reopenSocketTimeout = (int) getLe(b, 62, 1);
        c.recloseSocketTimeout = b[63] & 0xFF;
        return c;
    }

    static ExtraGprs decodeExtraGprs(byte[] b) {
        ExtraGprs c = new ExtraGprs();
        c.simCardSlot = b[0] & 0xFF;
        c.networkId = bcd(b, 1, 3).substring(0, 5);
        c.accessPoint = string(b, 4, 30);
        c.serverAddress = string(b, 34, 30);
        return c;
    }

    /** Decodes the 36 byte (type 16) or 65 byte (type 29, V2) driving configuration. */
    static Driving decodeDriving(byte[] b) {
        Driving c = new Driving();
        c.v2 = b.length == 65;
        c.harshBrakingThreshold = (int) getLe(b, 0, 2);
        c.harshAccelerationThreshold = (int) getLe(b, 2, 2);
        c.harshCorneringThreshold = (int) getLe(b, 4, 2);
        int cursor = 6;
        if (c.v2) {
            int flags = (int) getLe(b, 6, 2);
            c.navigatorDisabled = bit(flags, 0);
            c.accelerometerWakeUp = bit(flags, 1);
            c.mobiagProfile = bit(flags, 2);
            c.hasTaximeter = bit(flags, 3);
            c.driverKeyBuzzerFrequency = (int) getLe(b, 8, 2);
            c.immobilizationDelay = (int) getLe(b, 10, 2);
            if (getLe(b, 12, 2) != 0) {
                c.navigatorDisabled = false;
                c.accelerometerWakeUp = false;
                c.mobiagProfile = false;
                c.hasTaximeter = false;
                c.driverKeyBuzzerFrequency = 0;
                c.immobilizationDelay = 0;
            }
            cursor = 20;
        } else {
            c.xpertHighRpmEco = (int) getLe(b, 6, 2);
            c.xpertLowRpmEco = (int) getLe(b, 8, 2);
            c.xpertHighRpm = (int) getLe(b, 10, 2);
            c.xpertLowRpm = (int) getLe(b, 12, 2);
            c.xpertHighEngTemperature = (int) getLe(b, 14, 2);
            c.xpertFmsHarshBrakeThreshold = (int) getLe(b, 16, 2);
            c.xpertFmsHarshAccelerationThreshold = (int) getLe(b, 18, 2);
            cursor = 20;
        }
        c.pdopFilterThreshold = (int) getLe(b, cursor, 1);
        c.hdopFilterThreshold = (int) getLe(b, cursor + 1, 1);
        c.vdopFilterThreshold = (int) getLe(b, cursor + 2, 1);
        c.xpertFirmwareVersion = (int) getLe(b, cursor + 3, 3);
        cursor += 6;
        c.timeOn = (int) getLe(b, cursor, 1);
        c.timeOff = (int) getLe(b, cursor + 1, 1);
        c.speedLimitValue = (int) getLe(b, cursor + 2, 2);
        cursor += 4;
        c.aliveTimer = b[cursor] & 0xFF;
        c.wakeUpTimer = b[cursor + 1] & 0xFF;
        c.brakeSensorTimer = b[cursor + 2] & 0xFF;
        c.analogConfiguration = b[cursor + 3] & 0xFF;
        cursor += 4;

        int flags = (int) getLe(b, cursor, 2);
        if (c.v2) {
            c.distanceTravelled = bit(flags, 7);
            c.rotationProfile = (flags >> 5) & 3;
        } else {
            c.speedLimitFilter = bit(flags, 7);
            c.headingFilter = bit(flags, 6);
            c.speedingFilter = bit(flags, 5);
        }
        c.temperatureChangesStore = bit(flags, 4);
        c.headingChangesStore = bit(flags, 3);
        c.aliveLocationStore = bit(flags, 2);
        c.enclosureOpenedSms = bit(flags, 1);
        c.enclosureOpenedStore = bit(flags, 0);
        c.speedingBuzzerAlarm = bit(flags, 15);
        c.navigatorFw1750 = bit(flags, 14);
        c.concreteMixerDrumMode = bit(flags, 13);
        c.peripheralsPowerEnable = bit(flags, 12);
        c.speedLimitAlarm = bit(flags, 11);
        c.harshCorneringAlarm = bit(flags, 10);
        c.harshAccelerationAlarm = bit(flags, 9);
        c.harshBrakingAlarm = bit(flags, 8);
        if (!c.v2) {
            return c;
        }
        cursor += 2;

        c.rotationSensorTimeout = b[cursor] & 0xFF;
        c.fuelSamples = b[cursor + 1] & 0xFF;
        c.input1 = b[cursor + 2] & 0xFF;
        c.input2 = b[cursor + 3] & 0xFF;
        c.output = b[cursor + 4] & 0xFF;
        c.timeout = b[cursor + 5] & 0xFF;
        c.satelliteActivationTimeout = (int) getLe(b, cursor + 6, 2);
        c.ignitionEnable = b[cursor + 8] & 0xFF;
        int days = b[cursor + 9] & 0xFF;
        c.sunday = bit(days, 0);
        c.monday = bit(days, 1);
        c.tuesday = bit(days, 2);
        c.wednesday = bit(days, 3);
        c.thursday = bit(days, 4);
        c.friday = bit(days, 5);
        c.saturday = bit(days, 6);
        c.hours = b[cursor + 10] & 0xFF;
        c.minutes = b[cursor + 11] & 0xFF;
        c.maxDistance = (int) getLe(b, cursor + 12, 4);
        cursor += 16;

        c.accelerometerFrontFace = b[cursor] & 0xFF;
        c.turnAxis = b[cursor + 1] & 0xFF;
        c.accelAxis = b[cursor + 2] & 0xFF;
        c.brakeAxis = b[cursor + 3] & 0xFF;
        c.xOffset = axisOffset(b, cursor + 4);
        c.yOffset = axisOffset(b, cursor + 7);
        c.zOffset = axisOffset(b, cursor + 10);
        if (c.xOffset == 0 && c.yOffset == 0 && c.zOffset == 0) {
            c.accelerometerFrontFace = 0; // accelerometer not configured
        }
        return c;
    }

    static Reset24h decodeReset24h(byte[] b) {
        Reset24h c = new Reset24h();
        c.dayOfWeek = (int) getLe(b, 0, 1);
        c.hours = (int) getLe(b, 1, 1);
        c.minutes = (int) getLe(b, 2, 1);
        c.resetEnabled = c.dayOfWeek > 0;
        return c;
    }

    static ComPort decodeComPort(byte[] b) {
        ComPort c = new ComPort();
        c.can1PortFunction = b[0] & 0xFF;
        c.can1SubFunction = b[1] & 0xFF;
        c.can2PortFunction = b[2] & 0xFF;
        c.can2SubFunction = b[3] & 0xFF;
        c.rs485PortFunction = b[4] & 0xFF;
        c.rs485SubFunction = b[5] & 0xFF;
        c.uartaPortFunction = b[6] & 0xFF;
        c.uartaSubFunction = b[7] & 0xFF;
        c.uartbPortFunction = b[8] & 0xFF;
        c.uartbSubFunction = b[9] & 0xFF;
        return c;
    }

    static Identification decodeIdentification(byte[] b) {
        Identification c = new Identification();
        c.tempId = (int) getBe(b, 0, 2);
        c.firmware = (int) getBe(b, 2, 2);
        c.bootloader = b[4] & 0xFF;
        c.protocolVersion = b[5] & 0xFF;
        c.motherBoardVersion = b[6] & 0xFF;
        c.gsmModel = b[7] & 0xFF;
        c.gpsModel = b[8] & 0xFF;
        c.gpsManufacturer = ascii(b, 9, 16);
        c.gsmModelDesc = ascii(b, 25, 16);
        c.gsmRevision = ascii(b, 41, 16);
        c.gsmImei = ascii(b, 57, 16).replace("\0", "");
        return c;
    }

    /** Whitelist extract answer, from the whole message (the ids follow the IMEI and a 2 byte count). */
    static Whitelist decodeWhitelist(int version, byte[] message) {
        Whitelist c = new Whitelist();
        int imeiLength = version == V42 || version == V43 ? 8 : 6;
        if (message.length > 7 + imeiLength) {
            int count = (int) getBe(message, 7 + imeiLength, 2);
            if (count > WHITELIST_BATCH) {
                c.remain = count;
                count = WHITELIST_BATCH;
            }
            c.rfids = new String[count];
            for (int i = 0; i < count; i++) {
                int offset = i * 5 + 9 + imeiLength;
                if (offset + 5 > message.length) {
                    throw new IllegalArgumentException("whitelist id past the end of the message");
                }
                c.rfids[i] = String.valueOf(getBe(message, offset, 5));
            }
        }
        return c;
    }

    /** Xpert remote command answer, from the whole message. */
    static XpertResponse decodeXpertResponse(int version, byte[] message) {
        int overhead = version > V41 ? 16 : 14;
        byte[] contents = new byte[message.length - overhead];
        System.arraycopy(message, overhead - 1, contents, 0, contents.length);
        XpertResponse c = new XpertResponse();
        c.length = contents[1] & 0xFF;
        c.command = contents[2] & 0xFF;
        c.rawContent = ascii(contents, 3, contents.length - 3);
        switch (c.command) {
            case XPERT_GET_FIRMWARE:
                c.content = c.rawContent.substring(3, 8);
                break;
            case XPERT_GET_VEHICLE:
                c.content = decodeVehicle(c.rawContent.split(";", -1));
                break;
            default:
                c.undecoded = true;
                break;
        }
        return c;
    }

    private static Vehicle decodeVehicle(String[] s) {
        Vehicle c = new Vehicle();
        byte[] first = hexBytes(s[0]);
        c.hasTachograph = bit(first[0] & 0xFF, 7);
        c.hasThermoking = bit(first[0] & 0xFF, 6);
        first[0] &= 0x3F;
        c.canProtocolId = (first[0] & 0xFF) * 256 + (first[1] & 0xFF);
        c.xpertHighRpmEco = parseUnsigned(s[1], 0xFFFF);
        c.xpertLowRpmEco = parseUnsigned(s[2], 0xFFFF);
        c.xpertHighRpm = parseUnsigned(s[3], 0xFFFF);
        c.xpertLowRpm = parseUnsigned(s[4], 0xFFFF);
        c.xpertHighEngTemperature = parseUnsigned(s[5], 0xFFFF);
        c.harshBrakingThreshold = roundUnsigned(100 * Float.parseFloat(s[6].trim()));
        c.harshAccelerationThreshold = roundUnsigned(100 * Float.parseFloat(s[7].trim()));
        if (s.length > 8 && !s[8].isEmpty()) {
            c.tachoProtocolId = parseUnsigned(s[8], 0xFF);
        }
        return c;
    }

    // ---------------------------------------------------------------- helpers (C# SerializerHelper semantics)

    /** Little endian, as SerializerHelper.SetGetValueInByteArray (division based, like the C# code). */
    private static void putLe(byte[] b, int position, long value, int length) {
        for (int i = 0; i < length; i++) {
            b[position + i] = (byte) (value % 256);
            value /= 256;
        }
    }

    private static long getLe(byte[] b, int position, int length) {
        long value = 0;
        for (int i = 0; i < length; i++) {
            value += (b[position + i] & 0xFF) << (i * 8);
        }
        return value;
    }

    /** Big endian, as SerializerHelper.SetGetValueInByteArrayLBF. */
    private static void putBe(byte[] b, int position, long value, int length) {
        for (int i = 0; i < length; i++) {
            b[position + i] = (byte) (value >> ((length - i - 1) * 8));
        }
    }

    private static long getBe(byte[] b, int position, int length) {
        long value = 0;
        for (int i = 0; i < length; i++) {
            value = (value << 8) | (b[position + i] & 0xFF);
        }
        return value;
    }

    /** Unsigned 16 bit big endian, as SerializerHelper.SetShortInByteArray. */
    private static void putShortBe(byte[] b, int position, int value) {
        value &= 0xFFFF;
        b[position] = (byte) (value / 256);
        b[position + 1] = (byte) (value % 256);
    }

    private static int bits(boolean... values) {
        int result = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i]) {
                result |= 1 << i;
            }
        }
        return result;
    }

    /** Driving configuration bits 0-4 and 8-15 of the V2 layout (5-7 are the rotation profile and distance). */
    private static int drivingBits(Driving c) {
        int result = bits(c.enclosureOpenedStore, c.enclosureOpenedSms, c.aliveLocationStore, c.headingChangesStore,
                c.temperatureChangesStore);
        return result | bits(c.harshBrakingAlarm, c.harshAccelerationAlarm, c.harshCorneringAlarm,
                c.speedLimitAlarm, c.peripheralsPowerEnable, c.concreteMixerDrumMode, c.navigatorFw1750,
                c.speedingBuzzerAlarm) << 8;
    }

    private static boolean bit(int value, int position) {
        return (value & (1 << position)) != 0;
    }

    private static void fill(byte[] b, int position, int length, byte value) {
        for (int i = 0; i < length; i++) {
            b[position + i] = value;
        }
    }

    private static void copy(byte[] source, byte[] target, int position) {
        System.arraycopy(source, 0, target, position, source.length);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    /** UTF-8 string with the 0 and ':' padding removed from both ends. */
    private static String string(byte[] b, int position, int length) {
        return trim(new String(b, position, length, StandardCharsets.UTF_8), "\0:");
    }

    /** ASCII as .NET decodes it: bytes above 127 become '?'. */
    private static String ascii(byte[] b, int position, int length) {
        StringBuilder result = new StringBuilder(length);
        for (int i = position; i < position + length; i++) {
            result.append(b[i] >= 0 ? (char) b[i] : '?');
        }
        return result.toString();
    }

    private static String trim(String value, String characters) {
        int start = 0;
        int end = value.length();
        while (start < end && characters.indexOf(value.charAt(start)) >= 0) {
            start++;
        }
        while (end > start && characters.indexOf(value.charAt(end - 1)) >= 0) {
            end--;
        }
        return value.substring(start, end);
    }

    /** Digits to BCD, two per byte, a trailing odd digit padded with 0xA (SerializerHelper.ConvertStringToBcd). */
    private static byte[] bcd(String number) {
        byte[] result = new byte[number.length() / 2 + number.length() % 2];
        for (int i = 0; i < number.length(); i++) {
            int digit = number.charAt(i) - '0';
            result[i / 2] = (byte) (i % 2 == 0 ? (digit << 4) + 0xA : result[i / 2] + digit - 0xA);
        }
        return result;
    }

    /** BCD bytes to digits, padding nibbles (0xA, shown as ':') removed from both ends. */
    private static String bcd(byte[] b, int position, int length) {
        return bcdNibbles(b, position * 2, length * 2);
    }

    private static String bcdNibbles(byte[] b, int nibblePosition, int nibbleLength) {
        StringBuilder result = new StringBuilder(nibbleLength);
        for (int i = nibblePosition; i < nibblePosition + nibbleLength; i++) {
            int value = b[i / 2] & 0xFF;
            result.append((char) ((i % 2 == 0 ? value >> 4 : value & 0x0F) + '0'));
        }
        return trim(result.toString(), ":");
    }

    /** As .NET ToString("0000"): zero padded, sign in front. */
    private static String padded(int value, int width) {
        String digits = String.valueOf(Math.abs((long) value));
        StringBuilder result = new StringBuilder(value < 0 ? "-" : "");
        for (int i = digits.length(); i < width; i++) {
            result.append('0');
        }
        return result.append(digits).toString();
    }

    private static float axisOffset(byte[] b, int position) {
        int result = Integer.parseInt(bcd(b, position, 3));
        if (result >= 100000) {
            result = -(result - 100000);
        }
        return result / 10000.0f;
    }

    /** Hex bytes as .NET BitConverter prints them ("0A-1B" or "0A1B", optional 0x prefix). */
    private static byte[] hexBytes(String value) {
        String hex = value.startsWith("0x") ? value.substring(2) : value.startsWith("x") ? value.substring(1) : value;
        hex = hex.replace("-", "").replace("\r", "").replace("\n", "").toUpperCase();
        byte[] result = new byte[hex.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

    /** As .NET Convert.ToUInt16 / ToByte of a string: whitespace allowed, out of range is an error. */
    private static int parseUnsigned(String value, int max) {
        int result = Integer.parseInt(value.trim());
        if (result < 0 || result > max) {
            throw new NumberFormatException("out of range: " + value);
        }
        return result;
    }

    /** As .NET Convert.ToUInt16(float): round half to even, out of range is an error. */
    private static int roundUnsigned(float value) {
        double rounded = Math.rint(value);
        if (Double.isNaN(rounded) || rounded < 0 || rounded > 0xFFFF) {
            throw new NumberFormatException("out of range: " + value);
        }
        return (int) rounded;
    }

    private static byte[] ipv4(String address) {
        String[] parts = address.trim().split("\\.");
        if (parts.length != 4) {
            throw new IllegalArgumentException("not an IPv4 address: " + address);
        }
        byte[] result = new byte[4];
        for (int i = 0; i < 4; i++) {
            result[i] = (byte) parseUnsigned(parts[i], 0xFF);
        }
        return result;
    }

}
