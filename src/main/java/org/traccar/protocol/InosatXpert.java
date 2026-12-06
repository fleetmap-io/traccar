package org.traccar.protocol;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Turns Inosat Xpert (generic data) payloads into the comma separated strings the old Receiver produced
 * (type, date, then the type specific fields). Ported from UnitProtocol, including its quirks, because the
 * strings are stored as is in the rawXpert attribute.
 */
final class InosatXpert {

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private InosatXpert() {
    }

    /** Generic data message (13): ASCII payload. */
    static String decodeText(byte[] p) {
        try {
            int index = 1;
            StringBuilder s = new StringBuilder();
            char type = (char) (p[index] & 0xFF);
            if (type == 'E') {
                s.append("69");
            } else {
                s.append(type);
            }
            index += 2;
            s.append(",20").append(InosatRecord.bcd(p, index, 6));
            index += 7;
            if (type == '1') {
                s.append(",").append(InosatRecord.bcd(p, index, 2));
                index += 3;
            }
            s.append(",").append(ascii(p, index, p.length - index - 1));
            return s.toString();
        } catch (RuntimeException e) {
            return fallback(p);
        }
    }

    /**
     * Open protocol xpert message: BCD date, altitude, '$', type char, ',' and the ASCII fields.
     * The altitude is the two bytes written as decimal numbers one after the other, like the C# code did.
     */
    static String decodeOpen(byte[] p) {
        try {
            long time = InosatRecord.parseTimestamp(InosatRecord.bcd(p, 0, 6), true);
            short altitude = Short.parseShort(Integer.toString(p[7] & 0xFF) + (p[6] & 0xFF));
            char type = (char) (p[9] & 0xFF);
            StringBuilder s = new StringBuilder();
            s.append(type).append(',').append(DATE_FORMAT.format(Instant.ofEpochSecond(time)));
            if (type == '1') {
                s.append(',').append(altitude);
            }
            s.append(',').append(ascii(p, 11, p.length - 11 - 1));
            return s.toString();
        } catch (RuntimeException e) {
            return fallback(p);
        }
    }

    /** Generic binary data message (60). */
    static String decodeBinary(byte[] p) {
        try {
            int index = 0;
            StringBuilder s = new StringBuilder();
            int type = p[index] & 0xFF;
            s.append(type == 3 ? 5 : type);
            index += 1;
            s.append(",20").append(InosatRecord.bcd(p, index, 6));
            index += 6;
            if (type == 1) {
                s.append(",").append((short) (((p[index] & 0xFF) << 8) | (p[index + 1] & 0xFF)));
                index += 2;
            }
            byte[] contents = new byte[p.length - index];
            System.arraycopy(p, index, contents, 0, contents.length);
            s.append(",").append(decodeContents(type, contents));
            return s.toString();
        } catch (RuntimeException e) {
            return fallback(p);
        }
    }

    static String fallback(byte[] p) {
        StringBuilder s = new StringBuilder("-1,20000101000000,");
        for (int i = 0; i < p.length; i++) {
            if (i > 0) {
                s.append('-');
            }
            s.append(String.format("%02X", p[i] & 0xFF));
        }
        return s.toString();
    }

    private static String decodeContents(int type, byte[] c) {
        switch (type) {
            case 0x01:
                return drivingData(c);
            case 0x02:
                return tachoData(c);
            case 0x05:
                return endTripData(c);
            case 0x45:
                return (c[0] & 0xFF) + "," + ascii(c, 1, c.length - 1);
            default:
                throw new IllegalArgumentException("Cannot decode xpert generic data");
        }
    }

    private static String drivingData(byte[] c) {
        return (c[0] & 0xFF) + ","
                + oneDecimal(u16(c, 1) / 10.0) + ","
                + oneDecimal(u16(c, 3) / 10.0) + ",0,0,"
                + oneDecimal(u16(c, 5) / 10.0) + ",0,0,0";
    }

    private static String tachoData(byte[] c) {
        int c0 = c[0] & 0xFF;
        int c1 = c[1] & 0xFF;
        int c2 = c[2] & 0xFF;
        int c3 = c[3] & 0xFF;
        // the masks below mirror the C# operator precedence (shift before and), so most of them keep two bits
        StringBuilder s = new StringBuilder();
        s.append(c0 >> 4).append(',')
                .append(c0 & 0x0f).append(',')
                .append(c2 & 0xC0 >> 6).append(',')
                .append(c2 & 0x30 >> 4).append(',')
                .append(c2 & 0x0C >> 2).append(',')
                .append(c1 >> 4).append(',')
                .append(c1 & 0x0f).append(',')
                .append(c2 & 0x03).append(',')
                .append(c3 & 0xC0 >> 6).append(',')
                .append(c3 & 0x30 >> 4).append(',')
                .append(c3 & 0x0C >> 2).append(',')
                .append(c3 & 0x03).append(',');
        if (c.length > 4) {
            s.append(trim(ascii(c, 4, 16).replace("\0", "")));
            if (c.length > 20) {
                s.append(',').append(trim(ascii(c, 20, 16).replace("\0", "")));
                if (c.length > 36) {
                    s.append(',');
                    for (int i = 36; i <= 41; i++) {
                        s.append(String.format("%02X", c[i] & 0xFF));
                    }
                    if (c.length > 42) {
                        s.append(',').append(oneDecimal(u32(c, 42) / 10.0));
                    }
                }
            }
        }
        return s.toString();
    }

    private static String endTripData(byte[] c) {
        if (c.length < 96) {
            throw new IndexOutOfBoundsException();
        }
        long totalDistance = 0;
        for (int i = 0; i < 5; i++) {
            totalDistance = totalDistance * 256 + (c[i] & 0xFF);
        }
        return totalDistance + ","
                + oneDecimal(u32(c, 5) / 10.0) + ","
                + oneDecimal(u32(c, 9) / 10.0) + ","
                + oneDecimal(u32(c, 13) / 10.0) + ","
                + oneDecimal(u32(c, 17) / 10.0) + ","
                + oneDecimal(u32(c, 21) / 10.0) + ","
                + oneDecimal(u32(c, 25) / 10.0) + ","
                + u32(c, 29) + ","
                + u32(c, 33) + ","
                + u32(c, 37) + ","
                + u32(c, 41) + ","
                + decimals(u32(c, 45) / 1000.0, 2) + ","
                + oneDecimal(u32(c, 49) / 10.0) + ","
                + u32(c, 53) + ","
                + oneDecimal(u32(c, 57) / 10.0) + ","
                + u16(c, 61) + ","
                + u16(c, 63) + ","
                + u32(c, 65) + ","
                + u32(c, 69) + ","
                + oneDecimal(u32(c, 73) / 10.0) + ","
                + oneDecimal(u32(c, 77) / 10.0) + ","
                + (c[81] & 0xFF) + ","
                + u32(c, 82) + ","
                + oneDecimal(u32(c, 86) / 10.0) + ","
                + u16(c, 90) + ","
                + u32(c, 92);
    }

    private static int u16(byte[] c, int i) {
        return (c[i] & 0xFF) << 8 | (c[i + 1] & 0xFF);
    }

    private static long u32(byte[] c, int i) {
        return ((long) u16(c, i) << 16) | u16(c, i + 2);
    }

    private static String oneDecimal(double value) {
        return decimals(value, 1);
    }

    /**
     * .NET "0.0" / "0.00" formatting: the double is first taken with 15 significant digits, then rounded
     * to the decimals with the midpoint away from zero (so 12.345 becomes 12.35, not 12.34).
     */
    private static String decimals(double value, int scale) {
        return new BigDecimal(value).round(new MathContext(15, RoundingMode.HALF_EVEN))
                .setScale(scale, RoundingMode.HALF_UP).toPlainString();
    }

    /** Like .NET Encoding.ASCII.GetString: bytes above 0x7F become '?'. */
    static String ascii(byte[] data, int offset, int length) {
        if (length < 0 || offset + length > data.length) {
            throw new IndexOutOfBoundsException();
        }
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            int b = data[offset + i] & 0xFF;
            chars[i] = b > 0x7F ? '?' : (char) b;
        }
        return new String(chars);
    }

    /** Like .NET String.Trim for ASCII: only tab, line feeds, form feed, carriage return and space. */
    static String trim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isWhiteSpace(value.charAt(start))) {
            start++;
        }
        while (end > start && isWhiteSpace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isWhiteSpace(char c) {
        return c == ' ' || c >= '\t' && c <= '\r';
    }

}
