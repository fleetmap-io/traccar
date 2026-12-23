package org.traccar.handler;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.Before;
import org.junit.Test;
import org.traccar.BaseTest;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.database.IdentityManager;
import org.traccar.database.StatisticsManager;
import org.traccar.geocoder.Geocoder;
import org.traccar.model.Position;

import java.lang.reflect.Proxy;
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
    public void testCapacityAcrossChannelsAndLateCallback() {
        Config config = new Config();
        config.setString(Keys.GEOCODER_MAX_CONCURRENT, "1");
        List<Geocoder.ReverseGeocoderCallback> pending = new ArrayList<>();
        GeocoderHandler handler = new GeocoderHandler(config, (lat, lon, cb) -> {
            pending.add(cb);
            return null;
        }, null, null, detached::add);
        EmbeddedChannel first = new EmbeddedChannel(handler);
        EmbeddedChannel second = new EmbeddedChannel(handler);
        Position other = new Position("test");
        other.setValid(true);
        first.writeInbound(position);
        second.writeInbound(other);
        assertSame(other, second.readInbound());
        assertEquals(1, pending.size());
        pending.get(0).onFailure(new RuntimeException("timeout"));
        assertSame(position, first.readInbound());
        second.writeInbound(other);
        pending.get(0).onSuccess("late");
        first.writeInbound(position);
        assertSame(position, first.readInbound());
        assertEquals(2, pending.size());
        pending.get(1).onSuccess("ok");
        assertSame(other, second.readInbound());
        assertEquals("ok", other.getAddress());
        assertTrue(first.inboundMessages().isEmpty());
        first.finishAndReleaseAll();
        second.finishAndReleaseAll();
    }

    @Test
    public void testSubmissionFailureReleasesCapacity() {
        Config config = new Config();
        config.setString(Keys.GEOCODER_MAX_CONCURRENT, "1");
        List<Double> attempts = new ArrayList<>();
        EmbeddedChannel testChannel = new EmbeddedChannel(new GeocoderHandler(config, (lat, lon, cb) -> {
            attempts.add(lat);
            throw new IllegalStateException("submission failed");
        }, null, null, detached::add));
        testChannel.writeInbound(position, position);
        assertEquals(2, attempts.size());
        assertSame(position, testChannel.readInbound());
        assertSame(position, testChannel.readInbound());
        testChannel.finishAndReleaseAll();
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

    @Test
    public void testPreviousAddressReuseIsCountedSeparately() {
        Config config = new Config();
        config.setString("geocoder.reuseDistance", "25");
        Position previous = new Position("test");
        previous.setAddress("Previous address");
        IdentityManager identityManager = (IdentityManager) Proxy.newProxyInstance(
                IdentityManager.class.getClassLoader(), new Class<?>[] {IdentityManager.class},
                (proxy, method, args) -> previous);
        StatisticsManager statistics = new StatisticsManager(new Config(), null, null, null);
        Geocoder geocoder = (latitude, longitude, geocoderCallback) -> {
            throw new AssertionError("Reused addresses must not invoke the geocoder");
        };
        EmbeddedChannel reuseChannel = new EmbeddedChannel(
                new GeocoderHandler(config, geocoder, identityManager, statistics, detached::add));
        Position next = new Position("test");
        next.setValid(true);
        next.set(Position.KEY_DISTANCE, 10.0);
        reuseChannel.writeInbound(next);
        assertEquals("Previous address", next.getAddress());
        assertEquals(1, statistics.getGeocoderAddressReuses());
        assertEquals(0, statistics.getGeocoderCacheHits());
        assertEquals(0, statistics.getGeocoderProviderRequests());
        reuseChannel.finishAndReleaseAll();
    }

}
