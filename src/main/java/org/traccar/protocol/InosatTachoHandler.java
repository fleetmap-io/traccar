package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.util.AttributeKey;
import io.netty.util.ReferenceCountUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.NetworkMessage;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Tachograph downloads on the connection of an Inosat unit, started by a "99" command:
 * 99-ip(4)-port(2)-protocol(1)-tempid(2). The address is from when the download was made by another server, it is
 * not used.
 *
 * As a pipeline handler (first of the protocol handlers) it gives the unit bytes to the download while there is one,
 * and passes them on to the frame decoder otherwise. The unit connection stays open when the download ends.
 *
 * One thread per download, as the TachoServer: it waits for the unit, the card reader and the database. The network
 * side only queues what it receives.
 */
public class InosatTachoHandler extends ChannelInboundHandlerAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatTachoHandler.class);

    private static final AttributeKey<UnitConnection> DOWNLOAD = AttributeKey.valueOf("inosatTachoDownload");

    private static final int COMMAND_LENGTH = 10;

    /** The downloads at the same time are less than 10; above this they are refused, and launched again later. */
    private static final int MAX_THREADS = 100;

    private static final ExecutorService EXECUTOR = new ThreadPoolExecutor(
            0, MAX_THREADS, 60, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
                Thread thread = new Thread(r, "inosat-tacho");
                thread.setDaemon(true);
                return thread;
            });

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        UnitConnection connection = ctx.channel().attr(DOWNLOAD).get();
        if (connection == null) {
            ctx.fireChannelRead(msg);
            return;
        }
        try {
            connection.receive(ByteBufUtil.getBytes((ByteBuf) msg));
        } finally {
            ReferenceCountUtil.release(msg);
        }
    }

    /** Starts the download of a "99" command. Errors are logged, the unit connection is not affected. */
    static void start(Channel device, byte[] command, boolean openProtocol) {
        InosatTachoServer server = InosatTachoServer.getInstance();
        if (server == null) {
            LOGGER.warn("Inosat tacho command ignored, tacho is off");
            return;
        }
        start(device, command, openProtocol, server.getClient(), server);
    }

    static void start(Channel device, byte[] command, boolean openProtocol,
            InosatTachoDownload.CardReader cardReader, InosatTachoDownload.Storage storage) {
        if (command.length < COMMAND_LENGTH) {
            LOGGER.error("Inosat tacho command too short: {} bytes", command.length);
            return;
        }
        int protocol = command[7] & 0xFF;
        int tempId = (command[8] & 0xFF) << 8 | (command[9] & 0xFF);
        UnitConnection connection = new UnitConnection(device);
        if (!device.attr(DOWNLOAD).compareAndSet(null, connection)) {
            LOGGER.warn("Inosat tacho command {} ignored, the unit already has a download", tempId);
            return;
        }
        ChannelFutureListener closeListener = future -> connection.close();
        device.closeFuture().addListener(closeListener);
        InosatTachoDownload download = new InosatTachoDownload(
                connection, cardReader, storage, protocol, tempId, openProtocol);
        try {
            EXECUTOR.execute(() -> {
                try {
                    download.run();
                } finally {
                    finish(device, connection, closeListener);
                }
            });
        } catch (RejectedExecutionException e) {
            LOGGER.warn("Inosat tacho command {} refused, {} downloads already running", tempId, MAX_THREADS);
            finish(device, connection, closeListener);
        }
    }

    /** Back to the normal protocol. */
    private static void finish(Channel device, UnitConnection connection, ChannelFutureListener closeListener) {
        device.closeFuture().removeListener(closeListener);
        device.attr(DOWNLOAD).set(null);
        connection.finish();
    }

    /**
     * Blocking view of the channel, as a .NET NetworkStream: when the download is slower than the unit, the channel
     * stops reading and the data waits in the socket.
     */
    static final class UnitConnection implements InosatTachoDownload.Unit {

        private static final Object CLOSED = new Object();

        static final int HIGH_WATER_MARK = 64 * 1024;
        static final int LOW_WATER_MARK = 16 * 1024;

        private final Channel channel;
        private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        private byte[] pending = new byte[0];
        private int queued;
        private boolean finished;
        /** Until the download sets its own. */
        private int readTimeout = InosatTachoDownload.UNIT_CONNECTION_TIMEOUT;

        UnitConnection(Channel channel) {
            this.channel = channel;
        }

        synchronized void receive(byte[] data) {
            if (finished) {
                return;
            }
            queue.add(data);
            queued += data.length;
            if (queued > HIGH_WATER_MARK) {
                channel.config().setAutoRead(false);
            }
        }

        private synchronized void taken(byte[] data) {
            queued -= data.length;
            if (queued < LOW_WATER_MARK && !channel.config().isAutoRead()) {
                channel.config().setAutoRead(true);
            }
        }

        void close() {
            queue.add(CLOSED);
        }

        /** The channel goes on without the download, so it must not stay paused. */
        synchronized void finish() {
            finished = true;
            channel.config().setAutoRead(true);
        }

        @Override
        public void setReadTimeout(int timeout) {
            readTimeout = timeout;
        }

        @Override
        public int read(byte[] buffer) throws IOException {
            if (pending.length == 0) {
                Object item = next();
                if (item == CLOSED) {
                    queue.add(CLOSED);
                    return 0;
                }
                pending = (byte[]) item;
                taken(pending);
            }
            // what has already arrived, up to the buffer size
            while (pending.length < buffer.length && queue.peek() instanceof byte[]) {
                byte[] more = (byte[]) queue.poll();
                taken(more);
                byte[] joined = new byte[pending.length + more.length];
                System.arraycopy(pending, 0, joined, 0, pending.length);
                System.arraycopy(more, 0, joined, pending.length, more.length);
                pending = joined;
            }
            int count = Math.min(buffer.length, pending.length);
            System.arraycopy(pending, 0, buffer, 0, count);
            byte[] rest = new byte[pending.length - count];
            System.arraycopy(pending, count, rest, 0, rest.length);
            pending = rest;
            return count;
        }

        private Object next() throws IOException {
            try {
                if (readTimeout <= 0) {
                    return queue.take();
                }
                Object item = queue.poll(readTimeout, TimeUnit.MILLISECONDS);
                if (item == null) {
                    throw new SocketTimeoutException();
                }
                return item;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }

        @Override
        public void write(byte[] bytes) throws IOException {
            if (!channel.isActive()) {
                throw new IOException("Unable to write data to the transport connection: Broken pipe.");
            }
            channel.writeAndFlush(new NetworkMessage(Unpooled.wrappedBuffer(bytes), channel.remoteAddress()));
        }
    }

}
