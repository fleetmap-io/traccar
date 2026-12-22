/*
 * Copyright 2017 - 2019 Anton Tananaev (anton@traccar.org)
 * Copyright 2017 Andrey Kunitsyn (andrey@traccar.org)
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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.netty.channel.ChannelHandler;
import org.apache.commons.jexl2.JexlEngine;
import org.apache.commons.jexl2.JexlException;
import org.apache.commons.jexl2.MapContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.BaseDataHandler;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.database.AttributesManager;
import org.traccar.database.IdentityManager;
import org.traccar.model.Attribute;
import org.traccar.model.Device;
import org.traccar.model.Position;

@ChannelHandler.Sharable
public class ComputedAttributesHandler extends BaseDataHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ComputedAttributesHandler.class);

    private static final long ERROR_LOG_INTERVAL = 3_600_000;

    private final IdentityManager identityManager;
    private final AttributesManager attributesManager;

    private final JexlEngine engine;

    private final boolean includeDeviceAttributes;

    /** Per device and attribute: when its error was last logged and how many were skipped since. */
    private final Map<String, long[]> errorLog = new ConcurrentHashMap<>();

    /** Per device and attribute ("deviceId:attributeId"): the attribute has computed a value at least once. */
    private final Set<String> computedOnce = ConcurrentHashMap.newKeySet();

    public ComputedAttributesHandler(
            Config config, IdentityManager identityManager, AttributesManager attributesManager) {
        this.identityManager = identityManager;
        this.attributesManager = attributesManager;
        engine = new JexlEngine();
        engine.setStrict(true);
        engine.setFunctions(Collections.singletonMap("math", Math.class));
        includeDeviceAttributes = config.getBoolean(Keys.PROCESSING_COMPUTED_ATTRIBUTES_DEVICE_ATTRIBUTES);
    }

    private MapContext prepareContext(Position position) {
        MapContext result = new MapContext();
        if (includeDeviceAttributes) {
            Device device = identityManager.getById(position.getDeviceId());
            if (device != null) {
                for (Object key : device.getAttributes().keySet()) {
                    result.set((String) key, device.getAttributes().get(key));
                }
            }
        }
        Set<Method> methods = new HashSet<>(Arrays.asList(position.getClass().getMethods()));
        methods.removeAll(Arrays.asList(Object.class.getMethods()));
        for (Method method : methods) {
            if (method.getName().startsWith("get") && method.getParameterTypes().length == 0) {
                String name = Character.toLowerCase(method.getName().charAt(3)) + method.getName().substring(4);

                try {
                    if (!method.getReturnType().equals(Map.class)) {
                        result.set(name, method.invoke(position));
                    } else {
                        for (Object key : ((Map) method.invoke(position)).keySet()) {
                            result.set((String) key, ((Map) method.invoke(position)).get(key));
                        }
                    }
                } catch (IllegalAccessException | InvocationTargetException error) {
                    LOGGER.warn("Attribute reflection error", error);
                }
            }
        }
        return result;
    }

    /**
     * @deprecated logic needs to be extracted to be used in API resource
     */
    @Deprecated
    public Object computeAttribute(Attribute attribute, Position position) throws JexlException {
        return engine.createExpression(attribute.getExpression()).evaluate(prepareContext(position));
    }

    @Override
    protected Position handlePosition(Position position) {
        applyAttributes(attributesManager.getItems(
                attributesManager.getAllDeviceItems(position.getDeviceId())), position);
        return position;
    }

    /** Computes the attributes in order; one that fails is left out, the others and the position go on. */
    void applyAttributes(Collection<Attribute> attributes, Position position) {
        for (Attribute attribute : attributes) {
            if (attribute.getAttribute() != null) {
                try {
                    Object result = computeAttribute(attribute, position);
                    String computedKey = position.getDeviceId() + ":" + attribute.getId();
                    if (result == null) {
                        keepLastComputedValue(attribute, position, computedKey);
                    } else {
                        computedOnce.add(computedKey);
                        switch (attribute.getType()) {
                            case "number":
                                Number numberValue = (Number) result;
                                position.getAttributes().put(attribute.getAttribute(), numberValue);
                                break;
                            case "boolean":
                                Boolean booleanValue = (Boolean) result;
                                position.getAttributes().put(attribute.getAttribute(), booleanValue);
                                break;
                            default:
                                position.getAttributes().put(attribute.getAttribute(), result.toString());
                        }
                    }
                } catch (RuntimeException error) {
                    // JexlException, but also e.g. NumberFormatException comparing a number with a non numeric
                    // device attribute ("true", "26,20") or ClassCastException on the result: before, those left
                    // the pipeline and the position was lost
                    logError(position.getDeviceId(), attribute, error);
                }
            }
        }
    }

    /**
     * A number attribute that overrides a key the decoder also sets (e.g. fuelUsed = io107 * 0.1 on Teltonika, where
     * the decoder sets fuelUsed from IO83) returns null when the packet lacks its input. The decoder's value then
     * stayed, so the key switched to another counter for those positions and back (ticket #434: +808 L, -808 L).
     * For keys in processing.copyAttributes, once the attribute has computed a value on this device, the last
     * position's value is kept instead, as if the decoder had not sent the key. Before the first value since
     * startup, or without a last position, the decoder's value stays as before.
     */
    private void keepLastComputedValue(Attribute attribute, Position position, String computedKey) {
        String key = attribute.getAttribute();
        if (identityManager == null || !"number".equals(attribute.getType())
                || !position.getAttributes().containsKey(key) || !computedOnce.contains(computedKey)) {
            return;
        }
        String copyAttributes = identityManager.lookupAttributeString(
                position.getDeviceId(), "processing.copyAttributes", "", false, true);
        if (!Arrays.asList(copyAttributes.split("[ ,]")).contains(key)) {
            return;
        }
        Position last = identityManager.getLastPosition(position.getDeviceId());
        if (last != null && last.getAttributes().containsKey(key)
                && (position.getFixTime() == null || last.getFixTime() == null
                || !position.getFixTime().before(last.getFixTime()))) {
            position.getAttributes().put(key, last.getAttributes().get(key));
        }
    }

    /**
     * The same attribute usually fails on every position of a device (e.g. a strict expression using a value the
     * device never sends), so each device and attribute is logged at most once per interval, with the count.
     */
    private void logError(long deviceId, Attribute attribute, RuntimeException error) {
        Long skipped = countOrLog(deviceId + ":" + attribute.getId(), System.currentTimeMillis());
        if (skipped != null) {
            String message = error instanceof JexlException ? error.getMessage() : error.toString();
            LOGGER.error("Attribute computation error on deviceId {} attribute {} ({} more in the last hour): {}",
                    deviceId, attribute.getId(), skipped, message);
        }
    }

    /** Null when this error is not to be logged now, else how many were skipped since it was last logged. */
    Long countOrLog(String key, long now) {
        long[] entry = errorLog.computeIfAbsent(key, k -> new long[] {Long.MIN_VALUE, 0});
        synchronized (entry) {
            if (entry[0] != Long.MIN_VALUE && now - entry[0] < ERROR_LOG_INTERVAL) {
                entry[1]++;
                return null;
            }
            long skipped = entry[1];
            entry[0] = now;
            entry[1] = 0;
            return skipped;
        }
    }

}
