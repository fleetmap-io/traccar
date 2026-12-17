package org.traccar.protocol;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Configuration messages of the Tasoni open protocol (ICP units), ported from UnitProtocol OpenSerializer,
 * OpenUnitRecord and SerializationUtils.GetOpenTechnicalMessage. Byte for byte what the TMService and
 * ConfigSaver send and read, quirks included.
 */
final class TasoniOpenConfig {

    static final int VERSION = TasoniOpenRecord.VERSION;

    // messages from the unit
    static final int TYPE_UNIT_CONFIGURATION = 0x21;
    static final int TYPE_GPRS_CONFIGURATION = 0x22;
    static final int TYPE_VEHICLE_AND_DRIVING = 0x26;
    static final int TYPE_UNIT_IDENTIFICATION = 0x92;

    // messages to the unit
    static final int OUT_GET_LOCATION = 0x21;
    static final int OUT_SET_UNIT_CONFIGURATION = 0x24;
    static final int OUT_GET_UNIT_CONFIGURATION = 0x25;
    static final int OUT_SET_GPRS_CONFIGURATION = 0x26;
    static final int OUT_GET_GPRS_CONFIGURATION = 0x27;
    static final int OUT_SET_VEHICLE_AND_DRIVING = 0x2F;
    static final int OUT_GET_VEHICLE_AND_DRIVING = 0x30;
    static final int OUT_SET_UNIT_IDENTIFICATION = 0x93;

    /** Version (1), IMEI (8 bytes BCD) and type (1). */
    private static final int HEADER = 10;

    private static final int GENERAL_LENGTH = 28;
    private static final int VEHICLE_LENGTH = 17;
    private static final int IDENTIFICATION_LENGTH = 58;

    private TasoniOpenConfig() {
    }

    /** OpenConfiguration, with the C# defaults. */
    static final class General {
        int vehicleType;
        int immobilizationType;
        int ignitionType;
        int udpToTcp;
        int tcpToUdp;
        int lowPowerTimeout;
        int maximumSpeed = 120;
        int immobilizationSpeed;
        int routeRecordingNationalTimer = 60;
        int routeRecordingRoamingTimer = 60;
        int routeRecordingOverspeedTimer;
        int gprsSendingNationalTimer = 60;
        int gprsSendingRoamingTimer = 300;
        int gpsResetTimeout = 3600;
        boolean routeCompression = true;
        boolean recordPowerSourceChangeEvents = true;
        boolean recordEnclosureOpeningEvents = true;
        boolean recordHeadingChangeEvents = true;
        boolean recordTemperatureChangeEvents;
        boolean speedLimitBuzzerAlarm;
        /** Never sent nor read by the C# code. */
        boolean harshBuzzerAlarm;
        /** Recording trigger of each digital port, 0 to 3. */
        int[] digitalPorts = new int[5];
        int gprsReconnectTimeout = 1;
        int gprsReopenSocketTimeout = 1;
        int gprsCloseSocketTimeout = 10;
    }

    /** OpenGprsConfiguration, with the C# defaults. */
    static final class Gprs {
        boolean allowNational = true;
        boolean allowRoaming;
        /** Read from the unit, never sent (the C# code always writes the bit as 0). */
        boolean allowUdp;
        String serverAddress = "gps.pinme.io";
        int serverPort = 9090;
        String accessPoint = "";
        String userName = "";
        String password = "";
    }

    /** OpenVehicleAndDrivingConfig. */
    static final class Vehicle {
        /** Read only: the unit has a CAN vehicle when the vehicle id is not 0. */
        boolean canBusEnabled;
        int vehicleId;
        boolean hasTachograph;
        boolean hasThermoking;
        int highRpm;
        int lowRpm;
        int highRpmEco;
        int lowRpmEco;
        int harshBrakingThreshold;
        int harshAccelerationThreshold;
        int highEngineTemperature;
        int tachoProtocolId;
    }

    /** UnitIdentMessage of an open protocol unit. */
    static final class Identification {
        int tempId;
        int firmware;
        int bootloader;
        int protocolVersion;
        int motherBoardVersion;
        int gsmModel;
        int gpsModel;
        String gpsManufacturer;
        String gsmModelDescription;
        String gsmRevision;
        String imei;
    }

    // ---------------------------------------------------------------- encoding

    /** Version, type, argument and CRC16 (low byte first), not yet escaped. */
    static byte[] message(int type, byte[] argument) {
        byte[] result = new byte[2 + argument.length + 2];
        result[0] = (byte) VERSION;
        result[1] = (byte) type;
        System.arraycopy(argument, 0, result, 2, argument.length);
        int crc = TasoniOpenProtocolDecoder.crc16(Arrays.copyOf(result, result.length - 2));
        result[result.length - 2] = (byte) crc;
        result[result.length - 1] = (byte) (crc >> 8);
        return result;
    }

    static byte[] request(int type) {
        return message(type, new byte[0]);
    }

    /** Two STX, the message with STX, ETX and DLE escaped by a DLE, and ETX. */
    static byte[] frame(byte[] message) {
        byte[] buffer = new byte[message.length * 2 + 3];
        int length = 0;
        buffer[length++] = TasoniOpenFrameDecoder.STX;
        buffer[length++] = TasoniOpenFrameDecoder.STX;
        for (byte b : message) {
            int value = b & 0xFF;
            if (value == TasoniOpenFrameDecoder.STX || value == TasoniOpenFrameDecoder.ETX
                    || value == TasoniOpenFrameDecoder.DLE) {
                buffer[length++] = TasoniOpenFrameDecoder.DLE;
            }
            buffer[length++] = b;
        }
        buffer[length++] = TasoniOpenFrameDecoder.ETX;
        return Arrays.copyOf(buffer, length);
    }

    static byte[] encodeGeneral(General c) {
        byte[] b = new byte[GENERAL_LENGTH];
        putLe(b, 0, c.vehicleType, 1);
        putLe(b, 1, c.immobilizationType, 1);
        putLe(b, 2, c.ignitionType, 1);
        putLe(b, 3, c.udpToTcp, 1);
        putLe(b, 4, c.tcpToUdp, 1);
        putShortLe(b, 5, c.lowPowerTimeout);
        putShortLe(b, 7, c.maximumSpeed);
        putLe(b, 9, c.immobilizationSpeed, 1);
        putShortLe(b, 10, c.routeRecordingNationalTimer);
        putShortLe(b, 12, c.routeRecordingRoamingTimer);
        putShortLe(b, 14, c.routeRecordingOverspeedTimer);
        putShortLe(b, 16, c.gprsSendingNationalTimer);
        putShortLe(b, 18, c.gprsSendingRoamingTimer);
        putShortLe(b, 20, c.gpsResetTimeout);
        b[22] = (byte) bits(c.routeCompression, c.recordPowerSourceChangeEvents, c.recordEnclosureOpeningEvents,
                c.recordHeadingChangeEvents, c.recordTemperatureChangeEvents, c.speedLimitBuzzerAlarm);
        int ports = 0;
        for (int i = 0; i < 4; i++) {
            ports |= digitalPort(c.digitalPorts[i]) << (i * 2);
        }
        b[23] = (byte) ports;
        b[24] = (byte) digitalPort(c.digitalPorts[4]);
        putLe(b, 25, c.gprsReconnectTimeout, 1);
        putLe(b, 26, c.gprsReopenSocketTimeout, 1);
        putLe(b, 27, c.gprsCloseSocketTimeout, 1);
        return message(OUT_SET_UNIT_CONFIGURATION, b);
    }

    static byte[] encodeGprs(Gprs c) {
        byte[] address = utf8(c.serverAddress);
        byte[] accessPoint = utf8(c.accessPoint);
        byte[] userName = utf8(c.userName);
        byte[] password = utf8(c.password);
        byte[] b = new byte[1 + 2 + address.length + accessPoint.length + userName.length + password.length + 4];
        b[0] = (byte) bits(c.allowNational, c.allowRoaming);
        int cursor = 1;
        cursor = putTerminated(b, cursor, address);
        putShortLe(b, cursor, c.serverPort);
        cursor += 2;
        cursor = putTerminated(b, cursor, accessPoint);
        cursor = putTerminated(b, cursor, userName);
        putTerminated(b, cursor, password);
        return message(OUT_SET_GPRS_CONFIGURATION, b);
    }

    static byte[] encodeVehicle(Vehicle c) {
        byte[] b = new byte[VEHICLE_LENGTH];
        int first = (c.hasTachograph ? 1 << 15 : 0) + (c.hasThermoking ? 1 << 14 : 0) + c.vehicleId;
        putShortLe(b, 0, first);
        putShortLe(b, 2, c.highRpm);
        putShortLe(b, 4, c.lowRpm);
        putShortLe(b, 6, c.highRpmEco);
        putShortLe(b, 8, c.lowRpmEco);
        putShortLe(b, 10, c.harshBrakingThreshold);
        putShortLe(b, 12, c.harshAccelerationThreshold);
        putShortLe(b, 14, c.highEngineTemperature);
        b[16] = (byte) c.tachoProtocolId;
        return message(OUT_SET_VEHICLE_AND_DRIVING, b);
    }

    /**
     * Configuration SMS text of an open protocol unit: tells the unit (by its temporary id) which APN to use and
     * which server to connect to, in a 6 bit printable encoding.
     */
    static String technicalSms(String server, int port, int tempId, String apn, String user, String password) {
        byte[] address = utf8(server);
        byte[] accessPoint = utf8(apn);
        byte[] userName = utf8(user);
        byte[] secret = utf8(password);
        byte[] b = new byte[1 + 1 + 2 + 1 + 1 + 2 + address.length + accessPoint.length + userName.length
                + secret.length + 4];
        b[0] = (byte) VERSION;
        b[1] = (byte) OUT_SET_UNIT_IDENTIFICATION;
        putShortLe(b, 2, tempId % 65535);
        b[4] = 1; // timeout, minutes
        b[5] = (byte) bits(true, true);
        int cursor = putTerminated(b, 6, address);
        putShortLe(b, cursor, port);
        cursor += 2;
        cursor = putTerminated(b, cursor, accessPoint);
        cursor = putTerminated(b, cursor, userName);
        putTerminated(b, cursor, secret);
        int crc = TasoniOpenProtocolDecoder.crc16(b);
        byte[] message = Arrays.copyOf(b, b.length + 2);
        message[b.length] = (byte) crc;
        message[b.length + 1] = (byte) (crc >> 8);
        return sixBit(message);
    }

    /** Every 3 nibbles become 2 printable characters ('0' + 6 bits, skipping '@' and '[' to '`'). */
    private static String sixBit(byte[] message) {
        int length = message.length * 2;
        int[] nibbles = new int[length];
        for (int i = 0; i < message.length; i++) {
            nibbles[i * 2] = (message[i] & 0xFF) / 16;
            nibbles[i * 2 + 1] = message[i] & 0x0F;
        }
        StringBuilder result = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            int high = nibbles[i++] * 16;
            int low = i >= length ? 0 : nibbles[i];
            result.append(sixBitChar((low + high) / 4));
            if (i >= length) {
                break;
            }
            high = nibbles[i++] * 16;
            low = i >= length ? 0 : nibbles[i];
            result.append(sixBitChar((low + high) & 0x3F));
        }
        return result.toString();
    }

    private static char sixBitChar(int value) {
        int c = value + '0';
        if (c > 0x3F) {
            c++;
        }
        if (c > 0x5A) {
            c += 0x06;
        }
        return (char) c;
    }

    // ---------------------------------------------------------------- decoding

    /**
     * Decodes one unescaped message (version up to and including the CRC) of the types read during configuration.
     * Returns null for other types and for a GPRS configuration with a field too long (as the C# code); throws when
     * the message is invalid.
     */
    static Object decode(byte[] message) {
        imei(message);
        int version = message[0] & 0xFF;
        if (version != VERSION) {
            throw new IllegalArgumentException("unsupported protocol version " + version);
        }
        int type = message[9] & 0xFF;
        int length;
        switch (type) {
            case TYPE_UNIT_CONFIGURATION:
                length = GENERAL_LENGTH;
                break;
            case TYPE_VEHICLE_AND_DRIVING:
                length = VEHICLE_LENGTH;
                break;
            case TYPE_UNIT_IDENTIFICATION:
                length = IDENTIFICATION_LENGTH;
                break;
            case TYPE_GPRS_CONFIGURATION:
                length = message.length - HEADER;
                break;
            default:
                return null;
        }
        if (HEADER + length > message.length) {
            throw new IllegalArgumentException("message too short for type " + type);
        }
        byte[] contents = Arrays.copyOfRange(message, HEADER, HEADER + length);
        switch (type) {
            case TYPE_UNIT_CONFIGURATION:
                return decodeGeneral(contents);
            case TYPE_VEHICLE_AND_DRIVING:
                return decodeVehicle(contents);
            case TYPE_UNIT_IDENTIFICATION:
                return decodeIdentification(contents, imei(message));
            default:
                return decodeGprs(contents);
        }
    }

    /** IMEI of a message (8 bytes BCD after the version, first digit dropped). */
    static String imei(byte[] message) {
        StringBuilder result = new StringBuilder(16);
        for (int i = 1; i < 9; i++) {
            int value = message[i] & 0xFF;
            result.append((char) ((value >> 4) + '0')).append((char) ((value & 0x0F) + '0'));
        }
        String digits = trim(result.toString(), ":");
        if (digits.isEmpty()) {
            throw new IllegalArgumentException("empty IMEI");
        }
        return digits.substring(1);
    }

    static General decodeGeneral(byte[] b) {
        General c = new General();
        c.vehicleType = b[0] & 0xFF;
        c.immobilizationType = b[1] & 0xFF;
        c.ignitionType = b[2] & 0xFF;
        c.udpToTcp = b[3] & 0xFF;
        c.tcpToUdp = b[4] & 0xFF;
        c.lowPowerTimeout = getShortLe(b, 5);
        c.maximumSpeed = getShortLe(b, 7);
        c.immobilizationSpeed = b[9] & 0xFF;
        c.routeRecordingNationalTimer = getShortLe(b, 10);
        c.routeRecordingRoamingTimer = getShortLe(b, 12);
        c.routeRecordingOverspeedTimer = getShortLe(b, 14);
        c.gprsSendingNationalTimer = getShortLe(b, 16);
        c.gprsSendingRoamingTimer = getShortLe(b, 18);
        c.gpsResetTimeout = getShortLe(b, 20);
        c.routeCompression = bit(b[22], 0);
        c.recordPowerSourceChangeEvents = bit(b[22], 1);
        c.recordEnclosureOpeningEvents = bit(b[22], 2);
        c.recordHeadingChangeEvents = bit(b[22], 3);
        c.recordTemperatureChangeEvents = bit(b[22], 4);
        c.speedLimitBuzzerAlarm = bit(b[22], 5);
        for (int i = 0; i < 4; i++) {
            c.digitalPorts[i] = (b[23] >> (i * 2)) & 3;
        }
        c.digitalPorts[4] = b[24] & 3;
        c.gprsReconnectTimeout = b[25] & 0xFF;
        c.gprsReopenSocketTimeout = b[26] & 0xFF;
        c.gprsCloseSocketTimeout = b[27] & 0xFF;
        return c;
    }

    /**
     * Options, then address, port, APN, user and password; the strings end with a 0. The contents run to the end
     * of the message, CRC included. Null when a string is too long (more than 31 bytes, 24 for the password).
     */
    static Gprs decodeGprs(byte[] b) {
        Gprs c = new Gprs();
        c.allowNational = bit(b[0], 0);
        c.allowRoaming = bit(b[0], 1);
        c.allowUdp = bit(b[0], 3);
        // sizes include the terminating 0, as the C# scan counts them
        int[] sizes = new int[4];
        int[] limits = {31, 31, 31, 24};
        int field = 0;
        for (int i = 1; i < b.length && field < 4; i++) {
            sizes[field]++;
            if (b[i] == 0) {
                if (field == 0) {
                    i += 2; // the port follows the address
                }
                field++;
            } else if (sizes[field] > limits[field]) {
                return null;
            }
        }
        int cursor = 1;
        c.serverAddress = string(b, cursor, sizes[0]);
        cursor += sizes[0];
        c.serverPort = getShortLe(b, cursor);
        cursor += 2;
        c.accessPoint = string(b, cursor, sizes[1]);
        cursor += sizes[1];
        c.userName = string(b, cursor, sizes[2]);
        cursor += sizes[2];
        c.password = string(b, cursor, sizes[3]);
        return c;
    }

    static Vehicle decodeVehicle(byte[] b) {
        Vehicle c = new Vehicle();
        c.hasTachograph = bit(b[1], 7);
        c.hasThermoking = bit(b[1], 6);
        c.vehicleId = (b[0] & 0xFF) | (b[1] & 0x3F) << 8;
        c.canBusEnabled = c.vehicleId > 0;
        c.highRpm = getShortLe(b, 2);
        c.lowRpm = getShortLe(b, 4);
        c.highRpmEco = getShortLe(b, 6);
        c.lowRpmEco = getShortLe(b, 8);
        c.harshBrakingThreshold = getShortLe(b, 10);
        c.harshAccelerationThreshold = getShortLe(b, 12);
        c.highEngineTemperature = getShortLe(b, 14);
        c.tachoProtocolId = b[16] & 0xFF;
        return c;
    }

    /** The strings keep their 0 padding, as the C# decoder left them. */
    static Identification decodeIdentification(byte[] b, String imei) {
        Identification c = new Identification();
        c.tempId = getShortLe(b, 0);
        c.firmware = getShortLe(b, 2);
        c.bootloader = b[5] & 0xFF;
        c.protocolVersion = b[5] & 0xFF;
        c.motherBoardVersion = b[6] & 0xFF;
        c.gsmModel = b[7] & 0xFF;
        c.gpsModel = b[8] & 0xFF;
        c.gpsManufacturer = ascii(b, 9, 16);
        c.gsmModelDescription = ascii(b, 25, 16);
        c.gsmRevision = ascii(b, 41, 16);
        c.imei = imei;
        return c;
    }

    // ---------------------------------------------------------------- helpers

    /** Two bit recording trigger; values outside 0-3 are sent as 0, as the C# switch did. */
    private static int digitalPort(int value) {
        return value >= 0 && value <= 3 ? value : 0;
    }

    /** Little endian, division based like SerializerHelper.SetGetValueInByteArray. */
    private static void putLe(byte[] b, int position, long value, int length) {
        for (int i = 0; i < length; i++) {
            b[position + i] = (byte) (value % 256);
            value /= 256;
        }
    }

    /** Unsigned 16 bit, low byte first, as SerializerHelper.SetShortWithLowByteFirst. */
    private static void putShortLe(byte[] b, int position, int value) {
        b[position] = (byte) value;
        b[position + 1] = (byte) (value >> 8);
    }

    private static int getShortLe(byte[] b, int position) {
        return (b[position] & 0xFF) | (b[position + 1] & 0xFF) << 8;
    }

    /** The bytes followed by a 0; returns the position after it. */
    private static int putTerminated(byte[] b, int position, byte[] value) {
        System.arraycopy(value, 0, b, position, value.length);
        return position + value.length + 1;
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

    private static boolean bit(byte value, int position) {
        return (value & (1 << position)) != 0;
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    /** UTF-8 string with the 0 and ':' padding removed from both ends. */
    private static String string(byte[] b, int position, int length) {
        if (position + length > b.length) {
            throw new IllegalArgumentException("string past the end of the message");
        }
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

}
