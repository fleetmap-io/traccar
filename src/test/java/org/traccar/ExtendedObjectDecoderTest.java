package org.traccar;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.Test;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.model.Position;

import java.net.SocketAddress;
import java.util.Arrays;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExtendedObjectDecoderTest extends BaseTest {

    @Test
    public void testDuplicateBatch() {
        Config config = Context.getConfig();
        boolean previous = config.getBoolean(Keys.FILTER_DUPLICATE);
        config.setString(Keys.FILTER_DUPLICATE, "true");
        EmbeddedChannel channel = new EmbeddedChannel(new ExtendedObjectDecoder() {
            @Override
            protected Object decode(Channel channel, SocketAddress remoteAddress, Object message) {
                Position first = new Position("duplicate-batch-test");
                Position second = new Position("duplicate-batch-test");
                first.setDeviceId(1);
                second.setDeviceId(1);
                return Arrays.asList(first, second);
            }
        });
        try {
            assertTrue(channel.writeInbound(new NetworkMessage(Unpooled.wrappedBuffer(new byte[]{1}), null)));
            assertTrue(channel.readInbound() instanceof Position);
            assertTrue(channel.readInbound() instanceof Position);
            assertFalse(channel.writeInbound(new NetworkMessage(Unpooled.wrappedBuffer(new byte[]{1}), null)));
            assertTrue(channel.writeInbound(new NetworkMessage(Unpooled.wrappedBuffer(new byte[]{2}), null)));
            assertTrue(channel.readInbound() instanceof Position);
            assertTrue(channel.readInbound() instanceof Position);
        } finally {
            channel.finishAndReleaseAll();
            config.setString(Keys.FILTER_DUPLICATE, Boolean.toString(previous));
        }
    }

}
