package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import org.traccar.BaseFrameDecoder;

/**
 * Inosat open protocol frames are 0x0F 0x0F [content] 0x04. Inside the content 0x0F, 0x04 and 0x05 are escaped
 * with a 0x05 prefix. Emits the unescaped content; like the old Receiver, an unescaped 0x0F inside it is dropped.
 */
public class InosatOpenFrameDecoder extends BaseFrameDecoder {

    static final int STX = 0x0F;
    static final int ETX = 0x04;
    static final int DLE = 0x05;

    private static final int MAX_FRAME = 64 * 1024;

    @Override
    protected Object decode(ChannelHandlerContext ctx, Channel channel, ByteBuf buf) {

        int start = -1;
        for (int i = buf.readerIndex(); i < buf.writerIndex() - 1; i++) {
            if (buf.getUnsignedByte(i) == STX && buf.getUnsignedByte(i + 1) == STX) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            // keep a trailing 0x0F, it may start the next frame
            int keep = buf.isReadable() && buf.getUnsignedByte(buf.writerIndex() - 1) == STX ? 1 : 0;
            buf.readerIndex(buf.writerIndex() - keep);
            return null;
        }
        buf.readerIndex(start);

        int end = -1;
        for (int i = start + 2; i < buf.writerIndex(); i++) {
            int b = buf.getUnsignedByte(i);
            if (b == ETX) {
                end = i;
                break;
            }
            if (b == DLE) {
                i++; // escaped byte
            }
        }
        if (end < 0) {
            if (buf.readableBytes() > MAX_FRAME) {
                buf.skipBytes(1); // not a frame, look for the next start
            }
            return null;
        }

        ByteBuf frame = buf.alloc().buffer(end - start);
        for (int i = start + 2; i < end; i++) {
            int b = buf.getUnsignedByte(i);
            if (b == DLE) {
                frame.writeByte(buf.getUnsignedByte(++i));
            } else if (b != STX) {
                frame.writeByte(b);
            }
        }
        buf.readerIndex(end + 1);
        return frame;
    }

}
