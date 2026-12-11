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

public class PeliasGeocoder extends JsonGeocoder {

    private static String formatUrl(String url, String language) {
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        String result = base + "/reverse?point.lat=%f&point.lon=%f&size=1";
        if (language != null) {
            result += "&lang=" + language;
        }
        return result;
    }

    public PeliasGeocoder(String url, String language, int cacheSize, AddressFormat addressFormat) {
        super(formatUrl(url, language), cacheSize, addressFormat);
    }

    @Override
    public Address parseAddress(JsonObject json) {
        JsonArray features = json.getJsonArray("features");
        if (features == null || features.isEmpty()) {
            return null;
        }
        JsonObject properties = features.getJsonObject(0).getJsonObject("properties");
        if (properties == null) {
            return null;
        }
        String label = readValue(properties, "label");
        if (label == null || label.isBlank()) {
            return null;
        }
        Address address = new Address();
        address.setFormattedAddress(label);
        address.setHouse(readValue(properties, "housenumber"));
        address.setStreet(readValue(properties, "street"));
        address.setSuburb(readValue(properties, "neighbourhood"));
        address.setSettlement(readValue(properties, "locality"));
        address.setDistrict(readValue(properties, "county"));
        address.setState(readValue(properties, "region"));
        address.setCountry(readValue(properties, "country_code"));
        address.setPostcode(readValue(properties, "postalcode"));
        return address;
    }
}
