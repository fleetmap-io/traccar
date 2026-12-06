package org.traccar.protocol;

import io.netty.buffer.ByteBufUtil;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class InosatTachoTunnelTest {

    @Test
    public void testMessages() {

        // tempid 0x1234, protocol 3
        assertEquals("fe000000000000000000000000000000123400000003ff",
                ByteBufUtil.hexDump(InosatTachoTunnel.message(3, 0x1234)));
        assertEquals("0f0f030000000000000000003412000004",
                ByteBufUtil.hexDump(InosatTachoTunnel.openMessage(3, 0x1234)));
    }

    @Test
    public void testCommandBytes() {

        assertArrayEquals(new byte[] {(byte) 0x99, 0x0A, 0, 0, 1, 0x23, (byte) 0x89, 3, 0x12, 0x34},
                InosatCommands.hexToBytes("99-0A-00-00-01-23-89-03-12-34"));
    }

}
