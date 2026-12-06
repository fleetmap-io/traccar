package org.traccar.protocol;

import org.junit.Test;
import org.traccar.ProtocolTest;

public class InosatFrameDecoderTest extends ProtocolTest {

    @Test
    public void testDecode() throws Exception {

        InosatFrameDecoder decoder = new InosatFrameDecoder();

        verifyFrame(
                binary("0900010002017d"),
                decoder.decode(null, null, binary("fe0900010002017dff")));

        // escaped 0xfe and 0xff inside the frame, garbage before it
        verifyFrame(
                binary("0900fefffe01"),
                decoder.decode(null, null, binary("41540dfe0900fefefefffefe01ff")));

        // incomplete frame
        verifyNull(decoder.decode(null, null, binary("fe0900010002")));

        // escaped end byte at the end of the data so far is not the end of the frame
        verifyNull(decoder.decode(null, null, binary("fe0900fe")));

    }

}
