package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import org.traccar.BaseFrameDecoder;

/**
 * Inosat frames are 0xFE [content] 0xFF. Inside the content 0xFE and 0xFF are escaped with a 0xFE prefix.
 * Emits the unescaped content, without the start and end bytes. Bytes between frames are skipped.
 */
public class InosatFrameDecoder extends BaseFrameDecoder {

    static final int START = 0xFE;
    static final int END = 0xFF;

    private static final int MAX_FRAME = 64 * 1024;

    @Override
    protected Object decode(ChannelHandlerContext ctx, Channel channel, ByteBuf buf) {

        // a frame starts at 0xFE followed by a byte that is not 0xFE or 0xFF (the protocol version)
        int start = -1;
        for (int i = buf.readerIndex(); i < buf.writerIndex() - 1; i++) {
            if (buf.getUnsignedByte(i) == START && buf.getUnsignedByte(i + 1) < START) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            // keep a trailing 0xFE, it may start the next frame
            int keep = buf.isReadable() && buf.getUnsignedByte(buf.writerIndex() - 1) == START ? 1 : 0;
            buf.readerIndex(buf.writerIndex() - keep);
            return null;
        }
        buf.readerIndex(start);

        int end = -1;
        int length = 0;
        for (int i = start + 1; i < buf.writerIndex(); i++) {
            int b = buf.getUnsignedByte(i);
            if (b == END) {
                end = i;
                break;
            }
            if (b == START) {
                i++; // escaped byte
            }
            length++;
        }
        if (end < 0) {
            if (buf.readableBytes() > MAX_FRAME) {
                buf.skipBytes(1); // not a frame, look for the next start
            }
            return null;
        }

        ByteBuf frame = buf.alloc().buffer(length);
        for (int i = start + 1; i < end; i++) {
            int b = buf.getUnsignedByte(i);
            if (b == START) {
                b = buf.getUnsignedByte(++i);
            }
            frame.writeByte(b);
        }
        buf.readerIndex(end + 1);
        return frame;
    }

}
