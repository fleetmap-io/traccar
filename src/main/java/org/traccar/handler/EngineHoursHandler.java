/*
 * Copyright 2018 - 2019 Anton Tananaev (anton@traccar.org)
 * Copyright 2018 Andrey Kunitsyn (andrey@traccar.org)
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

import java.util.Collection;
import java.util.Collections;

import io.netty.channel.ChannelHandler;
import org.traccar.BaseDataHandler;
import org.traccar.config.Config;
import org.traccar.database.AttributesManager;
import org.traccar.database.IdentityManager;
import org.traccar.model.Attribute;
import org.traccar.model.Position;

@ChannelHandler.Sharable
public class EngineHoursHandler extends BaseDataHandler {

    private final IdentityManager identityManager;
    private final AttributesManager attributesManager;
    private final ComputedAttributesHandler computedAttributesHandler;
    private final double speedThreshold;

    public EngineHoursHandler(Config config, IdentityManager identityManager) {
        this(config, identityManager, null, null);
    }

    public EngineHoursHandler(
            Config config, IdentityManager identityManager,
            AttributesManager attributesManager, ComputedAttributesHandler computedAttributesHandler) {
        this.identityManager = identityManager;
        this.attributesManager = attributesManager;
        this.computedAttributesHandler = computedAttributesHandler;
        speedThreshold = config.getDouble("event.motion.speedThreshold", 0.01);
    }

    protected Collection<Attribute> getDeviceAttributes(long deviceId) {
        if (attributesManager != null) {
            return attributesManager.getItems(attributesManager.getAllDeviceItems(deviceId));
        }
        return Collections.emptyList();
    }

    @SuppressWarnings("deprecation")
    private boolean getIgnition(Position position) {
        boolean ignition = position.getBoolean(Position.KEY_IGNITION);
        if (computedAttributesHandler != null) {
            for (Attribute attribute : getDeviceAttributes(position.getDeviceId())) {
                if (Position.KEY_IGNITION.equals(attribute.getAttribute())) {
                    try {
                        Object result = computedAttributesHandler.computeAttribute(attribute, position);
                        if (result instanceof Boolean) {
                            ignition = (Boolean) result;
                        }
                    } catch (RuntimeException error) {
                        // Logged and throttled by ComputedAttributesHandler later in the pipeline
                    }
                }
            }
        }
        return ignition;
    }

    @Override
    protected Position handlePosition(Position position) {
        if (!position.getAttributes().containsKey(Position.KEY_HOURS)) {
            Position last = identityManager.getLastPosition(position.getDeviceId());
            if (last != null) {
                long hours = last.getLong(Position.KEY_HOURS);
                long idleTime = last.getLong(Position.KEY_IDLE_TIME);
                long tripTime = last.getLong(Position.KEY_TRIP_TIME);
                double tripDistance = last.getDouble(Position.KEY_TRIP_DISTANCE);
                long stopTime = last.getLong(Position.KEY_STOP_TIME);
                long diff = position.getFixTime().getTime() - last.getFixTime().getTime();
                boolean lastIgnition = last.getBoolean(Position.KEY_IGNITION);
                boolean ignition = getIgnition(position);
                if (lastIgnition && ignition) {
                    if (diff > 0 && diff < 5 * 60 * 1000) {
                        hours += diff;
                        tripTime += diff;
                    }
                    tripDistance += position.getDouble(Position.KEY_DISTANCE);
                    if (position.getSpeed() < speedThreshold && diff > 0) {
                        idleTime += diff;
                    } else {
                        idleTime = 0;
                    }
                } else {
                    idleTime = 0;
                    tripTime = 0;
                    tripDistance = 0;
                    if (diff > 0 && !lastIgnition && !ignition) {
                        stopTime += diff;
                        position.set(Position.KEY_STOP_TIME, stopTime);
                    }
                }
                if (hours != 0) {
                    position.set(Position.KEY_HOURS, hours);
                }
                position.set(Position.KEY_IDLE_TIME, idleTime);
                position.set(Position.KEY_TRIP_TIME, tripTime);
                position.set(Position.KEY_TRIP_DISTANCE, tripDistance);
            }
        }
        return position;
    }

}
