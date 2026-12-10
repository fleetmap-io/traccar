package org.traccar.handler;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;

import org.junit.Test;
import org.traccar.config.Config;
import org.traccar.model.Attribute;
import org.traccar.model.Position;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

public class ComputedAttributesTest {

    @Test
    public void testComputedAttributes() {

        ComputedAttributesHandler handler = new ComputedAttributesHandler(new Config(), null, null);

        Date date = new Date();
        Position position = new Position();
        position.setTime(date);
        position.setSpeed(42);
        position.setValid(false);
        position.set("adc1", 128);
        position.set("booleanFlag", true);
        position.set("adc2", 100);
        position.set("bitFlag", 7);
        position.set("event", 42);
        position.set("result", "success");
        Attribute attribute = new Attribute();

        attribute.setExpression("adc1");
        assertEquals(128, handler.computeAttribute(attribute, position));

        attribute.setExpression("!booleanFlag");
        assertEquals(false, handler.computeAttribute(attribute, position));

        attribute.setExpression("adc2 * 2 + 50");
        assertEquals(250, handler.computeAttribute(attribute, position));

        attribute.setExpression("(bitFlag & 4) != 0");
        assertEquals(true, handler.computeAttribute(attribute, position));

        attribute.setExpression("if (event == 42) \"lowBattery\"");
        assertEquals("lowBattery", handler.computeAttribute(attribute, position));

        attribute.setExpression("speed > 5 && valid");
        assertEquals(false, handler.computeAttribute(attribute, position));

        attribute.setExpression("fixTime");
        assertEquals(date, handler.computeAttribute(attribute, position));

        attribute.setExpression("math:pow(adc1, 2)");
        assertEquals(16384.0, handler.computeAttribute(attribute, position));

        // modification tests
        attribute.setExpression("adc1 = 256");
        handler.computeAttribute(attribute, position);
        assertEquals(128, position.getInteger("adc1"));

        attribute.setExpression("result = \"fail\"");
        handler.computeAttribute(attribute, position);
        assertEquals("success", position.getString("result"));

        attribute.setExpression("fixTime = \"2017-10-18 10:00:01\"");
        handler.computeAttribute(attribute, position);
        assertEquals(date, position.getFixTime());

    }

    private static Attribute attribute(long id, String name, String type, String expression) {
        Attribute attribute = new Attribute();
        attribute.setId(id);
        attribute.setAttribute(name);
        attribute.setType(type);
        attribute.setExpression(expression);
        return attribute;
    }

    @Test
    public void testNonNumericDeviceAttributeDoesNotDropPosition() {

        ComputedAttributesHandler handler = new ComputedAttributesHandler(new Config(), null, null);
        Attribute ignition = attribute(84, "ignition", "boolean", "power > ignitionVoltage");

        // values found in device attributes; neither is a number, so the comparison throws
        for (String ignitionVoltage : Arrays.asList("true", "26,20")) {
            Position position = new Position();
            position.set("power", 27.5);
            position.set("ignitionVoltage", ignitionVoltage);

            try {
                handler.computeAttribute(ignition, position);
                fail("expected the comparison to fail for " + ignitionVoltage);
            } catch (NumberFormatException expected) {
                // not a JexlException: this is what used to escape the handler and drop the position
            }

            handler.applyAttributes(Collections.singletonList(ignition), position);
            assertFalse(position.getAttributes().containsKey("ignition"));
            assertEquals(27.5, position.getDouble("power"), 0.001);
        }

    }

    @Test
    public void testAttributesAfterAnErrorAreStillComputed() {

        ComputedAttributesHandler handler = new ComputedAttributesHandler(new Config(), null, null);

        Position position = new Position();
        position.set("power", 27.5);
        position.set("ignitionVoltage", "26,20");
        position.set("adc1", 128);

        handler.applyAttributes(Arrays.asList(
                attribute(1, "ignition", "boolean", "power > ignitionVoltage"), // NumberFormatException
                attribute(2, "missing", "number", "notSent * 2"), // JexlException: strict, undefined variable
                attribute(3, "badCast", "number", "\"text\""), // ClassCastException converting the result
                attribute(4, "adc2", "number", "adc1 * 2")), position);

        assertFalse(position.getAttributes().containsKey("ignition"));
        assertFalse(position.getAttributes().containsKey("missing"));
        assertFalse(position.getAttributes().containsKey("badCast"));
        assertEquals(256, position.getInteger("adc2"));

    }

    @Test
    public void testErrorsAreLoggedOncePerHourPerDeviceAndAttribute() {

        ComputedAttributesHandler handler = new ComputedAttributesHandler(new Config(), null, null);
        long now = 1_000_000_000L;

        assertEquals(Long.valueOf(0), handler.countOrLog("1:84", now));
        assertNull(handler.countOrLog("1:84", now + 1000));
        assertNull(handler.countOrLog("1:84", now + 2000));
        assertEquals(Long.valueOf(0), handler.countOrLog("2:84", now + 2000)); // another device
        assertEquals(Long.valueOf(2), handler.countOrLog("1:84", now + 3_600_000));

    }

}
