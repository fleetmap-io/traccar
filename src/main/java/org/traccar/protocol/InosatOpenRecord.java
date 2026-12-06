package org.traccar.protocol;

/**
 * Decodes one message of the Inosat open protocol (ICP units), ported from UnitProtocol OpenUnitRecord.
 * The result is an InosatRecord with the values the old Receiver sent for it, so positions are built the same way
 * as for the Inosat 4.x protocol.
 */
final class InosatOpenRecord {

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

    private InosatOpenRecord() {
    }

    /**
     * Decodes one unescaped message (version up to and including the CRC).
     * Returns null when it cannot be decoded; non location messages come back without location and xpert.
     */
    static InosatRecord decode(byte[] message) {
        InosatRecord r = new InosatRecord();
        try {
            r.version = message[0] & 0xFF;
            r.imei = InosatRecord.bcd(message, 1, 8).substring(1);
            if (r.version != VERSION) {
                return r;
            }
            r.type = message[9] & 0xFF;
            switch (r.type) {
                case TYPE_UNIT_LOCATION:
                case TYPE_UNIT_LOCATION_INC_DISTANCE:
                case TYPE_UNIT_LOCATION_TOTAL_DISTANCE:
                    decodeLocation(r, InosatRecord.contents(message, HEADER, LOCATION_LENGTH));
                    break;
                case TYPE_XPERT_GENERIC_DATA:
                    r.xpert = InosatXpert.decodeOpen(
                            InosatRecord.contents(message, HEADER, message.length - HEADER - CRC));
                    break;
                default:
                    break;
            }
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void decodeLocation(InosatRecord r, byte[] m) {
        r.reasonCode = m[0] & 0xFF;
        r.timestamp = InosatRecord.parseTimestamp(InosatRecord.bcd(m, 1, 6), true);
        r.latitude = InosatRecord.gmdToGd(
                Integer.parseInt(InosatRecord.bcd(m, 7, 2)), Integer.parseInt(InosatRecord.bcd(m, 9, 2)));
        r.longitude = InosatRecord.gmdToGd(
                Integer.parseInt(InosatRecord.bcd(m, 11, 3)), Integer.parseInt(InosatRecord.bcd(m, 14, 2)));
        r.heading = u16le(m, 16);
        r.speed = u16le(m, 18) / 10f;
        r.satellites = m[20] & 0xFF;

        int status = m[21] & 0xFF;
        if (!InosatRecord.bit(status, 0)) {
            r.latitude *= -1;
        }
        if (InosatRecord.bit(status, 1)) {
            r.longitude *= -1;
        }
        r.hasGps = !InosatRecord.bit(status, 3);

        r.temperatures[0] = InosatRecord.temperature(m[22] & 0xFF);
        r.temperatures[1] = InosatRecord.temperature(m[23] & 0xFF);

        int peripherals = m[24] & 0xFF;
        r.ignition = InosatRecord.bit(peripherals, 0);
        for (int i = 1; i <= 5; i++) {
            r.digitalPorts[i - 1] = InosatRecord.bit(peripherals, i);
        }
        int outputs = m[25] & 0xFF;
        r.immobilization = InosatRecord.bit(outputs, 4);
        r.actuator = InosatRecord.bit(outputs, 5);

        r.driverId = InosatRecord.driverKey(m, 26);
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
