package org.traccar.protocol;

import org.traccar.helper.Checksum;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Remote tachograph download messages, port of the TachoServer TachoDownloadUnitMessage and of the framing helpers of
 * TachoDownloadHelper. Kept as in the C#, including the quirks: 4.1/4.2 messages to the unit have no FE/FF and a
 * CRC instead of the XOR, the escape search goes back in pairs, the APDU response codes are sent switched.
 */
public final class InosatTachoMessage {

    // received from the unit
    public static final int VUCC_POSITIVE_RESPONSE = 0x50;
    public static final int VUCC_NEGATIVE_RESPONSE = 0x51;
    public static final int VUCC_REM_DATA_FILE_TRANSFER = 0x52;
    public static final int VUCC_REMOTE_TRANSFER_STATUS = 0x53;
    public static final int VUCC_REMOTE_SESSION_STATUS = 0x54;

    // sent to the unit
    public static final int CCVU_ATR_TO_VU = 0x50;
    public static final int CCVU_APDU_TO_VU = 0x51;
    public static final int CCVU_REQ_REM_DOWNLOAD = 0x52;
    public static final int CCVU_CLOSE_REM_AUTH = 0x53;
    public static final int CCVU_REM_FILE_TRANSFER_STOP = 0x54;
    public static final int CCVU_OPEN_REMOTE_SESSION = 0x55;

    private static final int START = 0xFE;
    private static final int END = 0xFF;
    private static final int ESCAPE = 0xFE;

    private static final int STX = 0x0F;
    private static final int ETX = 0x04;
    private static final int DLE = 0x05;

    private static final int VERSION_43 = 9;
    private static final int VERSION_ICP = 10;

    private int protocolVersion;
    private int messageType;
    private byte[] apdu = new byte[0];
    private int trep;
    private int responseCode1;
    private int responseCode2;
    private byte[] atr;
    private LocalDateTime start;
    private LocalDateTime end;
    private int driverSlot;
    private int msgC1;
    private int msgC2;
    private byte[] data = new byte[0];

    /** A message to the unit. */
    public InosatTachoMessage(int protocolVersion, int messageType) {
        this.protocolVersion = protocolVersion;
        this.messageType = messageType;
    }

    private InosatTachoMessage() {
    }

    /** A message from the unit (without the start byte), as TachoDownloadUnitMessage(bytes, true). */
    public static InosatTachoMessage decode(byte[] b) {
        InosatTachoMessage m = new InosatTachoMessage();
        m.protocolVersion = b[0] & 0xFF;
        int offset = 0;
        if (m.protocolVersion == VERSION_ICP) {
            offset = -3;
        } else if (m.protocolVersion >= 8) {
            offset = 2;
        }
        m.messageType = (m.protocolVersion == VERSION_ICP ? b[9] : b[4]) & 0xFF;
        switch (m.messageType) {
            case VUCC_POSITIVE_RESPONSE:
                m.responseCode1 = b[13 + offset] & 0xFF;
                int apduSize = b[14 + offset] & 0xFF;
                if (apduSize > 0) {
                    m.apdu = copy(b, 15 + offset, apduSize);
                }
                break;
            case VUCC_NEGATIVE_RESPONSE:
                m.responseCode1 = b[13 + offset] & 0xFF;
                m.responseCode2 = b[14 + offset] & 0xFF;
                break;
            case VUCC_REM_DATA_FILE_TRANSFER:
                m.trep = b[13 + offset] & 0xFF;
                m.msgC2 = b[14 + offset] & 0xFF;
                m.msgC1 = b[15 + offset] & 0xFF;
                int dataSize = b[16 + offset] & 0xFF;
                if (dataSize > 0) {
                    m.data = copy(b, 17 + offset, dataSize);
                }
                break;
            case VUCC_REMOTE_TRANSFER_STATUS:
            case VUCC_REMOTE_SESSION_STATUS:
                m.responseCode1 = b[13 + offset] & 0xFF;
                break;
            default:
                break;
        }
        return m;
    }

    /** Array.Copy: throws when the source is too short. */
    private static byte[] copy(byte[] source, int index, int length) {
        if (index < 0 || index + length > source.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        byte[] result = new byte[length];
        System.arraycopy(source, index, result, 0, length);
        return result;
    }

    /** ToBytes of a message to the unit, before the escaping. */
    public byte[] toBytes() {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        message.write(protocolVersion);
        if (protocolVersion == VERSION_43) {
            message.write(0);
            message.write(0);
        }
        message.write(messageType);
        switch (messageType) {
            case CCVU_ATR_TO_VU:
                message.write(atr.length);
                message.write(atr, 0, atr.length);
                break;
            case CCVU_APDU_TO_VU:
                // switched on purpose
                message.write(responseCode2);
                message.write(responseCode1);
                if (apdu == null) {
                    message.write(0);
                } else {
                    message.write(apdu.length);
                    message.write(apdu, 0, apdu.length);
                }
                break;
            case CCVU_REQ_REM_DOWNLOAD:
                message.write(trep);
                writeIntLe(message, (int) start.toEpochSecond(ZoneOffset.UTC));
                writeIntLe(message, (int) end.toEpochSecond(ZoneOffset.UTC));
                message.write(driverSlot);
                break;
            default:
                break;
        }
        byte[] bytes = message.toByteArray();
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        if (protocolVersion == VERSION_43) {
            int xor = 0;
            for (byte b : bytes) {
                xor ^= b & 0xFF;
            }
            result.write(START);
            result.write(bytes, 0, bytes.length);
            result.write(xor);
            result.write(END);
        } else {
            int crc = Checksum.crc16(Checksum.CRC16_XMODEM, ByteBuffer.wrap(bytes));
            result.write(bytes, 0, bytes.length);
            result.write(crc & 0xFF);
            result.write(crc >> 8 & 0xFF);
        }
        return result.toByteArray();
    }

    private static void writeIntLe(ByteArrayOutputStream out, int value) {
        out.write(value);
        out.write(value >> 8);
        out.write(value >> 16);
        out.write(value >> 24);
    }

    public int getProtocolVersion() {
        return protocolVersion;
    }

    public int getMessageType() {
        return messageType;
    }

    public byte[] getApdu() {
        return apdu;
    }

    public void setApdu(byte[] apdu) {
        this.apdu = apdu;
    }

    public int getTrep() {
        return trep;
    }

    public void setTrep(int trep) {
        this.trep = trep;
    }

    public int getResponseCode1() {
        return responseCode1;
    }

    public void setResponseCode1(int responseCode1) {
        this.responseCode1 = responseCode1;
    }

    public int getResponseCode2() {
        return responseCode2;
    }

    public void setResponseCode2(int responseCode2) {
        this.responseCode2 = responseCode2;
    }

    public void setAtr(byte[] atr) {
        this.atr = atr;
    }

    public void setStart(LocalDateTime start) {
        this.start = start;
    }

    public void setEnd(LocalDateTime end) {
        this.end = end;
    }

    public void setDriverSlot(int driverSlot) {
        this.driverSlot = driverSlot;
    }

    public int getMsgC1() {
        return msgC1;
    }

    public int getMsgC2() {
        return msgC2;
    }

    public byte[] getData() {
        return data;
    }

    // framing, from TachoDownloadHelper

    /** GetNextEndMessage: index of the end byte of the first message, or -1. */
    public static int nextEnd(byte[] b, boolean icp) {
        int end = icp ? ETX : END;
        int escape = icp ? DLE : ESCAPE;
        for (int i = 0; i < b.length; i++) {
            if (i - 1 > 0 && (b[i] & 0xFF) == end && !isEscape(b, i - 1, escape)) {
                return i;
            }
        }
        return -1;
    }

    /** IsEscapeByte: escape bytes in pairs are data, so it goes back two at a time. */
    private static boolean isEscape(byte[] b, int position, int escape) {
        if (position <= 0 || (b[position] & 0xFF) != escape) {
            return false;
        }
        if ((b[position - 1] & 0xFF) != escape) {
            return true;
        }
        return isEscape(b, position - 2, escape);
    }

    /** RemoveEscapeByte. For 4.x the start byte goes with the escapes; the end byte stays. */
    public static byte[] unescape(byte[] data, boolean icp) {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        if (icp) {
            boolean escape = false;
            for (byte value : data) {
                int b = value & 0xFF;
                if (b != STX && b != ETX && b != DLE || escape) {
                    message.write(b);
                    escape = false;
                    continue;
                }
                if (b == DLE) {
                    escape = true;
                } else if (b == ETX) {
                    break;
                }
            }
        } else {
            boolean escapeBefore = false;
            for (byte value : data) {
                if ((value & 0xFF) == ESCAPE && !escapeBefore) {
                    escapeBefore = true;
                } else {
                    message.write(value);
                    escapeBefore = false;
                }
            }
        }
        return message.toByteArray();
    }

    /** InsertEscapeByte. For 4.x the first and last bytes are kept as they are. */
    public static byte[] escape(byte[] data, boolean icp) {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        if (icp) {
            result.write(STX);
            result.write(STX);
            for (byte value : data) {
                int b = value & 0xFF;
                if (b == STX || b == ETX || b == DLE) {
                    result.write(DLE);
                }
                result.write(b);
            }
            result.write(ETX);
        } else if (data.length > 0) {
            result.write(data[0]);
            for (int i = 1; i < data.length - 1; i++) {
                int b = data[i] & 0xFF;
                if (b == ESCAPE || b == END) {
                    result.write(ESCAPE);
                }
                result.write(b);
            }
            result.write(data[data.length - 1]);
        }
        return result.toByteArray();
    }

    /** buildTREP: one bit per file, overview first. */
    public static int trep(boolean overview, boolean activities, boolean eventsAndFaults, boolean detailedSpeed,
            boolean technicalData, boolean cardDownload) {
        return (overview ? 1 : 0) | (activities ? 2 : 0) | (eventsAndFaults ? 4 : 0) | (detailedSpeed ? 8 : 0)
                | (technicalData ? 16 : 0) | (cardDownload ? 32 : 0);
    }

    /** BitConverter.ToString. */
    public static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder();
        for (byte b : bytes) {
            if (s.length() > 0) {
                s.append('-');
            }
            s.append(String.format("%02X", b & 0xFF));
        }
        return s.toString();
    }

    /** TachoClient.HexaToBytes. */
    public static byte[] fromHex(String hex) {
        hex = hex.replace("-", "");
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

}
