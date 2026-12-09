package org.traccar.geocoder;

import org.junit.Test;

import javax.json.Json;
import javax.json.JsonObject;
import java.io.StringReader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class MapboxGeocoderTest {

    private JsonObject parse(String value) {
        return Json.createReader(new StringReader(value)).readObject();
    }

    @Test
    public void testParseAddress() {
        Geocoder geocoder = new MapboxGeocoder("key", null, 0, new AddressFormat("%f"));
        Address address = ((MapboxGeocoder) geocoder).parseAddress(
                parse("{\"features\":[{\"place_name\":\"Road, City, Country\"}]}"));

        assertEquals("Road, City, Country", address.getFormattedAddress());
    }

    @Test
    public void testEmptyResponse() {
        MapboxGeocoder geocoder = new MapboxGeocoder("key", null, 0, new AddressFormat("%f"));

        assertNull(geocoder.parseAddress(parse("{\"features\":[]}")));
    }

}
