package org.traccar.handler;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.Before;
import org.junit.Test;
import org.traccar.BaseTest;
import org.traccar.config.Config;
import org.traccar.geocoder.Geocoder;
import org.traccar.model.Position;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class GeocoderHandlerTest extends BaseTest {

    private Geocoder.ReverseGeocoderCallback callback;
    private final List<Object> forwarded = new ArrayList<>();
    private final List<Position> detached = new ArrayList<>();
    private EmbeddedChannel channel;
    private Position position;

    @Before
    public void before() {
        Geocoder geocoder = (latitude, longitude, geocoderCallback) -> {
            callback = geocoderCallback; // answers later, like the real one
            return null;
        };
        channel = new EmbeddedChannel(
                new GeocoderHandler(new Config(), geocoder, null, null, detached::add),
                new ChannelInboundHandlerAdapter() {
                    @Override
                    public void channelRead(ChannelHandlerContext ctx, Object msg) {
                        forwarded.add(msg);
                    }
                });
        position = new Position("test");
        position.setValid(true);
        channel.writeInbound(position);
    }

    @Test
    public void testConnectionOpen() {

        callback.onSuccess("address");

        assertEquals("address", position.getAddress());
        assertEquals(1, forwarded.size());
        assertSame(position, forwarded.get(0));
        assertTrue(detached.isEmpty());

    }

    @Test
    public void testConnectionClosedBeforeTheAnswer() {

        channel.close();
        callback.onSuccess("address");

        assertEquals("address", position.getAddress());
        assertTrue(forwarded.isEmpty());
        assertEquals(1, detached.size());
        assertSame(position, detached.get(0));

    }

    @Test
    public void testConnectionClosedBeforeTheFailure() {

        channel.close();
        callback.onFailure(new RuntimeException("timeout"));

        assertTrue(forwarded.isEmpty());
        assertEquals(1, detached.size());
        assertSame(position, detached.get(0));

    }

}
