package org.traccar.protocol;

import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOption;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.util.AttributeKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.NetworkMessage;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;

/**
 * Tunnel between an Inosat unit and a tachograph download server, opened by a "99" command:
 * 99-ip(4)-port(2)-protocol(1)-tempid(2). A connection is made to the server, it gets a message with the
 * temporary id, and from then on the bytes go both ways untouched. When the unit disconnects the server connection
 * is closed; when the server disconnects the unit connection goes back to the normal protocol.
 *
 * As a pipeline handler (first of the protocol handlers) it sends the unit bytes to the server while a tunnel is
 * open, and passes them on to the frame decoder otherwise.
 */
public class InosatTachoTunnel extends ChannelInboundHandlerAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatTachoTunnel.class);

    private static final AttributeKey<Channel> TUNNEL = AttributeKey.valueOf("inosatTachoTunnel");

    private static final int COMMAND_LENGTH = 10;
    private static final int CONNECT_TIMEOUT = 10_000;

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        Channel server = ctx.channel().attr(TUNNEL).get();
        if (server != null && server.isActive()) {
            server.writeAndFlush(msg);
        } else {
            ctx.fireChannelRead(msg);
        }
    }

    /** Opens the tunnel for a "99" command. Errors are logged, the unit connection is not affected. */
    static void open(Channel device, byte[] command, boolean openProtocol) {
        if (command.length < COMMAND_LENGTH) {
            LOGGER.error("Inosat tacho command too short: {} bytes", command.length);
            return;
        }
        InetAddress address;
        try {
            address = InetAddress.getByAddress(new byte[] {command[1], command[2], command[3], command[4]});
        } catch (UnknownHostException e) {
            LOGGER.error("Inosat tacho command with an invalid address", e);
            return;
        }
        int port = (command[5] & 0xFF) << 8 | (command[6] & 0xFF);
        int protocol = command[7] & 0xFF;
        int tempId = (command[8] & 0xFF) << 8 | (command[9] & 0xFF);
        byte[] message = openProtocol ? openMessage(protocol, tempId) : message(protocol, tempId);

        LOGGER.info("Inosat tacho tunnel {} to {}:{}", tempId, address.getHostAddress(), port);
        ChannelFuture connect = new Bootstrap()
                .group(device.eventLoop())
                .channel(NioSocketChannel.class)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT)
                .handler(new ServerHandler(device, message, tempId))
                .connect(new InetSocketAddress(address, port));
        connect.addListener(future -> {
            if (!future.isSuccess()) {
                LOGGER.error("Inosat tacho tunnel {} connect failed: {}", tempId, future.cause().toString());
            }
        });
    }

    /** Technical message for Inosat units: framed, temporary id big endian, protocol at the end. */
    static byte[] message(int protocol, int tempId) {
        byte[] message = new byte[23];
        message[0] = (byte) InosatFrameDecoder.START;
        message[16] = (byte) (tempId >> 8);
        message[17] = (byte) tempId;
        message[21] = (byte) protocol;
        message[22] = (byte) InosatFrameDecoder.END;
        return message;
    }

    /** Technical message for ICP units: open protocol frame, protocol first, temporary id little endian. */
    static byte[] openMessage(int protocol, int tempId) {
        byte[] message = new byte[17];
        message[0] = InosatOpenFrameDecoder.STX;
        message[1] = InosatOpenFrameDecoder.STX;
        message[2] = (byte) protocol;
        message[12] = (byte) tempId;
        message[13] = (byte) (tempId >> 8);
        message[16] = InosatOpenFrameDecoder.ETX;
        return message;
    }

    /** Handler of the connection to the tachograph server. */
    private static final class ServerHandler extends ChannelInboundHandlerAdapter {

        private final Channel device;
        private final byte[] message;
        private final int tempId;

        private ServerHandler(Channel device, byte[] message, int tempId) {
            this.device = device;
            this.message = message;
            this.tempId = tempId;
        }

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            Channel server = ctx.channel();
            server.writeAndFlush(Unpooled.wrappedBuffer(message));
            device.attr(TUNNEL).set(server);
            device.closeFuture().addListener(future -> server.close());
            LOGGER.info("Inosat tacho tunnel {} open", tempId);
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            device.writeAndFlush(new NetworkMessage(msg, device.remoteAddress()));
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            device.attr(TUNNEL).compareAndSet(ctx.channel(), null);
            LOGGER.info("Inosat tacho tunnel {} closed", tempId);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            LOGGER.warn("Inosat tacho tunnel {} error: {}", tempId, cause.toString());
            ctx.close();
        }
    }

}
