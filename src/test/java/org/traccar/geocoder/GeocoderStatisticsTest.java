package org.traccar.geocoder;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.traccar.BaseTest;
import org.traccar.config.Config;
import org.traccar.database.StatisticsManager;

import javax.json.JsonObject;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class GeocoderStatisticsTest extends BaseTest {

    private HttpServer server;
    private StatisticsManager statistics;
    private String url;

    @Before
    public void startServer() throws Exception {
        statistics = new StatisticsManager(new Config(), null, null, null);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/json", exchange -> {
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/empty", exchange -> {
            byte[] body = ";".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/custom", exchange -> {
            byte[] body = "Road\n".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/fail", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.createContext("/server-error", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.createContext("/invalid-json", exchange -> {
            byte[] body = "not json".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @After
    public void stopServer() {
        server.stop(0);
    }

    private Geocoder jsonGeocoder(String path) {
        return new JsonGeocoder(url + path + "?lat=%f&lon=%f", 10, new AddressFormat("%f"), () -> statistics) {
            @Override
            public Address parseAddress(JsonObject json) {
                Address address = new Address();
                address.setFormattedAddress("Road");
                return address;
            }
        };
    }

    private static void lookupAsync(Geocoder geocoder, boolean expectFailure) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        geocoder.getAddress(1, 2, new Geocoder.ReverseGeocoderCallback() {
            @Override
            public void onSuccess(String address) {
                done.countDown();
            }

            @Override
            public void onFailure(Throwable throwable) {
                error.set(throwable);
                done.countDown();
            }
        });
        assertTrue(done.await(10, TimeUnit.SECONDS));
        if (expectFailure) {
            assertNotNull(error.get());
        } else {
            assertNull(error.get());
        }
    }

    @Test
    public void countsRequestsCacheAndFallback() throws Exception {
        Geocoder json = jsonGeocoder("/json");
        assertEquals("Road", json.getAddress(1, 2, null));
        assertEquals("Road", json.getAddress(1, 2, null));

        Geocoder custom = new CustomGeocoder(url + "/empty?lat=%f&lon=%f", 10, () -> statistics);
        Geocoder fallback = new FallbackGeocoder(custom, jsonGeocoder("/json"));
        lookupAsync(fallback, false);
        lookupAsync(fallback, false);

        assertEquals(1, statistics.getGeocoderProviderRequests());
        assertEquals(3, statistics.getGeocoderCacheHits());
        assertEquals(1, statistics.getGeocoderProviderFailures());
        assertEquals(1, statistics.getGeocoderFallbackSuccess());
        assertEquals(0, statistics.getGeocoderFallbackError());
    }

    @Test
    public void countsFailedRequestsWithoutCaching() throws Exception {
        Geocoder geocoder = jsonGeocoder("/fail");
        lookupAsync(geocoder, true);
        lookupAsync(geocoder, true);
        Geocoder custom = new CustomGeocoder(url + "/fail?lat=%f&lon=%f", 10, () -> statistics);
        assertNull(custom.getAddress(1, 2, null));
        assertNull(custom.getAddress(1, 2, null));
        assertEquals(0, statistics.getGeocoderProviderRequests());
        assertEquals(0, statistics.getGeocoderCacheHits());
        assertEquals(4, statistics.getGeocoderProviderFailures());
        assertEquals(0, statistics.getGeocoderFallbackSuccess());
        assertEquals(0, statistics.getGeocoderFallbackError());
    }

    @Test
    public void countsPrimaryFailureEvenWhenFallbackSucceeds() throws Exception {
        Geocoder custom = new CustomGeocoder(url + "/fail?lat=%f&lon=%f", 10, () -> statistics);
        Geocoder fallback = new FallbackGeocoder(custom, jsonGeocoder("/json"));
        lookupAsync(fallback, false);
        assertEquals(0, statistics.getGeocoderProviderRequests());
        assertEquals(1, statistics.getGeocoderProviderFailures());
        assertEquals(1, statistics.getGeocoderFallbackSuccess());
        assertEquals(0, statistics.getGeocoderFallbackError());
    }

    @Test
    public void countsSuccessfulPrimaryNetworkRequestsOnly() throws Exception {
        Geocoder json = jsonGeocoder("/json");
        lookupAsync(json, false);
        assertEquals("Road", json.getAddress(1, 2, null));

        Geocoder custom = new CustomGeocoder(url + "/custom?lat=%f&lon=%f", 10, () -> statistics);
        assertEquals("Road", custom.getAddress(1, 2, null));
        lookupAsync(custom, false);

        Geocoder primary = new CustomGeocoder(url + "/custom?lat=%f&lon=%f", 0, () -> statistics);
        Geocoder fallback = new FallbackGeocoder(primary, jsonGeocoder("/json"));
        assertEquals("Road", fallback.getAddress(1, 2, null));
        lookupAsync(fallback, false);

        assertEquals(4, statistics.getGeocoderProviderRequests());
        assertEquals(2, statistics.getGeocoderCacheHits());
        assertEquals(0, statistics.getGeocoderProviderFailures());
        assertEquals(0, statistics.getGeocoderFallbackSuccess());
        assertEquals(0, statistics.getGeocoderFallbackError());
    }

    @Test
    public void excludesFallbackSuccessesAndCountsFallbackFailures() throws Exception {
        Geocoder primary = new CustomGeocoder(url + "/empty?lat=%f&lon=%f", 0, () -> statistics);
        Geocoder secondary = new CustomGeocoder(url + "/custom?lat=%f&lon=%f", 0, () -> statistics);
        Geocoder fallback = new FallbackGeocoder(primary, secondary);
        assertEquals("Road", fallback.getAddress(1, 2, null));
        lookupAsync(fallback, false);

        Geocoder nestedFallback = new FallbackGeocoder(
                jsonGeocoder("/fail"), new FallbackGeocoder(secondary, jsonGeocoder("/json")));
        assertEquals("Road", nestedFallback.getAddress(1, 2, null));
        lookupAsync(nestedFallback, false);

        Geocoder failingFallback = new FallbackGeocoder(jsonGeocoder("/fail"), jsonGeocoder("/fail"));
        assertNull(failingFallback.getAddress(1, 2, null));
        lookupAsync(failingFallback, true);

        assertEquals(0, statistics.getGeocoderProviderRequests());
        assertEquals(0, statistics.getGeocoderCacheHits());
        assertEquals(8, statistics.getGeocoderProviderFailures());
        assertEquals(4, statistics.getGeocoderFallbackSuccess());
        assertEquals(2, statistics.getGeocoderFallbackError());
    }

    @Test
    public void countsUnusableAndFailedFallbackResponses() throws Exception {
        Geocoder primary = new CustomGeocoder(url + "/empty?lat=%f&lon=%f", 0, () -> statistics);
        Geocoder noResult = new JsonGeocoder(
                url + "/json?lat=%f&lon=%f", 0, new AddressFormat("%f"), () -> statistics) {
            @Override
            public Address parseAddress(JsonObject json) {
                return null;
            }
        };
        Geocoder badAddress = new JsonGeocoder(
                url + "/json?lat=%f&lon=%f", 0, new AddressFormat("%f"), () -> statistics) {
            @Override
            public Address parseAddress(JsonObject json) {
                throw new IllegalArgumentException("Invalid address");
            }
        };
        Geocoder customEmpty = new CustomGeocoder(url + "/empty?lat=%f&lon=%f", 0, () -> statistics);
        Geocoder customError = new CustomGeocoder(url + "/server-error?lat=%f&lon=%f", 0, () -> statistics);

        assertNull(new FallbackGeocoder(primary, noResult).getAddress(1, 2, null));
        lookupAsync(new FallbackGeocoder(primary, noResult), true);
        assertThrows(IllegalArgumentException.class,
                () -> new FallbackGeocoder(primary, badAddress).getAddress(1, 2, null));
        lookupAsync(new FallbackGeocoder(primary, badAddress), true);
        assertEquals(",", new FallbackGeocoder(primary, customEmpty).getAddress(1, 2, null));
        lookupAsync(new FallbackGeocoder(primary, customEmpty), false);
        assertThrows(RuntimeException.class, () -> new FallbackGeocoder(primary, customError).getAddress(1, 2, null));
        lookupAsync(new FallbackGeocoder(primary, customError), true);
        lookupAsync(new FallbackGeocoder(primary, jsonGeocoder("/invalid-json")), true);

        assertEquals(0, statistics.getGeocoderFallbackSuccess());
        assertEquals(9, statistics.getGeocoderFallbackError());
        assertEquals(18, statistics.getGeocoderProviderFailures());
    }

    @Test
    public void countsServerAndMalformedResponseFailures() throws Exception {
        lookupAsync(jsonGeocoder("/server-error"), true);
        lookupAsync(jsonGeocoder("/invalid-json"), true);
        Geocoder noResult = new JsonGeocoder(
                url + "/json?lat=%f&lon=%f", 10, new AddressFormat("%f"), () -> statistics) {
            @Override
            public Address parseAddress(JsonObject json) {
                return null;
            }
        };
        lookupAsync(noResult, true);
        Geocoder badAddress = new JsonGeocoder(
                url + "/json?lat=%f&lon=%f", 10, new AddressFormat("%f"), () -> statistics) {
            @Override
            public Address parseAddress(JsonObject json) {
                throw new IllegalArgumentException("Invalid address");
            }
        };
        lookupAsync(badAddress, true);
        assertThrows(IllegalArgumentException.class, () -> badAddress.getAddress(1, 2, null));
        Geocoder custom = new CustomGeocoder(url + "/server-error?lat=%f&lon=%f", 10, () -> statistics);
        assertThrows(RuntimeException.class, () -> custom.getAddress(1, 2, null));
        assertEquals(0, statistics.getGeocoderProviderRequests());
        assertEquals(6, statistics.getGeocoderProviderFailures());
    }

    @Test
    public void excludesUnusableJsonAddresses() throws Exception {
        Geocoder geocoder = new JsonGeocoder(
                url + "/json?lat=%f&lon=%f", 0, new AddressFormat("%f"), () -> statistics) {
            @Override
            public Address parseAddress(JsonObject json) {
                Address address = new Address();
                address.setFormattedAddress(", ,");
                return address;
            }
        };
        assertEquals("", geocoder.getAddress(1, 2, null));
        lookupAsync(geocoder, false);
        assertEquals(0, statistics.getGeocoderProviderRequests());
        assertEquals(2, statistics.getGeocoderProviderFailures());
    }
}
