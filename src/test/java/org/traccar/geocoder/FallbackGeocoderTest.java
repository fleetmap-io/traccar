package org.traccar.geocoder;

import org.junit.Test;

import javax.ws.rs.ProcessingException;
import javax.ws.rs.ServerErrorException;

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

    @Test
    public void testFallbackForSynchronousRequestFailures() {
        RuntimeException[] failures = {
            new ProcessingException("Connection failed"),
            new ServerErrorException(503),
            new StringIndexOutOfBoundsException("Empty custom response")
        };
        for (RuntimeException failure : failures) {
            Geocoder primary = (latitude, longitude, callback) -> {
                throw failure;
            };
            Geocoder geocoder = new FallbackGeocoder(primary, new StubGeocoder("Fallback address"));
            assertEquals("Fallback address", geocoder.getAddress(1, 2, null));
        }
    }

    @Test
    public void testAsyncFallbackSubmissionFailure() {
        AtomicReference<Geocoder.ReverseGeocoderCallback> pending = new AtomicReference<>();
        AtomicReference<Throwable> result = new AtomicReference<>();
        RuntimeException failure = new ProcessingException("rejected");
        Geocoder geocoder = new FallbackGeocoder((lat, lon, cb) -> {
            pending.set(cb);
            return null;
        }, (lat, lon, cb) -> {
            throw failure;
        });
        geocoder.getAddress(1, 2, new Geocoder.ReverseGeocoderCallback() {
            @Override
            public void onSuccess(String address) {
                org.junit.Assert.fail();
            }

            @Override
            public void onFailure(Throwable error) {
                result.set(error);
            }
        });
        pending.get().onSuccess(null);
        org.junit.Assert.assertSame(failure, result.get());
    }

    @Test
    public void testFallbackFailureIsPropagated() {
        RuntimeException failure = new ProcessingException("Fallback failed");
        Geocoder fallback = (latitude, longitude, callback) -> {
            throw failure;
        };
        Geocoder geocoder = new FallbackGeocoder(new StubGeocoder(null), fallback);
        org.junit.Assert.assertSame(failure, org.junit.Assert.assertThrows(
                ProcessingException.class, () -> geocoder.getAddress(1, 2, null)));
    }

}
