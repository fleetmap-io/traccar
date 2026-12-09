package org.traccar.geocoder;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;

public class FallbackGeocoderTest {

    private static class StubGeocoder implements Geocoder {

        private final String address;

        StubGeocoder(String address) {
            this.address = address;
        }

        @Override
        public String getAddress(double latitude, double longitude, ReverseGeocoderCallback callback) {
            if (callback != null) {
                callback.onSuccess(address);
            }
            return address;
        }

    }

    @Test
    public void testFallbackForEmptyAddress() {
        Geocoder geocoder = new FallbackGeocoder(
                new StubGeocoder(", ,"), new StubGeocoder("Road, City, Country"));

        assertEquals("Road, City, Country", geocoder.getAddress(1, 2, null));
    }

    @Test
    public void testKeepPrimaryAddress() {
        Geocoder geocoder = new FallbackGeocoder(
                new StubGeocoder("Custom address"), new StubGeocoder("Fallback address"));

        assertEquals("Custom address", geocoder.getAddress(1, 2, null));
    }

    @Test
    public void testAsyncFallbackForEmptyAddress() {
        Geocoder geocoder = new FallbackGeocoder(
                new StubGeocoder(", ,"), new StubGeocoder("Road, City, Country"));
        AtomicReference<String> result = new AtomicReference<>();

        geocoder.getAddress(1, 2, new Geocoder.ReverseGeocoderCallback() {
            @Override
            public void onSuccess(String address) {
                result.set(address);
            }

            @Override
            public void onFailure(Throwable e) {
                result.set(e.getMessage());
            }
        });

        assertEquals("Road, City, Country", result.get());
    }

}
