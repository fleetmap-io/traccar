/*
 * Copyright 2014 - 2018 Anton Tananaev (anton@traccar.org)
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.BaseDataHandler;
import org.traccar.Context;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.helper.UnitsConverter;
import org.traccar.model.Position;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.traccar.helper.UnitsConverter.kphFromKnots;

@ChannelHandler.Sharable
public class FilterHandler extends BaseDataHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(FilterHandler.class);

    private static final int REPLAY_CACHE_SIZE = 200_000;
    private static final long REPLAY_WINDOW_NANOS = TimeUnit.MINUTES.toNanos(15);

    private final boolean filterReplay;
    private final Map<List<Object>, Long> recentPositions = new LinkedHashMap<>();
    private final boolean filterInvalid;
    private final boolean filterZero;
    private final boolean filterDuplicate;
    private final long filterFuture;
    private final boolean filterApproximate;
    private final int filterAccuracy;
    private final boolean filterStatic;
    private final int filterDistance;
    private final int filterMaxSpeed;
    private final long filterMinPeriod;
    private final long skipLimit;
    private final boolean skipAttributes;

    public FilterHandler(Config config) {
        filterReplay = config.getBoolean(Keys.FILTER_REPLAY);
        filterInvalid = config.getBoolean(Keys.FILTER_INVALID);
        filterZero = config.getBoolean(Keys.FILTER_ZERO);
        filterDuplicate = config.getBoolean(Keys.FILTER_DUPLICATE);
        filterFuture = config.getLong(Keys.FILTER_FUTURE) * 1000;
        filterAccuracy = config.getInteger(Keys.FILTER_ACCURACY);
        filterApproximate = config.getBoolean(Keys.FILTER_APPROXIMATE);
        filterStatic = config.getBoolean(Keys.FILTER_STATIC);
        filterDistance = config.getInteger(Keys.FILTER_DISTANCE);
        filterMaxSpeed = config.getInteger(Keys.FILTER_MAX_SPEED);
        filterMinPeriod = config.getInteger(Keys.FILTER_MIN_PERIOD) * 1000L;
        skipLimit = config.getLong(Keys.FILTER_SKIP_LIMIT) * 1000;
        skipAttributes = config.getBoolean(Keys.FILTER_SKIP_ATTRIBUTES_ENABLE);
    }

    private boolean filterInvalid(Position position) {
        return filterInvalid && (!position.getValid()
           || position.getLatitude() > 90 || position.getLongitude() > 180
           || position.getLatitude() < -90 || position.getLongitude() < -180);
    }

    private boolean filterZero(Position position) {
        return filterZero && position.getLatitude() == 0.0 && position.getLongitude() == 0.0;
    }

    private boolean filterDuplicate(Position position, Position last) {
        if (filterDuplicate && last != null && position.getFixTime().equals(last.getFixTime())) {
            for (String key : position.getAttributes().keySet()) {
                if (!last.getAttributes().containsKey(key)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private boolean filterFuture(Position position) {
        return filterFuture != 0 && position.getFixTime().getTime() > System.currentTimeMillis() + filterFuture;
    }

    private boolean filterAccuracy(Position position) {
        return filterAccuracy != 0 && position.getAccuracy() > filterAccuracy;
    }

    private boolean filterApproximate(Position position) {
        return filterApproximate && position.getBoolean(Position.KEY_APPROXIMATE);
    }

    private boolean filterStatic(Position position) {
        return filterStatic && position.getSpeed() == 0.0;
    }

    private boolean filterDistance(Position position, Position last) {
        if (filterDistance != 0 && last != null) {
            return position.getDouble(Position.KEY_DISTANCE) < filterDistance;
        }
        return false;
    }

    private boolean filterMaxSpeed(Position position, Position last) {
        if (position.getBoolean("ignoreMaxSpeedFilter")) {
            return false;
        }
        if (filterMaxSpeed != 0 && last != null && last.getValid()) {
            double time = position.getFixTime().getTime() - last.getFixTime().getTime();
            double distance = position.getDouble(Position.KEY_DISTANCE);
            if (time >= 1000 && distance > 1000) {
                double speed = UnitsConverter.knotsFromMps(distance / (time / 1000));
                if (speed > filterMaxSpeed) {
                    LOGGER.error(String.format("speed (kph): %.0f, distance (km): %.1f, time (s): %.1f", kphFromKnots(speed), distance/1000, time/1000));
                    return true;
                }
            }
            if (position.getSpeed() > filterMaxSpeed) {
                LOGGER.error(String.format("position speed (knots): %.0f", position.getSpeed()));
                return true;
            }
        }
        return false;
    }

    private boolean filterMinPeriod(Position position, Position last) {
        if (filterMinPeriod != 0 && last != null) {
            long time = position.getFixTime().getTime() - last.getFixTime().getTime();
            return time > 0 && time < filterMinPeriod;
        }
        return false;
    }

    private boolean insideLimit(Position position, Position last) {
        if (skipLimit != 0 && last != null) {
            return (position.getServerTime().getTime() - last.getServerTime().getTime()) <= skipLimit;
        }
        return true;
    }

    private boolean noSkippedAttributes(Position position) {
        if (skipAttributes) {
            String attributesString = Context.getIdentityManager().lookupAttributeString(
                    position.getDeviceId(), "filter.skipAttributes", "", false, true);
            for (String attribute : attributesString.split("[ ,]")) {
                if (position.getAttributes().containsKey(attribute)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean filter(Position position) {

        StringBuilder filterType = new StringBuilder();

        Position last = null;
        if (Context.getIdentityManager() != null) {
            last = Context.getIdentityManager().getLastPosition(position.getDeviceId());
        }

        if (filterInvalid(position)) {
            filterType.append("Invalid ");
        }
        if (filterZero(position)) {
            filterType.append("Zero ");
        }
        if (filterDuplicate(position, last) && insideLimit(position, last) && noSkippedAttributes(position)) {
            filterType.append("Duplicate ");
        }
        if (filterFuture(position)) {
            filterType.append("Future ");
        }
        if (filterAccuracy(position)) {
            filterType.append("Accuracy ");
        }
        if (filterApproximate(position)) {
            filterType.append("Approximate ");
        }
        if (filterStatic(position) && insideLimit(position, last) && noSkippedAttributes(position)) {
            filterType.append("Static ");
        }
        if (filterDistance(position, last) && insideLimit(position, last) && noSkippedAttributes(position)) {
            filterType.append("Distance ");
        }
        if (filterMaxSpeed(position, last)) {
            filterType.append("MaxSpeed ");
        }
        if (filterMinPeriod(position, last)) {
            filterType.append("MinPeriod ");
        }

        if (filterType.length() > 0) {
            LOGGER.error("deviceId: {}, filter: {}, fixTime: {}", position.getDeviceId(), filterType, position.getFixTime());
            return true;
        }

        return false;
    }

    private boolean filterReplay(Position position) {
        String raw = position.getString(Position.KEY_ORIGINAL);
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        // Keep the original payload in the key: a decoded match alone is insufficient.
        Map<String, Object> attributes = new HashMap<>(position.getAttributes());
        // DistanceHandler calculates these from the previous position, which can change between replays.
        attributes.remove(Position.KEY_DISTANCE);
        attributes.remove(Position.KEY_TOTAL_DISTANCE);
        List<Object> key = Arrays.asList(position.getDeviceId(), position.getProtocol(),
                position.getFixTime(), position.getDeviceTime(), position.getValid(), position.getOutdated(),
                position.getLatitude(), position.getLongitude(), position.getAltitude(),
                position.getSpeed(), position.getCourse(), position.getAccuracy(), position.getAddress(),
                position.getNetwork(), attributes);
        synchronized (recentPositions) {
            long now = System.nanoTime();
            var entries = recentPositions.entrySet().iterator();
            while (entries.hasNext()) {
                var oldest = entries.next();
                if (now - oldest.getValue() < REPLAY_WINDOW_NANOS) {
                    break;
                }
                entries.remove();
            }
            if (recentPositions.containsKey(key)) {
                return true;
            }
            if (recentPositions.size() >= REPLAY_CACHE_SIZE) {
                var keys = recentPositions.keySet().iterator();
                keys.next();
                keys.remove();
            }
            recentPositions.put(key, now);
            return false;
        }
    }

    @Override
    protected Position handlePosition(Position position) {
        if (filter(position) || filterReplay && filterReplay(position)) {
            return null;
        }
        return position;
    }

}
