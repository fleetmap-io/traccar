package org.traccar.protocol;

/**
 * Decodes one message of the Tasoni open protocol (ICP units), ported from UnitProtocol OpenUnitRecord.
 * The result is an TasoniRecord with the values the old Receiver sent for it, so positions are built the same way
 * as for the Tasoni 4.x protocol.
 */
final class TasoniOpenRecord {

    static final int VERSION = 10;

    static final int TYPE_ROUTE_EXTRACTION_END = 0x20;
    static final int TYPE_XPERT_GENERIC_DATA = 0x23;
    static final int TYPE_UNIT_LOCATION = 0x24;
    static final int TYPE_UNIT_LOCATION_INC_DISTANCE = 0x38;
    static final int TYPE_UNIT_LOCATION_TOTAL_DISTANCE = 0x39;

    /** Version (1), IMEI (8 bytes BCD) and type (1). */
    private static final int HEADER = 10;
    private static final int CRC = 2;

    private static final int LOCATION_LENGTH = 38;

    private TasoniOpenRecord() {
    }

    /**
     * Decodes one unescaped message (version up to and including the CRC).
     * Returns null when it cannot be decoded; non location messages come back without location and xpert.
     */
    static TasoniRecord decode(byte[] message) {
        TasoniRecord r = new TasoniRecord();
        try {
            r.version = message[0] & 0xFF;
            r.imei = TasoniRecord.bcd(message, 1, 8).substring(1);
            if (r.version != VERSION) {
                return r;
            }
            r.type = message[9] & 0xFF;
            switch (r.type) {
                case TYPE_UNIT_LOCATION:
                case TYPE_UNIT_LOCATION_INC_DISTANCE:
                case TYPE_UNIT_LOCATION_TOTAL_DISTANCE:
                    decodeLocation(r, TasoniRecord.contents(message, HEADER, LOCATION_LENGTH));
                    break;
                case TYPE_XPERT_GENERIC_DATA:
                    r.xpert = TasoniXpert.decodeOpen(
                            TasoniRecord.contents(message, HEADER, message.length - HEADER - CRC));
                    break;
                default:
                    break;
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void decodeLocation(TasoniRecord r, byte[] m) {
        r.reasonCode = m[0] & 0xFF;
        r.timestamp = TasoniRecord.parseTimestamp(TasoniRecord.bcd(m, 1, 6), true);
        r.latitude = TasoniRecord.gmdToGd(
                Integer.parseInt(TasoniRecord.bcd(m, 7, 2)), Integer.parseInt(TasoniRecord.bcd(m, 9, 2)));
        r.longitude = TasoniRecord.gmdToGd(
                Integer.parseInt(TasoniRecord.bcd(m, 11, 3)), Integer.parseInt(TasoniRecord.bcd(m, 14, 2)));
        r.heading = u16le(m, 16);
        r.speed = u16le(m, 18) / 10f;
        r.satellites = m[20] & 0xFF;

        int status = m[21] & 0xFF;
        if (!TasoniRecord.bit(status, 0)) {
            r.latitude *= -1;
        }
        if (TasoniRecord.bit(status, 1)) {
            r.longitude *= -1;
        }
        r.hasGps = !TasoniRecord.bit(status, 3);

        r.temperatures[0] = TasoniRecord.temperature(m[22] & 0xFF);
        r.temperatures[1] = TasoniRecord.temperature(m[23] & 0xFF);

        int peripherals = m[24] & 0xFF;
        r.ignition = TasoniRecord.bit(peripherals, 0);
        for (int i = 1; i <= 5; i++) {
            r.digitalPorts[i - 1] = TasoniRecord.bit(peripherals, i);
        }
        int outputs = m[25] & 0xFF;
        r.immobilization = TasoniRecord.bit(outputs, 4);
        r.actuator = TasoniRecord.bit(outputs, 5);

        r.driverId = TasoniRecord.driverKey(m, 26);
        // 32 is the external voltage, which the Receiver did not send; it sent the internal battery as voltage
        r.voltage = m[33] & 0xFF;
        r.gsmSignal = m[34] & 0xFF;
        if (!((m[36] & 0xFF) == 0xFD && (m[35] & 0xFF) == 0xFD)) {
            r.fuelTankLevel = (short) u16le(m, 35);
        }
        r.location = true;
    }

    private static int u16le(byte[] m, int offset) {
        return (m[offset + 1] & 0xFF) << 8 | (m[offset] & 0xFF);
    }

}
