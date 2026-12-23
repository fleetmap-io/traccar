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
package org.traccar.geocoder;

import org.glassfish.jersey.client.ClientProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.Context;
import org.traccar.database.StatisticsManager;

import javax.json.JsonObject;
import javax.ws.rs.ClientErrorException;
import javax.ws.rs.client.Invocation;
import javax.ws.rs.client.InvocationCallback;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public abstract class JsonGeocoder implements Geocoder {

    private static final Logger LOGGER = LoggerFactory.getLogger(JsonGeocoder.class);

    private final String url;
    private final AddressFormat addressFormat;
    private final Supplier<StatisticsManager> statisticsManager;

    private Map<Map.Entry<Double, Double>, String> cache;

    public JsonGeocoder(String url, final int cacheSize, AddressFormat addressFormat) {
        this(url, cacheSize, addressFormat, Geocoder::getStatisticsManager);
    }

    JsonGeocoder(
            String url, final int cacheSize, AddressFormat addressFormat,
            Supplier<StatisticsManager> statisticsManager) {
        this.url = url;
        this.addressFormat = addressFormat;
        this.statisticsManager = statisticsManager;
        if (cacheSize > 0) {
            this.cache = Collections.synchronizedMap(new LinkedHashMap<Map.Entry<Double, Double>, String>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry eldest) {
                    return size() > cacheSize;
                }
            });
        }
    }

    protected String readValue(JsonObject object, String key) {
        if (object.containsKey(key) && !object.isNull(key)) {
            return object.getString(key);
        }
        return null;
    }

    private String handleResponse(
            double latitude, double longitude, JsonObject json, ReverseGeocoderCallback callback,
            StatisticsManager statistics, boolean primary) {

        Address address;
        String formattedAddress;
        try {
            address = parseAddress(json);
            formattedAddress = address != null ? addressFormat.format(address) : null;
        } catch (RuntimeException error) {
            registerFailure(statistics, primary);
            if (callback != null) {
                callback.onFailure(error);
                return null;
            }
            throw error;
        }
        if (!Geocoder.hasAddress(formattedAddress)) {
            registerFailure(statistics, primary);
        } else if (statistics != null) {
            if (primary) {
                statistics.registerGeocoderProviderRequest();
            } else {
                statistics.registerGeocoderFallbackSuccess();
            }
        }
        if (address != null) {
            if (cache != null) {
                cache.put(new AbstractMap.SimpleImmutableEntry<>(latitude, longitude), formattedAddress);
            }
            if (callback != null) {
                callback.onSuccess(formattedAddress);
            }
            return formattedAddress;
        } else {
            String msg = "Empty address. Error: " + parseError(json);
            if (callback != null) {
                callback.onFailure(new GeocoderException(msg));
            } else {
                LOGGER.warn(msg);
            }
        }
        return null;
    }

    private static void registerFailure(StatisticsManager statistics, boolean primary) {
        if (statistics != null) {
            statistics.registerGeocoderProviderFailure(primary);
        }
    }

    @Override
    public String getAddress(
            final double latitude, final double longitude, final ReverseGeocoderCallback callback) {
        return getAddress(latitude, longitude, callback, true);
    }

    @Override
    public String getAddress(
            final double latitude, final double longitude, final ReverseGeocoderCallback callback,
            final boolean primary) {

        if (cache != null) {
            String cachedAddress = cache.get(new AbstractMap.SimpleImmutableEntry<>(latitude, longitude));
            if (cachedAddress != null) {
                StatisticsManager statistics = statisticsManager.get();
                if (statistics != null) {
                    statistics.registerGeocoderCacheHit();
                }
                if (callback != null) {
                    callback.onSuccess(cachedAddress);
                }
                return cachedAddress;
            }
        }

        Invocation.Builder request = Context.getClient().target(String.format(url, latitude, longitude)).request();

        StatisticsManager statistics = statisticsManager.get();

        if (callback != null) {
            request.property(ClientProperties.CONNECT_TIMEOUT, 1000);
            request.property(ClientProperties.READ_TIMEOUT, 3000);
            AtomicBoolean callbackStarted = new AtomicBoolean();
            try {
                request.async().get(new InvocationCallback<JsonObject>() {
                    @Override
                    public void completed(JsonObject json) {
                        callbackStarted.set(true);
                        handleResponse(latitude, longitude, json, callback, statistics, primary);
                    }

                    @Override
                    public void failed(Throwable throwable) {
                        if (callbackStarted.compareAndSet(false, true)) {
                            registerFailure(statistics, primary);
                        }
                        callback.onFailure(throwable);
                    }
                });
            } catch (RuntimeException error) {
                if (callbackStarted.compareAndSet(false, true)) {
                    registerFailure(statistics, primary);
                }
                throw error;
            }
        } else {
            JsonObject response;
            try {
                response = request.get(JsonObject.class);
            } catch (ClientErrorException e) {
                registerFailure(statistics, primary);
                LOGGER.warn("Geocoder network error", e);
                return null;
            } catch (RuntimeException e) {
                registerFailure(statistics, primary);
                throw e;
            }
            return handleResponse(latitude, longitude, response, null, statistics, primary);
        }
        return null;
    }

    public abstract Address parseAddress(JsonObject json);

    protected String parseError(JsonObject json) {
        return null;
    }

}
