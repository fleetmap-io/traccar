package org.traccar.notification;

import org.junit.Test;
import org.traccar.model.Event;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SqsEventForwarderTest {

    @Test
    public void testIgnored() {
        assertTrue(SqsEventForwarder.ignored(Event.TYPE_DEVICE_ONLINE));
        assertTrue(SqsEventForwarder.ignored(Event.TYPE_DEVICE_OFFLINE));
        assertTrue(SqsEventForwarder.ignored(Event.TYPE_DEVICE_MOVING));
        assertTrue(SqsEventForwarder.ignored(Event.TYPE_DEVICE_STOPPED));
        assertTrue(SqsEventForwarder.ignored(Event.TYPE_DEVICE_UNKNOWN));
        // eb-node-express /push only dropped the five above
        assertFalse(SqsEventForwarder.ignored(Event.TYPE_DEVICE_INACTIVE));
        assertFalse(SqsEventForwarder.ignored(Event.TYPE_DEVICE_OVERSPEED));
        assertFalse(SqsEventForwarder.ignored(Event.TYPE_IGNITION_OFF));
        assertFalse(SqsEventForwarder.ignored(Event.TYPE_ALARM));
        assertFalse(SqsEventForwarder.ignored(null));
    }

}
