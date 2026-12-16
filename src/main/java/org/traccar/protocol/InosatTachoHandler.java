package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.timeout.IdleStateEvent;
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
 * One thread per connection, as the TachoServer: the download waits for the unit, the card reader and the database.
 * The network side only queues what it receives.
 */
public class InosatTachoHandler extends ChannelInboundHandlerAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(InosatTachoHandler.class);

    /** The downloads at the same time are less than 10; above this the connection is refused. */
    private static final int MAX_THREADS = 100;

    private static final ExecutorService EXECUTOR = new ThreadPoolExecutor(
            0, MAX_THREADS, 60, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
                Thread thread = new Thread(r, "inosat-tacho");
                thread.setDaemon(true);
                return thread;
            });

    private UnitConnection connection;

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        super.channelActive(ctx);
        InosatTachoServer server = InosatTachoServer.getInstance();
        Channel channel = ctx.channel();
        if (server == null) {
            LOGGER.warn("Inosat tacho connection refused, tacho is off");
            channel.close();
            return;
        }
        UnitConnection unit = new UnitConnection(channel);
        connection = unit;
        try {
            EXECUTOR.execute(() -> {
                try {
                    new InosatTachoDownload(unit, server.getClient(), server).run();
                } finally {
                    channel.close();
                }
            });
        } catch (RejectedExecutionException e) {
            LOGGER.warn("Inosat tacho connection refused, {} already open", MAX_THREADS);
            channel.close();
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        try {
            if (connection != null) {
                connection.receive(ByteBufUtil.getBytes((ByteBuf) msg));
            }
        } finally {
            ReferenceCountUtil.release(msg);
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        if (connection != null) {
            connection.close();
        }
        super.channelInactive(ctx);
    }

    /** No server.timeout here: a download waits for the unit as long as its own read timeout says. */
    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
        if (!(evt instanceof IdleStateEvent)) {
            super.userEventTriggered(ctx, evt);
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        if (connection != null) {
            connection.fail(cause);
        }
        ctx.close();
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
        /** Until the download sets its own: the tunnel sends the first message as soon as it connects. */
        private int readTimeout = InosatTachoDownload.UNIT_CONNECTION_TIMEOUT;

        UnitConnection(Channel channel) {
            this.channel = channel;
        }

        synchronized void receive(byte[] data) {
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

        void fail(Throwable cause) {
            queue.add(cause);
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
                if (item instanceof Throwable) {
                    queue.add(CLOSED);
                    throw new IOException(
                            "Unable to read data from the transport connection: " + reason((Throwable) item));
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

        private static String reason(Throwable cause) {
            String message = String.valueOf(cause.getMessage());
            return message.contains("reset") ? "Connection reset by peer." : message;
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
