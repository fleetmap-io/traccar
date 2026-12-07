/*
 * Copyright 2015 - 2018 Anton Tananaev (anton@traccar.org)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.traccar;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.util.ReferenceCountUtil;
import org.traccar.config.Keys;
import org.traccar.helper.DataConverter;
import org.traccar.model.Position;

import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public abstract class ExtendedObjectDecoder extends ChannelInboundHandlerAdapter {

    private static final int DUPLICATE_CACHE_SIZE = 200_000;
    private static final long DUPLICATE_WINDOW_NANOS = TimeUnit.MINUTES.toNanos(15);
    private static final Map<List<Object>, Long> RECENT_MESSAGES = new LinkedHashMap<>();

    private static byte[] originalBytes(Object message) {
        if (message instanceof ByteBuf) {
            ByteBuf buffer = (ByteBuf) message;
            return ByteBufUtil.getBytes(buffer, 0, buffer.writerIndex(), false);
        } else if (message instanceof String) {
            return ((String) message).getBytes(StandardCharsets.US_ASCII);
        }
        return null;
    }

    static boolean isDuplicate(Position position, byte[] raw) {
        if (raw == null || raw.length == 0) {
            return false;
        }
        ByteBuffer fingerprint;
        try {
            fingerprint = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        // Some frames, including Teltonika TCP AVL, carry no device identity.
        List<Object> key = Arrays.asList(position.getProtocol(), position.getDeviceId(), fingerprint);
        synchronized (RECENT_MESSAGES) {
            long now = System.nanoTime();
            var entries = RECENT_MESSAGES.entrySet().iterator();
            while (entries.hasNext()) {
                if (now - entries.next().getValue() < DUPLICATE_WINDOW_NANOS) {
                    break;
                }
                entries.remove();
            }
            if (RECENT_MESSAGES.containsKey(key)) {
                return true;
            }
            if (RECENT_MESSAGES.size() >= DUPLICATE_CACHE_SIZE) {
                var keys = RECENT_MESSAGES.keySet().iterator();
                keys.next();
                keys.remove();
            }
            RECENT_MESSAGES.put(key, now);
            return false;
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        NetworkMessage networkMessage = (NetworkMessage) msg;
        Object originalMessage = networkMessage.getMessage();
        try {
            Object decodedMessage = decode(ctx.channel(), networkMessage.getRemoteAddress(), originalMessage);
            onMessageEvent(ctx.channel(), networkMessage.getRemoteAddress(), originalMessage, decodedMessage);
            boolean dataMessage = decodedMessage != null;
            if (decodedMessage == null) {
                decodedMessage = handleEmptyMessage(ctx.channel(), networkMessage.getRemoteAddress(), originalMessage);
            }
            if (decodedMessage != null) {
                Collection<?> messages = decodedMessage instanceof Collection
                        ? (Collection<?>) decodedMessage : Collections.singletonList(decodedMessage);
                boolean saveOriginal = Context.getConfig().getBoolean("database.saveOriginal");
                boolean filterDuplicate = dataMessage && Context.getConfig().getBoolean(Keys.FILTER_DUPLICATE);
                byte[] raw = saveOriginal || filterDuplicate ? originalBytes(originalMessage) : null;
                Position first = null;
                boolean singleDevice = !messages.isEmpty();
                for (Object message : messages) {
                    if (!(message instanceof Position)) {
                        singleDevice = false;
                        break;
                    }
                    Position position = (Position) message;
                    if (first == null) {
                        first = position;
                    } else if (first.getDeviceId() != position.getDeviceId()
                            || !Objects.equals(first.getProtocol(), position.getProtocol())) {
                        singleDevice = false;
                        break;
                    }
                }
                if (filterDuplicate && singleDevice && isDuplicate(first, raw)) {
                    return;
                }
                String original = saveOriginal && raw != null ? DataConverter.printHex(raw) : null;
                for (Object message : messages) {
                    if (original != null && message instanceof Position) {
                        ((Position) message).set(Position.KEY_ORIGINAL, original);
                    }
                    ctx.fireChannelRead(message);
                }
            }
        } finally {
            ReferenceCountUtil.release(originalMessage);
        }
    }

    protected void onMessageEvent(
            Channel channel, SocketAddress remoteAddress, Object originalMessage, Object decodedMessage) {
    }

    protected Object handleEmptyMessage(Channel channel, SocketAddress remoteAddress, Object msg) {
        return null;
    }

    protected abstract Object decode(Channel channel, SocketAddress remoteAddress, Object msg) throws Exception;

}
