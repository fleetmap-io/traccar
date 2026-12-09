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

import javax.json.JsonArray;
import javax.json.JsonObject;

public class MapboxGeocoder extends JsonGeocoder {

    private static String formatUrl(String key, String language) {
        String url = "https://api.mapbox.com/geocoding/v5/mapbox.places/%2$f,%1$f.json"
                + "?access_token=" + key + "&limit=1";
        if (language != null) {
            url += "&language=" + language;
        }
        return url;
    }

    public MapboxGeocoder(String key, String language, int cacheSize, AddressFormat addressFormat) {
        super(formatUrl(key, language), cacheSize, addressFormat);
    }

    @Override
    public Address parseAddress(JsonObject json) {
        JsonArray features = json.getJsonArray("features");
        if (features != null && !features.isEmpty()) {
            JsonObject feature = features.getJsonObject(0);
            String placeName = readValue(feature, "place_name");
            if (placeName != null && !placeName.isBlank()) {
                Address address = new Address();
                address.setFormattedAddress(placeName);
                return address;
            }
        }
        return null;
    }

}
