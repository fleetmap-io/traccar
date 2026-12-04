package org.traccar.forward;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NodeJsonTest {

    // expected values produced by Node 20: JSON.stringify(JSON.parse(input))
    @Test
    public void testNumbers() {
        assertEquals("12", NodeJson.number(12.0));
        assertEquals("0", NodeJson.number(-0.0));
        assertEquals("12345678", NodeJson.number(1.2345678E7));
        assertEquals("0.1", NodeJson.number(0.1));
        assertEquals("0.30000000000000004", NodeJson.number(0.1 + 0.2));
        assertEquals("0.000001", NodeJson.number(0.000001));
        assertEquals("1e-7", NodeJson.number(1e-7));
        assertEquals("1.5e-7", NodeJson.number(1.5e-7));
        assertEquals("123456789012345680000", NodeJson.number(123456789012345680000.0));
        assertEquals("1e+21", NodeJson.number(1e21));
        assertEquals("-1.298472961613769e+188", NodeJson.number(-1.298472961613769e188));
        assertEquals("1.7976931348623157e+308", NodeJson.number(Double.MAX_VALUE));
        // Double.toString on JDK 11 gives 4.9E-324 and 7.3498746644421658E17
        assertEquals("5e-324", NodeJson.number(Double.MIN_VALUE));
        assertEquals("734987466444216600", NodeJson.number(734987466444216580.0));
        assertEquals("9007199254740992", NodeJson.number(9007199254740992.0));
        assertEquals("9007199254740994", NodeJson.number(9007199254740994.0));
    }

    @Test
    public void testWrite() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        assertEquals(
                "{\"1\":1,\"239\":2,\"io239\":3.5,\"01\":4,\"a\":[1,true,null,\"x\"],\"b\":{}}",
                NodeJson.write(mapper.readTree(
                        "{\"io239\":3.5,\"239\":2.0,\"01\":4,\"1\":1,\"a\":[1.0,true,null,\"x\"],\"b\":{}}")));
        assertEquals(
                "\"\\\"\\\\/\\b\\f\\n\\r\\t\\u0000\\u001f\u007fé 😀\\ud800\"",
                NodeJson.write(mapper.readTree(
                        "\"\\\"\\\\\\/\\b\\f\\n\\r\\t\\u0000\\u001f\\u007f\\u00e9\\u2028\\ud83d\\ude00\\ud800\"")));
        assertEquals(4294967294L, NodeJson.arrayIndex("4294967294"));
        assertEquals(-1, NodeJson.arrayIndex("4294967295"));
        assertEquals(-1, NodeJson.arrayIndex("01"));
        assertEquals(-1, NodeJson.arrayIndex("-1"));
    }

}
