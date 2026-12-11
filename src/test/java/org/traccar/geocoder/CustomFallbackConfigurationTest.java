package org.traccar.geocoder;

import org.junit.Test;
import org.traccar.MainModule;
import org.traccar.config.Config;
import org.traccar.config.Keys;

import static org.junit.Assert.assertTrue;

public class CustomFallbackConfigurationTest {

    @Test
    public void customFallbackRequiresDedicatedKey() {
        Config config = new Config();
        config.setString(Keys.GEOCODER_ENABLE, "true");
        config.setString(Keys.GEOCODER_TYPE, "custom");
        config.setString(Keys.GEOCODER_URL, "http://localhost/?lat=%f&lon=%f");
        config.setString(Keys.GEOCODER_KEY, "mapbox-key");

        assertTrue(MainModule.provideGeocoder(config) instanceof CustomGeocoder);
        config.setString(Keys.GEOCODER_FALLBACK_KEY, " ");
        assertTrue(MainModule.provideGeocoder(config) instanceof CustomGeocoder);
        config.setString(Keys.GEOCODER_FALLBACK_KEY, "google-key");
        assertTrue(MainModule.provideGeocoder(config) instanceof FallbackGeocoder);
    }
}
