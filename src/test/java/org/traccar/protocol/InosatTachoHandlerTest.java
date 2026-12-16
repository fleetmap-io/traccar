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
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.traccar.NetworkMessage;
import org.traccar.WrapperInboundHandler;
import org.traccar.handler.NetworkMessageHandler;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** A unit over a local socket. The download is an installation check, the shortest one. */
public class InosatTachoHandlerTest {

    private static final byte[] COMMAND = InosatCommands.hexToBytes("99-00-00-00-00-00-00-09-12-34");
    private static final byte[] ICP_COMMAND = InosatCommands.hexToBytes("99-00-00-00-00-00-00-0A-12-34");
    private static final String OPEN_SESSION = "FE-09-00-00-55-5C-FF";

    private final NioEventLoopGroup group = new NioEventLoopGroup(1);
    private final BlockingQueue<Channel> devices = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> decoded = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> results = new LinkedBlockingQueue<>();

    private final InosatTachoDownload.Storage storage = (InosatTachoDownload.Storage) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[] {InosatTachoDownload.Storage.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "detailsId":
                        return 0;
                    case "installationDeviceId":
                        assertEquals(0x1234, args[0]);
                        return 5;
                    case "installationResult":
                        results.add(args[1] + " " + args[2]);
                        return null;
                    default:
                        throw new IllegalStateException(method.getName());
                }
            });

    private Socket unit;
    private InputStream in;
    private OutputStream out;
    private Channel device;

    @Before
    public void connect() throws Exception {
        Channel server = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline().addLast(new NetworkMessageHandler());
                        ch.pipeline().addLast(new WrapperInboundHandler(new InosatTachoHandler()));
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
        unit = new Socket(InetAddress.getLoopbackAddress(), ((InetSocketAddress) server.localAddress()).getPort());
        unit.setSoTimeout(5000);
        unit.setTcpNoDelay(true);
        in = unit.getInputStream();
        out = unit.getOutputStream();
        device = devices.poll(5, TimeUnit.SECONDS);
        assertNotNull(device);
    }

    @After
    public void close() throws Exception {
        unit.close();
        group.shutdownGracefully(0, 1, TimeUnit.SECONDS).sync();
    }

    private void start(byte[] command, boolean icp) {
        InosatTachoHandler.start(device, command, icp, null, storage);
    }

    private String read(int length) throws Exception {
        byte[] data = new byte[length];
        for (int offset = 0; offset < length;) {
            int count = in.read(data, offset, length - offset);
            assertTrue(count > 0);
            offset += count;
        }
        return InosatTachoMessage.hex(data);
    }

    private static byte[] sessionOpened() {
        byte[] message = new byte[19];
        message[0] = (byte) 0xFE;
        message[1] = 9;
        message[5] = 0x54;
        message[16] = 0x01;
        message[18] = (byte) 0xFF;
        return message;
    }

    /** The download ends in its own thread, just after its result. */
    private void assertDecodedAgain() throws Exception {
        String value = null;
        for (int i = 0; i < 50 && value == null; i++) {
            out.write(3);
            value = decoded.poll(100, TimeUnit.MILLISECONDS);
        }
        assertEquals("03", value);
        Thread.sleep(100);
        decoded.clear();
    }

    @Test
    public void testDownloadsOnTheUnitConnection() throws Exception {
        out.write(new byte[] {1, 2});
        assertEquals("0102", decoded.poll(5, TimeUnit.SECONDS));

        for (int i = 0; i < 2; i++) { // the connection is still good for another one
            start(COMMAND, false);
            assertEquals(OPEN_SESSION, read(7));
            out.write(sessionOpened());
            assertEquals("true Instalation OK", results.poll(5, TimeUnit.SECONDS));
            assertNull(decoded.poll());
            assertDecodedAgain();
            assertTrue(device.isActive());
        }
    }

    @Test
    public void testIcp() throws Exception {
        start(ICP_COMMAND, true);
        assertEquals("0F-0F-0A-55", read(4));
    }

    @Test
    public void testOneDownloadAtATime() throws Exception {
        start(COMMAND, false);
        start(COMMAND, false);
        assertEquals(OPEN_SESSION, read(7));
        out.write(sessionOpened());
        assertEquals("true Instalation OK", results.poll(5, TimeUnit.SECONDS));
        assertDecodedAgain();
        assertNull(results.poll());
        assertEquals(0, in.available());
    }

    @Test
    public void testUnitDisconnects() throws Exception {
        start(COMMAND, false);
        assertEquals(OPEN_SESSION, read(7));
        unit.close();
        // at once, not after the read timeout
        assertEquals("false Session Status Not Received", results.poll(5, TimeUnit.SECONDS));
    }

    @Test
    public void testIgnoredCommands() throws Exception {
        start(new byte[] {(byte) 0x99, 1}, false);
        InosatTachoHandler.start(device, COMMAND, false); // tacho is off
        out.write(4);
        assertEquals("04", decoded.poll(5, TimeUnit.SECONDS));
    }

    @Test
    public void testCommandBytes() {
        assertArrayEquals(new byte[] {(byte) 0x99, 0, 0, 0, 0, 0, 0, 9, 0x12, 0x34}, COMMAND);
    }

}
