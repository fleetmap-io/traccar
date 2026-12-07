package org.traccar;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.model.Position;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Finishes the processing of a position whose connection closed while it was being geocoded.
 *
 * When a connection closes Netty removes the handlers from its pipeline, so a position that comes back from the
 * geocoder after that has nowhere to go and used to be lost. Here it goes through the same handlers that come
 * after the geocoder, on a channel of its own that is not connected to anything.
 */
public final class DetachedPipeline {

    private static final Logger LOGGER = LoggerFactory.getLogger(DetachedPipeline.class);

    /** The handlers can block (forwarding, events), so they do not run on the geocoder threads. */
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "detached-pipeline");
        thread.setDaemon(true);
        return thread;
    });

    private DetachedPipeline() {
    }

    public static void process(Position position) {
        EXECUTOR.execute(() -> {
            try {
                List<ChannelHandler> handlers = new ArrayList<>(BasePipelineFactory.getHandlersAfterGeocoder());
                MainEventHandler mainEventHandler = new MainEventHandler();
                // only the read: its connect and disconnect handling is for real connections
                handlers.add(new ChannelInboundHandlerAdapter() {
                    @Override
                    public void channelRead(ChannelHandlerContext ctx, Object msg) {
                        mainEventHandler.channelRead(ctx, msg);
                    }
                });
                run(handlers, position);
            } catch (RuntimeException e) {
                LOGGER.error("detached pipeline failed on {} {} {}",
                        position.getProtocol(), position.getDeviceId(), position.getFixTime(), e);
            }
        });
    }

    /** Sends the message through the handlers; an exception thrown by one of them is thrown here. */
    static void run(List<ChannelHandler> handlers, Object message) {
        EmbeddedChannel channel = new EmbeddedChannel(handlers.toArray(new ChannelHandler[0]));
        try {
            channel.writeInbound(message);
        } finally {
            channel.finishAndReleaseAll();
        }
    }

}
