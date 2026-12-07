package org.traccar;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import org.junit.Test;
import org.traccar.model.Position;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

public class DetachedPipelineTest {

    @Test
    public void testHandlersRunInOrder() {

        List<Object> received = new ArrayList<>();
        ChannelHandler first = new BaseDataHandler() {
            @Override
            protected Position handlePosition(Position position) {
                position.set("first", true);
                return position;
            }
        };
        ChannelHandler last = new ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(ChannelHandlerContext ctx, Object msg) {
                received.add(msg);
            }
        };
        Position position = new Position("test");

        DetachedPipeline.run(Arrays.asList(first, last), position);

        assertEquals(1, received.size());
        assertSame(position, received.get(0));
        assertEquals(true, position.getAttributes().get("first"));

    }

    @Test
    public void testHandlerErrorIsThrown() {

        ChannelHandler broken = new ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(ChannelHandlerContext ctx, Object msg) {
                throw new IllegalStateException("broken");
            }
        };

        try {
            DetachedPipeline.run(Arrays.asList(broken), new Position("test"));
            fail("expected the handler error");
        } catch (IllegalStateException e) {
            assertEquals("broken", e.getMessage());
        }

    }

}
