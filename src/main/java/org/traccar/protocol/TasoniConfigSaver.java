package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.util.ReferenceCountUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.NetworkMessage;
import org.traccar.config.Keys;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runs an {@link TasoniConfigSession} per connection. Database and HTTP calls block, so the sessions run on
 * {@link TasoniConfigExecutor}, never on the Netty threads.
 *
 * When the connection ends after something was saved and the device is in bo_device_configure_after_get, the
 * configuration SMS is sent to make the unit connect to the TMService and get its new configuration.
 */
public class TasoniConfigSaver extends ChannelInboundHandlerAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(TasoniConfigSaver.class);

    private static final int ICP_DEVICE_TYPE = 22;

    static final int DEFAULT_PORT = 9092;
    static final int DEFAULT_TM_PORT = 9091;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final TasoniConfigExecutor executor = new TasoniConfigExecutor();
    private final TasoniConfigFrameDecoder frameDecoder;
    private TasoniConfigSession session;

    public TasoniConfigSaver(TasoniConfigFrameDecoder frameDecoder) {
        this.frameDecoder = frameDecoder;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        try {
            byte[] message = ByteBufUtil.getBytes((ByteBuf) msg);
            boolean open = Boolean.TRUE.equals(frameDecoder.isOpen());
            Channel channel = ctx.channel();
            SocketAddress remoteAddress = channel.remoteAddress();
            executor.execute(() -> handle(channel, remoteAddress, open, message));
        } finally {
            ReferenceCountUtil.release(msg);
        }
    }

    private void handle(Channel channel, SocketAddress remoteAddress, boolean open, byte[] message) {
        try {
            if (session == null) {
                session = new TasoniConfigSession(open, new DatabaseStorage(Context.getDataManager().getDataSource()));
            }
            byte[] answer = session.handle(message);
            if (answer != null && channel.isActive()) {
                channel.writeAndFlush(new NetworkMessage(Unpooled.wrappedBuffer(answer), remoteAddress));
            }
        } catch (Exception e) {
            LOGGER.warn("Tasoni configuration read failed, imei {}", session != null ? session.getImei() : null, e);
            channel.close();
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        super.channelInactive(ctx);
        // after the messages still queued for this connection
        executor.execute(() -> {
            if (session != null && session.getSaved() != null) {
                LOGGER.info("Tasoni configuration of imei {} saved ({}), device {}",
                        session.getImei(), session.getSaved(), session.getDeviceId());
                configureAfterGet(session.getDeviceId());
            }
        });
    }

    /** As the ConfigSaver: if the configuration was read to configure the unit, tell it to go to the TMService. */
    private static void configureAfterGet(long deviceId) {
        DataSource dataSource = Context.getDataManager().getDataSource();
        try {
            try (Connection connection = dataSource.getConnection()) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT 1 FROM bo_device_configure_after_get WHERE deviceid = ?")) {
                    statement.setLong(1, deviceId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            return;
                        }
                    }
                }
                if (!smsConfigured()) {
                    LOGGER.warn("Device {} waits to be configured, but tasoniconfig.smsUrl or serverAddress is not set",
                            deviceId);
                    return;
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM bo_device_configure_after_get WHERE deviceid = ?")) {
                    statement.setLong(1, deviceId);
                    statement.executeUpdate();
                }
            }
            if (sendConfigurationSms(dataSource, deviceId,
                    Context.getConfig().getInteger("tasonitm.port", DEFAULT_TM_PORT))) {
                LOGGER.info("Configuration SMS sent to device {}", deviceId);
            }
        } catch (Exception e) {
            LOGGER.warn("Configuration SMS to device {} failed", deviceId, e);
        }
    }

    /** The workflow writes an empty value when the GitHub variable or secret is not set. */
    static boolean smsConfigured() {
        String smsUrl = Context.getConfig().getString(Keys.TASONI_CONFIG_SMS_URL);
        String server = Context.getConfig().getString(Keys.TASONI_CONFIG_SERVER_ADDRESS);
        return smsUrl != null && !smsUrl.isEmpty() && server != null && !server.isEmpty();
    }

    /** The units get an IPv4 address: the name is resolved each time, so a new address needs no change here. */
    static InetAddress ipv4(String host) throws UnknownHostException {
        if (host == null || host.isEmpty()) {
            throw new UnknownHostException("tasoniconfig.serverAddress is not set");
        }
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (address instanceof Inet4Address) {
                return address;
            }
        }
        throw new UnknownHostException("No IPv4 address for " + host);
    }

    /**
     * Sends the technical SMS (4.x or ICP, from the device type) that makes the unit connect to this server on the
     * given port. False when the device does not exist; throws when the device type is missing or the gateway fails.
     * No database connection is held while the gateway answers.
     */
    static boolean sendConfigurationSms(DataSource dataSource, long deviceId, int port) throws Exception {
        String smsUrl = Context.getConfig().getString(Keys.TASONI_CONFIG_SMS_URL);
        String server = ipv4(Context.getConfig().getString(Keys.TASONI_CONFIG_SERVER_ADDRESS)).getHostAddress();
        String phone;
        String apn;
        String deviceType;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT phone, attributes->>'$.apn',"
                     + " attributes->>'$.deviceType' FROM tc_devices WHERE id = ?")) {
            statement.setLong(1, deviceId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return false;
                }
                phone = resultSet.getString(1);
                apn = resultSet.getString(2);
                deviceType = resultSet.getString(3);
            }
        }
        phone = phone != null ? phone : "";
        apn = apn != null ? apn : "";
        String sms = Integer.parseInt(deviceType) == ICP_DEVICE_TYPE
                ? TasoniOpenConfig.technicalSms(server, port, (int) deviceId, apn, "", "")
                : TasoniConfig.technicalSms(server, port, (int) deviceId, apn, "", "");
        String url = smsUrl + (smsUrl.contains("?") ? "&" : "?")
                + "msisdn=" + URLEncoder.encode(phone, StandardCharsets.UTF_8)
                + "&message=" + URLEncoder.encode(sms, StandardCharsets.UTF_8);
        int status = get(url);
        if (status / 100 != 2) {
            throw new IllegalStateException("SMS gateway answered " + status);
        }
        return true;
    }

    /** The address has the gateway token, so the errors, which may quote it, are replaced by their type. */
    static int get(String url) throws IOException, InterruptedException {
        try {
            return HTTP.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException | IllegalArgumentException e) {
            throw new IOException("SMS gateway request failed: " + e.getClass().getName());
        }
    }

    /** bo_device_details through the Traccar database. */
    static final class DatabaseStorage implements TasoniConfigSession.Storage {

        private final DataSource dataSource;

        DatabaseStorage(DataSource dataSource) {
            this.dataSource = dataSource;
        }

        @Override
        public long deviceId(String imei) throws Exception {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT id FROM tc_devices WHERE uniqueid = ?")) {
                statement.setString(1, imei);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        throw new IllegalStateException("no device with imei " + imei);
                    }
                    return resultSet.getLong(1);
                }
            }
        }

        @Override
        public void save(Map<String, Object> fields) throws Exception {
            String sql = insertSql(fields);
            List<Object> values = new ArrayList<>();
            for (Object value : fields.values()) {
                if (value != TasoniConfigSession.NOW) {
                    values.add(value);
                }
            }
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(sql)) {
                int index = 1;
                for (int pass = 0; pass < 2; pass++) { // insert values, then update values
                    for (Object value : values) {
                        statement.setObject(index++, value);
                    }
                }
                statement.executeUpdate();
            }
        }

        /** INSERT ... ON DUPLICATE KEY UPDATE, as the ConfigSaver; now() for {@link TasoniConfigSession#NOW}. */
        static String insertSql(Map<String, Object> fields) {
            StringBuilder columns = new StringBuilder();
            StringBuilder values = new StringBuilder();
            StringBuilder updates = new StringBuilder();
            for (Map.Entry<String, Object> entry : fields.entrySet()) {
                String column = "`" + entry.getKey() + "`";
                String value = entry.getValue() == TasoniConfigSession.NOW ? "now()" : "?";
                if (columns.length() > 0) {
                    columns.append(", ");
                    values.append(", ");
                    updates.append(", ");
                }
                columns.append(column);
                values.append(value);
                updates.append(column).append(" = ").append(value);
            }
            return "INSERT INTO bo_device_details (" + columns + ") VALUES (" + values
                    + ") ON DUPLICATE KEY UPDATE " + updates;
        }

    }

}
