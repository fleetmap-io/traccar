/*
 * Copyright 2026 Anton Tananaev (anton@traccar.org)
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

public class FallbackGeocoder implements Geocoder {

    private final Geocoder primary;
    private final Geocoder fallback;

    public FallbackGeocoder(Geocoder primary, Geocoder fallback) {
        this.primary = primary;
        this.fallback = fallback;
    }

    @Override
    public String getAddress(double latitude, double longitude, ReverseGeocoderCallback callback) {
        return getAddress(latitude, longitude, callback, true);
    }

    @Override
    public String getAddress(
            double latitude, double longitude, ReverseGeocoderCallback callback, boolean primaryRequest) {
        if (callback != null) {
            primary.getAddress(latitude, longitude, new ReverseGeocoderCallback() {
                private void requestFallback() {
                    // The primary can complete after the caller's submission try/catch has returned.
                    try {
                        fallback.getAddress(latitude, longitude, callback, false);
                    } catch (RuntimeException error) {
                        callback.onFailure(error);
                    }
                }

                @Override
                public void onSuccess(String address) {
                    if (!Geocoder.hasAddress(address)) {
                        requestFallback();
                    } else {
                        callback.onSuccess(address);
                    }
                }

                @Override
                public void onFailure(Throwable e) {
                    requestFallback();
                }
            }, primaryRequest);
            return null;
        }

        String address;
        try {
            address = primary.getAddress(latitude, longitude, null, primaryRequest);
        } catch (RuntimeException e) {
            return fallback.getAddress(latitude, longitude, null, false);
        }
        if (!Geocoder.hasAddress(address)) {
            return fallback.getAddress(latitude, longitude, null, false);
        }
        return address;
    }

}
