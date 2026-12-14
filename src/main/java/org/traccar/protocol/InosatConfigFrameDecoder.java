package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import org.traccar.BaseFrameDecoder;

/**
 * 4.x and ICP units connect to the same port: a connection starting with two 0x0F is an ICP unit (open protocol
 * framing), any other a 4.x unit. Frames are then split by the decoder of that protocol.
 */
public class InosatConfigFrameDecoder extends BaseFrameDecoder {

    private InosatFrameDecoder decoder;
    private InosatOpenFrameDecoder openDecoder;

    /** Null until the first two bytes arrived. */
    Boolean isOpen() {
        return decoder == null && openDecoder == null ? null : openDecoder != null;
    }

    @Override
    protected Object decode(ChannelHandlerContext ctx, Channel channel, ByteBuf buf) throws Exception {
        if (decoder == null && openDecoder == null) {
            if (buf.readableBytes() < 2) {
                return null;
            }
            int index = buf.readerIndex();
            if (buf.getUnsignedByte(index) == InosatOpenFrameDecoder.STX
                    && buf.getUnsignedByte(index + 1) == InosatOpenFrameDecoder.STX) {
                openDecoder = new InosatOpenFrameDecoder();
            } else {
                decoder = new InosatFrameDecoder();
            }
        }
        return openDecoder != null ? openDecoder.decode(ctx, channel, buf) : decoder.decode(ctx, channel, buf);
    }

}
