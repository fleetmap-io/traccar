package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.BaseProtocolDecoder;
import org.traccar.Context;
import org.traccar.DeviceSession;
import org.traccar.NetworkMessage;
import org.traccar.Protocol;
import org.traccar.config.Keys;
import org.traccar.model.Position;

import java.net.SocketAddress;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Inosat protocol 4.x (Inofrota units), replacing the old .NET Receiver. The unit sends a batch of messages and an
 * end of route message; the batch is decoded when the end arrives and acknowledged after it.
 *
 * Positions come out as the Receiver made them through OsmAnd: same attributes, same values and protocol "osmand",
 * because reports treat osmand positions with an odometer in a special way.
 */
public class InosatProtocolDecoder extends BaseProtocolDecoder {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatProtocolDecoder.class);

    /** Protocol name stored in the positions, see the class comment. */
    static final String POSITION_PROTOCOL = "osmand";

    private static final int MAX_BATCH = 10000;

    private final List<InosatRecord> batch = new ArrayList<>();
    private final String source;

    public InosatProtocolDecoder(Protocol protocol) {
        super(protocol);
        source = Context.getConfig().getString(Keys.PROTOCOL_SOURCE.withPrefix(getProtocolName()));
    }

    @Override
    protected Object decode(Channel channel, SocketAddress remoteAddress, Object msg) throws Exception {

        byte[] frame = ByteBufUtil.getBytes((ByteBuf) msg);

        InosatRecord record = decodeRecord(frame);
        if (record != null) {
            if (batch.size() >= MAX_BATCH) {
                LOGGER.error("Inosat batch over {} messages without end of route, dropped: unit {}",
                        MAX_BATCH, record.imei);
                batch.clear();
            }
            batch.add(record);
        }

        byte[] ack = endOfRouteAck(frame);
        if (ack == null) {
            return null;
        }

        List<Position> positions = null;
        try {
            if (record != null) {
                positions = decodeBatch(channel, remoteAddress, record.imei);
            }
        } finally {
            batch.clear();
            // acknowledged even when nothing could be decoded, so the unit does not resend it forever
            if (channel != null) {
                channel.writeAndFlush(new NetworkMessage(Unpooled.wrappedBuffer(ack), remoteAddress));
                InosatCommands commands = InosatCommands.getInstance();
                if (commands != null && record != null && !record.imei.isEmpty()) {
                    commands.register(record.imei, channel, isOpenProtocol());
                    commands.trySend(record.imei, true);
                }
            }
        }
        return positions == null || positions.isEmpty() ? null : positions;
    }

    /** Decodes one frame, null when it cannot be decoded. */
    protected InosatRecord decodeRecord(byte[] frame) {
        return InosatRecord.decode(frame);
    }

    /** The acknowledge to send when the frame is an end of route message, otherwise null. */
    protected byte[] endOfRouteAck(byte[] frame) {
        if (frame.length < 5) {
            return null;
        }
        int version = frame[0] & 0xFF;
        if (version >= InosatRecord.V40 && version <= InosatRecord.V43
                && (frame[4] & 0xFF) == InosatRecord.TYPE_ROUTE_EXTRACTION_END) {
            return endOfRouteAck(version);
        }
        return null;
    }

    /** The open protocol variant (ICP units), which uses another message format for the tachograph tunnel. */
    protected boolean isOpenProtocol() {
        return false;
    }

    /** End of route acknowledge: version, client 0, type 7, 0, 0 locations, XOR checksum; escaped and framed. */
    static byte[] endOfRouteAck(int version) {
        byte[] message = {(byte) version, 0, 0, 7, 0, 0, 0};
        for (int i = 0; i < message.length - 1; i++) {
            message[6] ^= message[i];
        }
        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(InosatFrameDecoder.START);
        for (byte b : message) {
            if ((b & 0xFF) == InosatFrameDecoder.START || (b & 0xFF) == InosatFrameDecoder.END) {
                buf.writeByte(InosatFrameDecoder.START);
            }
            buf.writeByte(b);
        }
        buf.writeByte(InosatFrameDecoder.END);
        byte[] result = ByteBufUtil.getBytes(buf);
        buf.release();
        return result;
    }

    private List<Position> decodeBatch(Channel channel, SocketAddress remoteAddress, String imei) {

        DeviceSession deviceSession = getDeviceSession(channel, remoteAddress, imei);
        if (deviceSession == null) {
            return null;
        }

        List<String> xperts = new ArrayList<>();
        for (InosatRecord r : batch) {
            if (r.xpert != null) {
                xperts.add(r.xpert);
            }
        }

        List<Position> positions = new ArrayList<>();
        Set<String> xpertsWithPosition = new HashSet<>();
        for (InosatRecord r : batch) {
            if (!r.location) {
                continue;
            }
            List<String> matched = matchXperts(r.timestamp, xperts);
            try {
                Position position = decodePosition(deviceSession, r, matched);
                if (position != null) {
                    positions.add(position);
                }
            } catch (RuntimeException e) {
                LOGGER.error("Inosat position dropped, invalid xpert data: unit {} xpert {}: {}",
                        imei, matched, e.toString());
                continue;
            }
            xpertsWithPosition.addAll(matched);
        }

        // xpert messages that did not go with any position are stored on their own, at the last known location
        for (String xpert : xperts) {
            if (!xpertsWithPosition.contains(xpert)) {
                Position position = new Position(POSITION_PROTOCOL);
                position.setDeviceId(deviceSession.getDeviceId());
                position.setValid(true);
                position.setTime(new Date());
                position.set("source", source);
                position.set("rawXpert", cleanXpert(xpert));
                getLastLocation(position, position.getDeviceTime());
                positions.add(position);
            }
        }

        return positions;
    }

    /** Xpert messages dated less than 60 seconds away from the position. */
    private static List<String> matchXperts(long timestamp, List<String> xperts) {
        List<String> result = new ArrayList<>();
        for (String xpert : xperts) {
            String[] values = xpert.split(",", -1);
            if (values.length < 2) {
                continue;
            }
            Long date = parseXpertDate(values[1]);
            if (date != null && Math.abs(date - timestamp) < 60) {
                result.add(xpert);
            }
        }
        return result;
    }

    /** yyyyMMddHHmmss as UTC epoch seconds, null when invalid. */
    private static Long parseXpertDate(String value) {
        if (value.length() != 14 || !InosatRecord.isDigits(value)) {
            return null;
        }
        try {
            return LocalDateTime.of(
                    Integer.parseInt(value.substring(0, 4)), Integer.parseInt(value.substring(4, 6)),
                    Integer.parseInt(value.substring(6, 8)), Integer.parseInt(value.substring(8, 10)),
                    Integer.parseInt(value.substring(10, 12)), Integer.parseInt(value.substring(12, 14)))
                    .toEpochSecond(ZoneOffset.UTC);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** Printable ASCII only, without backslashes, like the Receiver did before sending rawXpert. */
    static String cleanXpert(String xpert) {
        return xpert.replaceAll("[^\\x20-\\x7E]|\\\\", "");
    }

    private Position decodePosition(DeviceSession deviceSession, InosatRecord r, List<String> xperts) {

        // values carried by the xpert messages that go with the position
        Integer rpm = null;
        Float fuelLevel = null;
        Long totalDistance = null;
        String tachoDriver = null;
        Long tachoOdometer = null;
        Integer driverState = null;
        String fuelUsed = null;
        for (String xpert : xperts) {
            String[] values = xpert.split(",", -1);
            switch (Integer.parseInt(values[0])) {
                case 1: // driving data
                    rpm = (int) Float.parseFloat(values[4]);
                    fuelLevel = Float.parseFloat(values[8]) / 10;
                    break;
                case 2: // tachograph
                    tachoDriver = tachoDriver(values);
                    tachoOdometer = tachoOdometer(values);
                    driverState = tachoDriverState(values);
                    break;
                case 3: // end of trip
                    totalDistance = (long) (Double.parseDouble(values[2]) * 1000);
                    fuelUsed = values[4];
                    break;
                default:
                    break;
            }
        }

        if (r.reasonCode >= 101 && r.reasonCode <= 125) {
            return null; // reveal reason codes were never stored
        }

        Position position = new Position(POSITION_PROTOCOL);
        position.setDeviceId(deviceSession.getDeviceId());

        long timestamp = r.timestamp;
        if (timestamp < Integer.MAX_VALUE) {
            timestamp *= 1000; // OsmAnd takes larger values as milliseconds
        }
        position.setTime(new Date(timestamp));
        position.setLatitude(r.latitude);
        position.setLongitude(r.longitude);
        position.setCourse(r.heading);
        position.setValid(r.hasGps);
        if (r.hasGps) {
            position.setSpeed(r.speed / 1.852);
        }

        position.set(Position.KEY_IGNITION, r.ignition);
        position.set(Position.KEY_EVENT, (double) r.reasonCode);
        position.set("do1", r.immobilization);
        if (xperts.isEmpty()) {
            if (r.fuelTankLevel != null) {
                position.set(Position.KEY_FUEL_LEVEL, (double) r.fuelTankLevel);
            }
        } else if (fuelLevel != null) {
            position.set(Position.KEY_FUEL_LEVEL, Double.parseDouble(Float.toString(fuelLevel)));
        }
        setOsmAndValue(position, "fuelUsed", fuelUsed);
        if (rpm != null) {
            position.set(Position.KEY_RPM, (double) rpm);
        }
        position.set("voltage", (double) r.voltage);
        position.set("intVoltage", (double) r.internalVoltage);
        position.set("sats", (double) r.satellites);
        position.set("gsmSignal", (double) r.gsmSignal);
        if (r.incDistance != null) {
            position.set("incDistance", (double) r.incDistance);
        }
        if (totalDistance != null) {
            position.set(Position.KEY_ODOMETER, (double) totalDistance);
        }
        position.set("source", source);

        if (r.driverId != 0) {
            position.set(Position.KEY_DRIVER_UNIQUE_ID, String.valueOf(r.driverId));
        } else if (tachoDriver != null && !tachoDriver.isEmpty()) {
            position.set(Position.KEY_DRIVER_UNIQUE_ID, tachoDriver);
        }
        if (tachoOdometer != null) {
            position.set("tachoOdometer", (double) tachoOdometer);
        }
        if (driverState != null) {
            position.set("driverState", (double) driverState);
        }

        position.set("do2", r.actuator);
        for (int i = 0; i < 5; i++) {
            position.set("di" + (i + 2), r.digitalPorts[i]);
        }
        for (int i = 0; i < r.temperatures.length; i++) {
            position.set("temp" + (i + 1), (double) r.temperatures[i]);
        }
        if (!xperts.isEmpty()) {
            List<String> cleaned = new ArrayList<>();
            for (String xpert : xperts) {
                cleaned.add(cleanXpert(xpert));
            }
            position.set("rawXpert", String.join(";", cleaned));
        }

        if (position.getLatitude() == 0 && position.getLongitude() == 0) {
            getLastLocation(position, position.getDeviceTime());
        }
        return position;
    }

    /** Same typing as OsmAnd for free values: number, then boolean, then text; empty values are not stored. */
    private static void setOsmAndValue(Position position, String key, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        try {
            position.set(key, Double.parseDouble(value));
        } catch (NumberFormatException e) {
            if ("true".equals(value) || "false".equals(value)) {
                position.set(key, Boolean.parseBoolean(value));
            } else {
                position.set(key, value);
            }
        }
    }

    // tachograph values; any error gives no value, as in the Receiver

    private static String tachoDriver(String[] values) {
        try {
            String id = values[14];
            if (!id.isEmpty()) {
                return id;
            }
            id = values[15];
            return id.isEmpty() ? null : id;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Long tachoOdometer(String[] values) {
        try {
            String value = values[17];
            return value.isEmpty() ? null : (long) (Double.parseDouble(value) * 1000);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Integer tachoDriverState(String[] values) {
        try {
            return Integer.parseInt(values[2]);
        } catch (RuntimeException e) {
            return null;
        }
    }

}
