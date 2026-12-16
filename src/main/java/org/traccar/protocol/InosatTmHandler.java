package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.util.ReferenceCountUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.NetworkMessage;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.SocketAddress;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.util.Map;
import java.util.TreeMap;

/**
 * Runs an {@link InosatTmSession} per connection, on {@link InosatConfigExecutor} (database and HTTP calls block). The
 * connection is closed when the session is over, as the TMService did.
 */
public class InosatTmHandler extends ChannelInboundHandlerAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatTmHandler.class);

    private final InosatConfigExecutor executor = new InosatConfigExecutor();
    private final InosatConfigFrameDecoder frameDecoder;
    private InosatTmSession session;

    public InosatTmHandler(InosatConfigFrameDecoder frameDecoder) {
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
                session = new InosatTmSession(open, new DatabaseStorage(Context.getDataManager().getDataSource()));
            }
            byte[] answer = session.handle(message);
            if (answer != null && channel.isActive()) {
                channel.writeAndFlush(new NetworkMessage(Unpooled.wrappedBuffer(answer), remoteAddress));
            }
            if (session.isDone()) {
                channel.writeAndFlush(Unpooled.EMPTY_BUFFER).addListener(ChannelFutureListener.CLOSE);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Inosat configuration failed", e);
            channel.close();
        }
    }

    private void fail(String error) {
        executor.execute(() -> {
            if (session != null) {
                session.fail(error);
            }
        });
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
        if (evt instanceof IdleStateEvent) {
            fail(InosatTmSession.TIMED_OUT);
        }
        super.userEventTriggered(ctx, evt);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        if (cause instanceof IOException && cause.getMessage() != null && cause.getMessage().contains("reset")) {
            fail(InosatTmSession.RESET);
        } else {
            fail("Unable to read data from the transport connection: " + cause.getMessage());
        }
        super.exceptionCaught(ctx, cause);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        fail(InosatTmSession.CLOSED); // nothing if the session is over already
        super.channelInactive(ctx);
    }

    /** bo_device_details through the Traccar database. */
    static final class DatabaseStorage implements InosatTmSession.Storage {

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
                        throw new IllegalStateException(
                                "Cannot find device with imei:" + imei + " -> abort operation");
                    }
                    return resultSet.getLong(1);
                }
            }
        }

        @Override
        public Map<String, Object> configuration(long deviceId, boolean open) throws Exception {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         InosatTmSession.CONFIGURATION_QUERY + (open ? "deviceid" : "d.id") + " = ?")) {
                statement.setLong(1, deviceId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        return null;
                    }
                    Map<String, Object> row = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                    ResultSetMetaData metaData = resultSet.getMetaData();
                    for (int i = metaData.getColumnCount(); i >= 1; i--) { // first column wins, as in C#
                        Object value = metaData.getColumnType(i) == Types.TIME
                                ? resultSet.getString(i) : resultSet.getObject(i);
                        row.put(metaData.getColumnLabel(i), value);
                    }
                    return row;
                }
            }
        }

        /** TMServer.TryGetConfig: the unit is sent to the configuration reader, then configured from here. */
        @Override
        public boolean requestConfiguration(long deviceId) {
            if (!InosatConfigSaver.smsConfigured()) {
                LOGGER.warn("Device {} has no configuration, but inosatconfig.smsUrl or serverAddress is not set",
                        deviceId);
                return false;
            }
            try {
                if (!InosatConfigSaver.sendConfigurationSms(dataSource, deviceId,
                        Context.getConfig().getInteger("inosatconfig.port", InosatConfigSaver.DEFAULT_PORT))) {
                    LOGGER.warn("TryGetConfig - No device found with id:{} -> skip", deviceId);
                    return false;
                }
                try (Connection connection = dataSource.getConnection();
                     PreparedStatement statement = connection.prepareStatement(
                             "INSERT IGNORE INTO bo_device_configure_after_get(deviceid) VALUES(?)")) {
                    statement.setLong(1, deviceId);
                    statement.executeUpdate();
                }
                return true;
            } catch (Exception e) {
                LOGGER.warn("Failed to invoke ConfigSaver", e);
                return false;
            }
        }

        @Override
        public void update(String sql, Object... values) throws Exception {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < values.length; i++) {
                    statement.setObject(i + 1, values[i]);
                }
                statement.executeUpdate();
            }
        }

    }

}
