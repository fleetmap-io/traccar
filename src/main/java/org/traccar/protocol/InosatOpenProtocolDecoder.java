package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import org.traccar.Protocol;

/**
 * Inosat open protocol (ICP units), replacing the open protocol listener of the old .NET Receiver.
 * Same batches and positions as the Inosat 4.x protocol, with other framing and message formats.
 */
public class InosatOpenProtocolDecoder extends InosatProtocolDecoder {

    /** The Receiver always answered with this version. */
    private static final int ACK_VERSION = InosatOpenRecord.VERSION;

    /** Route extraction acknowledge, the type the unit expects after an end of route. */
    private static final int TYPE_ROUTE_EXTRACTION_ACK = 0x23;

    public InosatOpenProtocolDecoder(Protocol protocol) {
        super(protocol);
    }

    @Override
    protected InosatRecord decodeRecord(byte[] frame) {
        return InosatOpenRecord.decode(frame);
    }

    @Override
    protected byte[] endOfRouteAck(byte[] frame) {
        if (frame.length < 10 || (frame[9] & 0xFF) != InosatOpenRecord.TYPE_ROUTE_EXTRACTION_END) {
            return null;
        }
        return openEndOfRouteAck();
    }

    @Override
    protected boolean isOpenProtocol() {
        return true;
    }

    /** Version, type, two zero bytes and the CRC16 (low byte first); escaped and framed. */
    static byte[] openEndOfRouteAck() {
        byte[] message = {(byte) ACK_VERSION, (byte) TYPE_ROUTE_EXTRACTION_ACK, 0, 0};
        int crc = crc16(message);
        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(InosatOpenFrameDecoder.STX);
        buf.writeByte(InosatOpenFrameDecoder.STX);
        for (byte b : new byte[] {message[0], message[1], message[2], message[3], (byte) crc, (byte) (crc >> 8)}) {
            int value = b & 0xFF;
            if (value == InosatOpenFrameDecoder.STX || value == InosatOpenFrameDecoder.ETX
                    || value == InosatOpenFrameDecoder.DLE) {
                buf.writeByte(InosatOpenFrameDecoder.DLE);
            }
            buf.writeByte(value);
        }
        buf.writeByte(InosatOpenFrameDecoder.ETX);
        byte[] result = ByteBufUtil.getBytes(buf);
        buf.release();
        return result;
    }

    /** CRC-16/XMODEM (CCITT polynomial, initial value 0), as the Receiver computed it. */
    static int crc16(byte[] data) {
        int crc = 0;
        for (byte b : data) {
            crc ^= (b & 0xFF) << 8;
            for (int i = 0; i < 8; i++) {
                crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1;
            }
            crc &= 0xFFFF;
        }
        return crc;
    }

}
