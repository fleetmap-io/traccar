package org.traccar.protocol;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * One decoded Inosat protocol 4.x message: a location, an Xpert (generic data) message, the end of a route
 * extraction, or anything else. Ported from the UnitProtocol C# library used by the old Receiver, keeping its
 * arithmetic (single precision for coordinates and speed) so the values come out identical.
 */
final class InosatRecord {

    static final int V40 = 6;
    static final int V41 = 7;
    static final int V42 = 8;
    static final int V43 = 9;

    static final int TYPE_UNIT_LOCATION = 1;
    static final int TYPE_ROUTE_EXTRACTION_END = 2;
    static final int TYPE_GENERIC_DATA = 13;
    static final int TYPE_UNIT_LOCATION_MESSAGE = 22;
    static final int TYPE_UNIT_LOCATION_WITH_FUEL_SENSOR = 23;
    static final int TYPE_UNIT_LOCATION_FUEL = 24;
    static final int TYPE_UNIT_LOCATION_TAXIMETER = 25;
    static final int TYPE_UNIT_LOCATION_ROTATION = 28;
    static final int TYPE_UNIT_LOCATION_DISTANCE = 30;
    static final int TYPE_CONSUMER_LOCATION = 31;
    static final int TYPE_UNIT_LOCATION_TOTAL_DISTANCE = 33;
    static final int TYPE_UNIT_LOCATION_INC_DISTANCE = 37;
    static final int TYPE_UNIT_LOCATION_TOT_DIST_HARSH = 45;
    static final int TYPE_UNIT_LOCATION_INC_DIST_HARSH = 46;
    static final int TYPE_UNIT_LOCATION_ECM = 47;
    static final int TYPE_UNIT_LOCATION_ECM_HARSH = 48;
    static final int TYPE_GENERIC_BINARY_DATA = 60;

    /** Date used when the unit sends an invalid one, as the C# decoder does. */
    static final long DEFAULT_TIMESTAMP = 946684800L; // 2000-01-01

    int version;
    int type;
    String imei;

    boolean location;
    String xpert;

    int reasonCode;
    long timestamp;
    float latitude;
    float longitude;
    int heading;
    float speed;
    boolean hasGps;
    float[] temperatures = new float[3];
    boolean ignition;
    boolean[] digitalPorts = new boolean[11];
    boolean immobilization;
    boolean actuator;
    long driverId;
    int voltage;
    int internalVoltage;
    int satellites;
    int gsmSignal;
    Short fuelTankLevel;
    Integer incDistance;

    InosatRecord() {
    }

    /**
     * Decodes one unescaped frame (version byte up to and including the checksum).
     * Returns null when the C# decoder could not decode it either (unknown version, short or invalid data).
     */
    static InosatRecord decode(byte[] message) {
        InosatRecord r = new InosatRecord();
        r.version = message[0] & 0xFF;
        if (r.version < V40 || r.version > V43) {
            return null;
        }
        try {
            r.type = message[4] & 0xFF;
            int imeiLength = r.version <= V41 ? 6 : 8;
            r.imei = bcd(message, 7, imeiLength);
            if (r.version == V43) {
                r.imei = r.imei.isEmpty() ? "" : r.imei.substring(1);
            }
            r.voltage = message[6] & 0xFF;

            int contentsOffset = 7 + imeiLength;
            switch (r.type) {
                case TYPE_CONSUMER_LOCATION:
                    if (r.version == V43) {
                        return r; // impact sensor configuration, not a location
                    }
                    r.decodeLocation(contents(message, contentsOffset, 85));
                    r.internalVoltage = 0; // the C# consumer location does not copy it
                    break;
                case TYPE_UNIT_LOCATION:
                case TYPE_UNIT_LOCATION_WITH_FUEL_SENSOR:
                case TYPE_UNIT_LOCATION_MESSAGE:
                case TYPE_UNIT_LOCATION_FUEL:
                case TYPE_UNIT_LOCATION_TAXIMETER:
                case TYPE_UNIT_LOCATION_ROTATION:
                case TYPE_UNIT_LOCATION_DISTANCE:
                case TYPE_UNIT_LOCATION_TOTAL_DISTANCE:
                case TYPE_UNIT_LOCATION_INC_DISTANCE:
                case TYPE_UNIT_LOCATION_TOT_DIST_HARSH:
                case TYPE_UNIT_LOCATION_INC_DIST_HARSH:
                case TYPE_UNIT_LOCATION_ECM:
                case TYPE_UNIT_LOCATION_ECM_HARSH:
                    r.decodeLocation(contents(message, contentsOffset, contentsLength(r.type)));
                    break;
                case TYPE_GENERIC_DATA:
                    r.xpert = InosatXpert.decodeText(xpertBytes(message, r.version));
                    break;
                case TYPE_GENERIC_BINARY_DATA:
                    r.xpert = InosatXpert.decodeBinary(xpertBytes(message, r.version));
                    break;
                default:
                    break;
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int contentsLength(int type) {
        switch (type) {
            case TYPE_UNIT_LOCATION:
                return 31;
            case TYPE_UNIT_LOCATION_WITH_FUEL_SENSOR:
                return 33;
            case TYPE_UNIT_LOCATION_MESSAGE:
                return 35;
            case TYPE_UNIT_LOCATION_FUEL:
                return 37;
            case TYPE_UNIT_LOCATION_TAXIMETER:
                return 38;
            case TYPE_UNIT_LOCATION_ROTATION:
                return 39;
            case TYPE_UNIT_LOCATION_DISTANCE:
                return 43;
            case TYPE_UNIT_LOCATION_TOTAL_DISTANCE:
                return 47;
            case TYPE_UNIT_LOCATION_INC_DISTANCE:
                return 45;
            case TYPE_UNIT_LOCATION_INC_DIST_HARSH:
                return 48;
            case TYPE_UNIT_LOCATION_TOT_DIST_HARSH:
                return 50;
            case TYPE_UNIT_LOCATION_ECM:
                return 57;
            case TYPE_UNIT_LOCATION_ECM_HARSH:
                return 60;
            default:
                return 0;
        }
    }

    static byte[] contents(byte[] message, int offset, int length) {
        if (offset + length > message.length) {
            throw new IndexOutOfBoundsException();
        }
        byte[] result = new byte[length];
        System.arraycopy(message, offset, result, 0, length);
        return result;
    }

    /** Xpert payload: from right after the IMEI to the byte before the checksum. */
    private static byte[] xpertBytes(byte[] message, int version) {
        int overhead = version > V41 ? 16 : 14;
        byte[] result = new byte[message.length - overhead];
        System.arraycopy(message, overhead - 1, result, 0, result.length);
        return result;
    }

    private static boolean hasFuel(int type) {
        switch (type) {
            case TYPE_UNIT_LOCATION_FUEL:
            case TYPE_UNIT_LOCATION_TAXIMETER:
            case TYPE_UNIT_LOCATION_ROTATION:
            case TYPE_UNIT_LOCATION_DISTANCE:
            case TYPE_UNIT_LOCATION_WITH_FUEL_SENSOR:
            case TYPE_UNIT_LOCATION_TOTAL_DISTANCE:
            case TYPE_UNIT_LOCATION_INC_DISTANCE:
            case TYPE_CONSUMER_LOCATION:
                return true;
            default:
                return false;
        }
    }

    private static boolean hasTaximeter(int type) {
        switch (type) {
            case TYPE_UNIT_LOCATION_TAXIMETER:
            case TYPE_UNIT_LOCATION_ROTATION:
            case TYPE_UNIT_LOCATION_DISTANCE:
            case TYPE_UNIT_LOCATION_TOTAL_DISTANCE:
            case TYPE_UNIT_LOCATION_INC_DISTANCE:
            case TYPE_CONSUMER_LOCATION:
                return true;
            default:
                return false;
        }
    }

    private static boolean hasRotation(int type) {
        switch (type) {
            case TYPE_UNIT_LOCATION_ROTATION:
            case TYPE_UNIT_LOCATION_DISTANCE:
            case TYPE_UNIT_LOCATION_TOTAL_DISTANCE:
            case TYPE_UNIT_LOCATION_INC_DISTANCE:
                return true;
            default:
                return false;
        }
    }

    private void decodeLocation(byte[] m) {
        int offset = 0;
        reasonCode = m[offset] & 0xFF;
        offset += 1;

        timestamp = parseTimestamp(bcd(m, offset, 6), false);
        offset += 6;

        latitude = gmdToGd(Integer.parseInt(bcd(m, 7, 2)), Integer.parseInt(bcd(m, 9, 2)));
        offset += 4;

        longitude = gmdToGd(Integer.parseInt(bcdNibbles(m, 22, 5)), Integer.parseInt(bcdNibbles(m, 27, 4)));
        heading = Integer.parseInt(bcdNibbles(m, 31, 3));
        offset += 6;

        speed = Integer.parseInt(bcd(m, offset, 2)) / 10f;
        offset += 2;

        int status = m[offset] & 0xFF;
        if (!bit(status, 0)) {
            latitude *= -1;
        }
        if (bit(status, 1)) {
            longitude *= -1;
        }
        hasGps = !bit(status, 3);
        offset += 1;

        for (int i = 0; i < 3; i++) {
            temperatures[i] = temperature(m[offset++] & 0xFF);
        }

        int peripherals = (m[offset + 1] & 0xFF) * 256 + (m[offset] & 0xFF);
        ignition = bit(peripherals, 0);
        for (int i = 1; i <= 11; i++) {
            digitalPorts[i - 1] = bit(peripherals, i);
        }
        immobilization = bit(peripherals, 12);
        actuator = bit(peripherals, 13);
        offset += 2;

        if (type == TYPE_UNIT_LOCATION || type == TYPE_UNIT_LOCATION_WITH_FUEL_SENSOR) {
            driverId = (m[offset] & 0xFF) * 256 + (m[offset + 1] & 0xFF);
            offset += 2;
        } else {
            driverId = driverKey(m, offset);
            offset += 6;
        }

        offset += 1; // sim slot
        internalVoltage = m[offset++] & 0xFF;
        satellites = m[offset++] & 0xFF;
        gsmSignal = m[offset++] & 0xFF;

        if (hasFuel(type)) {
            if (!((m[offset + 1] & 0xFF) == 0xFD && (m[offset] & 0xFF) == 0xFD)) {
                fuelTankLevel = (short) ((m[offset + 1] & 0x7F) * 128 + (m[offset] & 0x7F));
            }
            offset += 2;
        }
        if (hasTaximeter(type)) {
            offset += 1;
        }
        if (hasRotation(type)) {
            offset += 1;
        }
        if (type == TYPE_UNIT_LOCATION_DISTANCE || type == TYPE_UNIT_LOCATION_INC_DISTANCE) {
            incDistance = Integer.parseInt(bcd(m, offset, 4));
            offset += 4;
        } else if (type == TYPE_UNIT_LOCATION_TOTAL_DISTANCE) {
            Integer.parseInt(bcd(m, offset, 6)); // not used, but an invalid value makes the record invalid
            offset += 6;
        }
        if (type == TYPE_UNIT_LOCATION_TOTAL_DISTANCE || type == TYPE_UNIT_LOCATION_INC_DISTANCE) {
            offset += 2; // altitude
        }

        if (type == TYPE_CONSUMER_LOCATION) {
            // firmware (2), three bytes of states, 6 cells of 6 bytes, then the event date
            offset += 2 + 3 + 6 * 6;
            parseTimestamp(bcd(m, offset, 6), true); // an invalid event date makes the record invalid
        }

        location = true;
    }

    /** Driver key: type char and up to 5 bytes, 0 when there is no key. 'U' keys have the bits reversed. */
    static long driverKey(byte[] m, int offset) {
        int keyType = m[offset] & 0xFF;
        int keyLength = driverKeyLength(keyType);
        long key = 0;
        for (int i = 0; i < keyLength; i++) {
            int b = m[offset + 1 + i] & 0xFF;
            if (keyType == 'U') {
                b = Integer.reverse(b) >>> 24;
            }
            key = key * 256 + b;
        }
        return key;
    }

    private static int driverKeyLength(int keyType) {
        switch (keyType) {
            case 'U':
            case 'R':
                return 5;
            case 'T':
            case 'H':
            case 'h':
                return 4;
            case 'I':
                return 2;
            default:
                return 0;
        }
    }

    static boolean bit(int value, int position) {
        return (value & (1 << position)) != 0;
    }

    static float temperature(int value) {
        if (value == 175) {
            return 175; // invalid value marker, kept as is
        }
        return (float) (value > 174 ? (value - 256) / 2.0 : value / 2.0);
    }

    /** Degrees and decimal minutes (DDMM and MMMM) to decimal degrees, in single precision like the C# code. */
    static float gmdToGd(int integerPart, int decimalPart) {
        float result = integerPart / 100;
        float minutes = (integerPart % 100) + ((float) decimalPart / 10000);
        result += minutes / 60;
        return result;
    }

    /**
     * Parses a HHmmssddMMyy string as UTC epoch seconds. On failure returns 2000-01-01, or throws when strict.
     */
    static long parseTimestamp(String value, boolean strict) {
        try {
            if (value.length() != 12 || !isDigits(value)) {
                throw new DateTimeException(value);
            }
            int year = Integer.parseInt(value.substring(10, 12));
            year += year <= 49 ? 2000 : 1900;
            return LocalDateTime.of(year,
                    Integer.parseInt(value.substring(8, 10)), Integer.parseInt(value.substring(6, 8)),
                    Integer.parseInt(value.substring(0, 2)), Integer.parseInt(value.substring(2, 4)),
                    Integer.parseInt(value.substring(4, 6))).toEpochSecond(ZoneOffset.UTC);
        } catch (DateTimeException e) {
            if (strict) {
                throw e;
            }
            return DEFAULT_TIMESTAMP;
        }
    }

    static boolean isDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < '0' || value.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    /** BCD bytes to string; nibbles above 9 become the chars after '9', and the 0xA filler is trimmed. */
    static String bcd(byte[] data, int offset, int length) {
        StringBuilder s = new StringBuilder(length * 2);
        for (int i = offset; i < offset + length; i++) {
            s.append((char) (((data[i] & 0xFF) >> 4) + '0'));
            s.append((char) ((data[i] & 0x0F) + '0'));
        }
        return trimFiller(s);
    }

    /** Like bcd, but starting at a nibble position and reading a number of nibbles. */
    static String bcdNibbles(byte[] data, int nibble, int count) {
        StringBuilder s = new StringBuilder(count);
        for (int i = nibble; i < nibble + count; i++) {
            int b = data[i / 2] & 0xFF;
            s.append((char) ((i % 2 == 0 ? b >> 4 : b & 0x0F) + '0'));
        }
        return trimFiller(s);
    }

    private static String trimFiller(StringBuilder s) {
        char filler = (char) ('0' + 0xA);
        int start = 0;
        int end = s.length();
        while (start < end && s.charAt(start) == filler) {
            start++;
        }
        while (end > start && s.charAt(end - 1) == filler) {
            end--;
        }
        return s.substring(start, end);
    }

}
