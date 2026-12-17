package org.traccar.protocol;

import org.traccar.Protocol;

/**
 * Tasoni open protocol (ICP units), replacing the open protocol listener of the old .NET Receiver.
 * Same batches and positions as the Tasoni 4.x protocol, with other framing and message formats.
 */
public class TasoniOpenProtocolDecoder extends TasoniProtocolDecoder {

    /** Route extraction acknowledge, the type the unit expects after an end of route. */
    private static final int TYPE_ROUTE_EXTRACTION_ACK = 0x23;

    public TasoniOpenProtocolDecoder(Protocol protocol) {
        super(protocol);
    }

    @Override
    protected TasoniRecord decodeRecord(byte[] frame) {
        return TasoniOpenRecord.decode(frame);
    }

    @Override
    protected byte[] endOfRouteAck(byte[] frame) {
        if (frame.length < 10 || (frame[9] & 0xFF) != TasoniOpenRecord.TYPE_ROUTE_EXTRACTION_END) {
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
        return TasoniOpenConfig.frame(TasoniOpenConfig.message(TYPE_ROUTE_EXTRACTION_ACK, new byte[2]));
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
