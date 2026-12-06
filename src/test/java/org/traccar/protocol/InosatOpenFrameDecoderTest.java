package org.traccar.protocol;

import org.junit.Test;
import org.traccar.ProtocolTest;

import static org.junit.Assert.assertNull;

public class InosatOpenFrameDecoderTest extends ProtocolTest {

    @Test
    public void testDecode() throws Exception {

        InosatOpenFrameDecoder decoder = new InosatOpenFrameDecoder();

        // escaped 0x05, 0x04 and 0x0F
        verifyFrame(
                binary("0a05040f20"),
                decoder.decode(null, null, binary("0f0f0a05050504050f2004")));

        // bytes before the frame are skipped
        verifyFrame(
                binary("0a20"),
                decoder.decode(null, null, binary("41540f0f0a2004")));

        // incomplete frame
        assertNull(decoder.decode(null, null, binary("0f0f0a20")));

    }

}
