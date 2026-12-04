package org.traccar.forward;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Writes a JSON tree the way Node's JSON.stringify writes it after JSON.parse.
 *
 * eb-node-express received Traccar's JSON, parsed it and published JSON.stringify(body). That changes
 * how numbers look (Jackson "12.0" / "1.2345678E7" become "12" / "12345678"), and RabbitProcessor stores
 * the attributes text as is, so the same text must keep reaching RabbitMQ.
 */
public final class NodeJson {

    private NodeJson() {
    }

    public static String write(JsonNode node) {
        StringBuilder s = new StringBuilder();
        write(node, s);
        return s.toString();
    }

    private static void write(JsonNode node, StringBuilder s) {
        if (node.isObject()) {
            // JS objects list array-index keys ("0", "239") first, ascending, then the rest in insertion order
            List<Map.Entry<String, JsonNode>> indexes = new ArrayList<>();
            List<Map.Entry<String, JsonNode>> others = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                (arrayIndex(field.getKey()) >= 0 ? indexes : others).add(field);
            }
            indexes.sort(Comparator.comparingLong(field -> arrayIndex(field.getKey())));
            s.append('{');
            boolean first = true;
            for (List<Map.Entry<String, JsonNode>> group : Arrays.asList(indexes, others)) {
                for (Map.Entry<String, JsonNode> field : group) {
                    if (!first) {
                        s.append(',');
                    }
                    first = false;
                    string(field.getKey(), s);
                    s.append(':');
                    write(field.getValue(), s);
                }
            }
            s.append('}');
        } else if (node.isArray()) {
            s.append('[');
            boolean first = true;
            for (JsonNode item : node) {
                if (!first) {
                    s.append(',');
                }
                first = false;
                write(item, s);
            }
            s.append(']');
        } else if (node.isTextual()) {
            string(node.textValue(), s);
        } else if (node.isBoolean()) {
            s.append(node.booleanValue());
        } else if (node.isNumber()) {
            // JSON.parse turns every number into a double, integers included
            s.append(number(node.doubleValue()));
        } else {
            s.append("null");
        }
    }

    /** The key as an ECMAScript array index (canonical 0 .. 2^32 - 2), or -1. */
    static long arrayIndex(String key) {
        int length = key.length();
        if (length == 0 || length > 10 || (length > 1 && key.charAt(0) == '0')) {
            return -1;
        }
        long value = 0;
        for (int i = 0; i < length; i++) {
            char c = key.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            value = value * 10 + (c - '0');
        }
        return value < 4294967295L ? value : -1;
    }

    /** JSON.stringify string quoting (well-formed JSON.stringify, Node 12+). */
    static void string(String value, StringBuilder s) {
        s.append('"');
        int length = value.length();
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    s.append("\\\"");
                    break;
                case '\\':
                    s.append("\\\\");
                    break;
                case '\b':
                    s.append("\\b");
                    break;
                case '\f':
                    s.append("\\f");
                    break;
                case '\n':
                    s.append("\\n");
                    break;
                case '\r':
                    s.append("\\r");
                    break;
                case '\t':
                    s.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        unicode(c, s);
                    } else if (Character.isHighSurrogate(c)) {
                        if (i + 1 < length && Character.isLowSurrogate(value.charAt(i + 1))) {
                            s.append(c).append(value.charAt(++i));
                        } else {
                            unicode(c, s);
                        }
                    } else if (Character.isLowSurrogate(c)) {
                        unicode(c, s);
                    } else {
                        s.append(c);
                    }
            }
        }
        s.append('"');
    }

    private static void unicode(char c, StringBuilder s) {
        String hex = Integer.toHexString(c);
        s.append("\\u");
        for (int i = hex.length(); i < 4; i++) {
            s.append('0');
        }
        s.append(hex);
    }

    /**
     * Fewest significant digits that still read back as the same double, closest to it (what JS prints).
     * Double.toString before JDK 19 sometimes prints more digits (7.3498746644421658E17, 4.9E-324).
     */
    static BigDecimal shortest(double value) {
        BigDecimal exact = new BigDecimal(value);
        int precision = new BigDecimal(Double.toString(value)).stripTrailingZeros().precision();
        // if p digits read back, p + 1 digits do too, so walk down from Double.toString's count
        while (precision > 1 && roundTrips(exact, precision - 1, value)) {
            precision--;
        }
        return exact.round(new MathContext(precision, RoundingMode.HALF_EVEN)).stripTrailingZeros();
    }

    private static boolean roundTrips(BigDecimal exact, int precision, double value) {
        return exact.round(new MathContext(precision, RoundingMode.HALF_EVEN)).doubleValue() == value;
    }

    /** Number.prototype.toString for a finite double (ECMAScript Number::toString). */
    static String number(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return "null"; // what JSON.stringify writes; JSON.parse never produces these
        }
        if (value == 0) {
            return "0"; // also -0
        }
        if (value == Math.rint(value) && Math.abs(value) <= 9007199254740992.0) {
            return Long.toString((long) value); // safe integers, the common case
        }
        String sign = value < 0 ? "-" : "";
        BigDecimal decimal = shortest(Math.abs(value));
        String digits = decimal.unscaledValue().toString();
        int k = digits.length();
        int n = k - decimal.scale(); // value = 0.digits * 10^n

        StringBuilder s = new StringBuilder(sign);
        if (k <= n && n <= 21) {
            s.append(digits);
            for (int i = 0; i < n - k; i++) {
                s.append('0');
            }
        } else if (0 < n && n <= 21) {
            s.append(digits, 0, n).append('.').append(digits, n, k);
        } else if (-6 < n && n <= 0) {
            s.append("0.");
            for (int i = 0; i < -n; i++) {
                s.append('0');
            }
            s.append(digits);
        } else {
            s.append(digits.charAt(0));
            if (k > 1) {
                s.append('.').append(digits, 1, k);
            }
            int exponent = n - 1;
            s.append('e').append(exponent < 0 ? '-' : '+').append(Math.abs(exponent));
        }
        return s.toString();
    }

}
