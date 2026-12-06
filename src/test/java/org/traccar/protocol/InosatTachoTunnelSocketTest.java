package org.traccar.protocol;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import org.junit.Test;
import org.traccar.NetworkMessage;
import org.traccar.WrapperInboundHandler;
import org.traccar.handler.NetworkMessageHandler;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/** Unit, Traccar and tachograph server over local sockets. */
public class InosatTachoTunnelSocketTest {

    private static byte[] read(InputStream in, int length) throws Exception {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(data, offset, length - offset);
            if (n < 0) {
                throw new IllegalStateException("closed");
            }
            offset += n;
        }
        return data;
    }

    @Test
    public void testTunnel() throws Exception {

        NioEventLoopGroup group = new NioEventLoopGroup(1);
        BlockingQueue<Channel> devices = new ArrayBlockingQueue<>(1);
        BlockingQueue<String> decoded = new ArrayBlockingQueue<>(10);
        try (ServerSocket tachoServer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {

            Channel server = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline().addLast(new NetworkMessageHandler());
                            ch.pipeline().addLast(new WrapperInboundHandler(new InosatTachoTunnel()));
                            ch.pipeline().addLast(new ChannelInboundHandlerAdapter() {
                                @Override
                                public void channelActive(ChannelHandlerContext ctx) {
                                    devices.add(ctx.channel());
                                }

                                @Override
                                public void channelRead(ChannelHandlerContext ctx, Object msg) {
                                    ByteBuf buf = (ByteBuf) ((NetworkMessage) msg).getMessage();
                                    decoded.add(ByteBufUtil.hexDump(buf));
                                    buf.release();
                                }
                            });
                        }
                    })
                    .bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).sync().channel();
            int port = ((InetSocketAddress) server.localAddress()).getPort();

            try (Socket unit = new Socket(InetAddress.getLoopbackAddress(), port)) {
                InputStream unitIn = unit.getInputStream();
                OutputStream unitOut = unit.getOutputStream();
                Channel device = devices.poll(5, TimeUnit.SECONDS);
                assertNotNull(device);

                // before the tunnel, bytes go to the protocol handlers
                unitOut.write(new byte[] {1, 2});
                assertEquals("0102", decoded.poll(5, TimeUnit.SECONDS));

                int tachoPort = tachoServer.getLocalPort();
                byte[] command = InosatCommands.hexToBytes(String.format("997F000001%04X031234", tachoPort));
                InosatTachoTunnel.open(device, command, false);

                try (Socket tacho = tachoServer.accept()) {
                    tacho.setSoTimeout(5000);
                    unit.setSoTimeout(5000);
                    InputStream tachoIn = tacho.getInputStream();
                    assertEquals("fe000000000000000000000000000000123400000003ff",
                            ByteBufUtil.hexDump(read(tachoIn, 23)));

                    tacho.getOutputStream().write(new byte[] {(byte) 0xAA, (byte) 0xBB});
                    assertEquals("aabb", ByteBufUtil.hexDump(read(unitIn, 2)));

                    unitOut.write(new byte[] {(byte) 0xCC, (byte) 0xDD});
                    assertEquals("ccdd", ByteBufUtil.hexDump(read(tachoIn, 2)));
                }

                // server closed the tunnel: back to the protocol handlers
                long deadline = System.currentTimeMillis() + 5000;
                while (System.currentTimeMillis() < deadline) {
                    unitOut.write(new byte[] {3});
                    String value = decoded.poll(200, TimeUnit.MILLISECONDS);
                    if (value != null) {
                        assertEquals("03", value);
                        break;
                    }
                }
            }
            server.close().sync();
        } finally {
            group.shutdownGracefully(0, 1, TimeUnit.SECONDS).sync();
        }
    }

}
