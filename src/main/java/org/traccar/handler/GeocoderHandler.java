/*
 * Copyright 2012 - 2019 Anton Tananaev (anton@traccar.org)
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
package org.traccar.handler;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.DetachedPipeline;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.database.IdentityManager;
import org.traccar.database.StatisticsManager;
import org.traccar.geocoder.Geocoder;
import org.traccar.model.Position;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

@ChannelHandler.Sharable
public class GeocoderHandler extends ChannelInboundHandlerAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(GeocoderHandler.class);

    private final Semaphore permits;
    private final AtomicLong skipped = new AtomicLong();
    private final Geocoder geocoder;
    private final IdentityManager identityManager;
    private final StatisticsManager statisticsManager;
    private final boolean ignorePositions;
    private final boolean processInvalidPositions;
    private final int geocoderReuseDistance;
    private final Consumer<Position> detached;

    public GeocoderHandler(
            Config config, Geocoder geocoder, IdentityManager identityManager, StatisticsManager statisticsManager) {
        this(config, geocoder, identityManager, statisticsManager, DetachedPipeline::process);
    }

    GeocoderHandler(
            Config config, Geocoder geocoder, IdentityManager identityManager, StatisticsManager statisticsManager,
            Consumer<Position> detached) {
        permits = new Semaphore(Math.max(1, config.getInteger(Keys.GEOCODER_MAX_CONCURRENT, 128)));
        this.detached = detached;
        this.geocoder = geocoder;
        this.identityManager = identityManager;
        this.statisticsManager = statisticsManager;
        ignorePositions = Context.getConfig().getBoolean(Keys.GEOCODER_IGNORE_POSITIONS);
        processInvalidPositions = config.getBoolean(Keys.GEOCODER_PROCESS_INVALID_POSITIONS);
        geocoderReuseDistance = config.getInteger(Keys.GEOCODER_REUSE_DISTANCE, 0);
    }

    @Override
    public void channelRead(final ChannelHandlerContext ctx, Object message) {
        if (message instanceof Position && !ignorePositions) {
            final Position position = (Position) message;
            if (position.getAttributes().containsKey("address")) {
                position.setAddress(position.getAttributes().get("address").toString());
                ctx.fireChannelRead(position);
                return;
            }
            if (processInvalidPositions || position.getValid()) {
                if (geocoderReuseDistance != 0) {
                    Position lastPosition = identityManager.getLastPosition(position.getDeviceId());
                    if (lastPosition != null && lastPosition.getAddress() != null
                            && !lastPosition.getAddress().replace(",", "").isBlank()
                            && position.getDouble(Position.KEY_DISTANCE) <= geocoderReuseDistance) {
                        if (statisticsManager != null) {
                            statisticsManager.registerGeocoderAddressReuse();
                        }
                        position.setAddress(lastPosition.getAddress());
                        ctx.fireChannelRead(position);
                        return;
                    }
                }

                // Never block a Netty event loop or accumulate a queue of pending positions.
                if (!permits.tryAcquire()) {
                    long count = skipped.incrementAndGet();
                    if (count == 1 || count % 10000 == 0) {
                        LOGGER.error("Geocoder capacity reached, positions forwarded without lookup: {}", count);
                    }
                    ctx.fireChannelRead(position);
                    return;
                }
                final long geocodingStart = System.nanoTime();
                AtomicBoolean finished = new AtomicBoolean();
                Geocoder.ReverseGeocoderCallback callback = new Geocoder.ReverseGeocoderCallback() {
                    @Override
                    public void onSuccess(String address) {
                        if (!finished.compareAndSet(false, true)) {
                            return;
                        }
                        permits.release();
                        long geocodingTime = (System.nanoTime() - geocodingStart) / 1_000_000;
                        position.setAddress(address);
                        forward(ctx, position, geocodingTime);
                    }

                    @Override
                    public void onFailure(Throwable e) {
                        if (!finished.compareAndSet(false, true)) {
                            return;
                        }
                        permits.release();
                        long geocodingTime = (System.nanoTime() - geocodingStart) / 1_000_000;
                        LOGGER.warn("Geocoding failed after {} ms: {}", geocodingTime, e.toString());
                        forward(ctx, position, geocodingTime);
                        if (position.getAttributes().containsKey("source")
                                && position.getAttributes().get("source").equals("import")) {
                            LOGGER.warn("onFailure {} {} {}",
                                    this.getClass(), position.getDeviceId(), position.getFixTime());
                        }
                    }
                };
                try {
                    if (statisticsManager != null) {
                        statisticsManager.registerGeocoderRequest();
                    }
                    geocoder.getAddress(position.getLatitude(), position.getLongitude(), callback);
                } catch (RuntimeException error) {
                    if (finished.get()) {
                        throw error;
                    }
                    callback.onFailure(error);
                }
            } else {
                ctx.fireChannelRead(position);
            }
        } else {
            ctx.fireChannelRead(message);
        }
    }

    /**
     * Sends the geocoded position on. The geocoder answers on another thread, and by then the connection may be
     * closed and its handlers removed; the position is then finished outside the connection, not dropped.
     */
    private void forward(ChannelHandlerContext ctx, Position position, long geocodingTime) {
        if (ctx.executor().inEventLoop()) {
            forwardInEventLoop(ctx, position, geocodingTime);
        } else {
            // decided in the event loop, where the handlers cannot be removed in between
            ctx.executor().execute(() -> forwardInEventLoop(ctx, position, geocodingTime));
        }
    }

    private void forwardInEventLoop(ChannelHandlerContext ctx, Position position, long geocodingTime) {
        if (ctx.isRemoved()) {
            // ERROR so it shows with logger.level=severe (WARN is filtered out).
            LOGGER.error("empty pipeline on {} {} {} ms: {}",
                    position.getProtocol(), position.getDeviceId(), position.getFixTime(), geocodingTime);
            detached.accept(position);
        } else {
            ctx.fireChannelRead(position);
        }
    }

}
