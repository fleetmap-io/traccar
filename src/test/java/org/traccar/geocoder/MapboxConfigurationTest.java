package org.traccar.geocoder;

import org.junit.Test;
import org.traccar.MainModule;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.database.StatisticsManager;

import javax.json.Json;
import javax.json.JsonObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;

public class MapboxConfigurationTest {

    private String resolveAddress(String type, String format) throws Exception {
        Config config = new Config();
        config.setString(Keys.GEOCODER_ENABLE, "true");
        config.setString(Keys.GEOCODER_TYPE, type);
        config.setString(Keys.GEOCODER_KEY, "test-key");
        if (format != null) {
            config.setString(Keys.GEOCODER_FORMAT, format);
        }
        Geocoder geocoder = MainModule.provideGeocoder(config);
        if (geocoder instanceof FallbackGeocoder) {
            Field fallback = FallbackGeocoder.class.getDeclaredField("fallback");
            fallback.setAccessible(true);
            geocoder = (Geocoder) fallback.get(geocoder);
        }
        JsonObject response = Json.createObjectBuilder().add("features", Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("place_name", "Road, City, Country"))).build();
        Method handleResponse = JsonGeocoder.class.getDeclaredMethod("handleResponse",
                double.class, double.class, JsonObject.class, Geocoder.ReverseGeocoderCallback.class,
                StatisticsManager.class, boolean.class);
        handleResponse.setAccessible(true);
        return (String) handleResponse.invoke(geocoder, 1, 2, response, null, null, true);
    }

    @Test
    public void testDefaultFormatForStandaloneAndFallback() throws Exception {
        assertEquals("Road, City, Country", resolveAddress("mapbox", null));
        assertEquals("Road, City, Country", resolveAddress("custom", null));
    }

    @Test
    public void testExplicitFormatIsPreserved() throws Exception {
        assertEquals("Address: Road, City, Country", resolveAddress("mapbox", "Address: %f"));
        assertEquals("Address: Road, City, Country", resolveAddress("custom", "Address: %f"));
    }

}
