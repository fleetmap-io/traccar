package org.traccar.geocoder;

import com.sun.net.httpserver.HttpServer;
import org.junit.Test;
import org.traccar.BaseTest;
import org.traccar.MainModule;
import org.traccar.config.Config;
import org.traccar.config.Keys;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CustomFallbackConfigurationTest extends BaseTest {

    @Test
    public void customFallbackUsesConfiguredPeliasEndpoint() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger primaryRequests = new AtomicInteger();
        AtomicInteger fallbackRequests = new AtomicInteger();
        AtomicReference<String> query = new AtomicReference<>();
        AtomicReference<String> primaryResponse = new AtomicReference<>(";");
        server.createContext("/custom", exchange -> {
            primaryRequests.incrementAndGet();
            byte[] body = primaryResponse.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/v1/reverse", exchange -> {
            fallbackRequests.incrementAndGet();
            query.set(exchange.getRequestURI().getQuery());
            byte[] body = ("{\"features\":[{\"properties\":{\"label\":\"Road, City, Country\","
                    + "\"street\":\"Road\",\"locality\":\"City\"}}]}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            Config config = new Config();
            config.setString(Keys.GEOCODER_ENABLE, "true");
            config.setString(Keys.GEOCODER_TYPE, "custom");
            config.setString(Keys.GEOCODER_URL, base + "/custom?lat=%f&lon=%f");
            config.setString(Keys.GEOCODER_FALLBACK_URL, base + "/v1/");
            config.setString(Keys.GEOCODER_LANGUAGE, "en");
            config.setString(Keys.GEOCODER_KEY, "mapbox-key");
            Geocoder geocoder = MainModule.provideGeocoder(config);

            assertEquals("Road, City, Country", geocoder.getAddress(1, 2, null));
            assertTrue(query.get().contains("point.lat=1.000000"));
            assertTrue(query.get().contains("point.lon=2.000000"));
            assertTrue(query.get().contains("size=1"));
            assertTrue(query.get().contains("lang=en"));
            assertTrue(!query.get().contains("key="));

            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<String> result = new AtomicReference<>();
            geocoder.getAddress(1, 2, new Geocoder.ReverseGeocoderCallback() {
                @Override
                public void onSuccess(String address) {
                    result.set(address);
                    done.countDown();
                }

                @Override
                public void onFailure(Throwable error) {
                    done.countDown();
                }
            });
            assertTrue(done.await(10, TimeUnit.SECONDS));
            assertEquals("Road, City, Country", result.get());
            assertEquals(2, primaryRequests.get());
            assertEquals(2, fallbackRequests.get());

            primaryResponse.set("Primary;");
            assertEquals("Primary,", geocoder.getAddress(3, 4, null));
            assertEquals(3, primaryRequests.get());
            assertEquals(2, fallbackRequests.get());

            primaryResponse.set(";");
            config.setString(Keys.GEOCODER_FORMAT, "Address: %f");
            Geocoder formattedGeocoder = MainModule.provideGeocoder(config);
            assertEquals("Address: Road, City, Country", formattedGeocoder.getAddress(5, 6, null));
            config.setString(Keys.GEOCODER_FORMAT, "%r, %t");
            assertEquals("Road, City", MainModule.provideGeocoder(config).getAddress(7, 8, null));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void missingFallbackUrlDoesNotUseMapboxKey() {
        Config config = new Config();
        config.setString(Keys.GEOCODER_ENABLE, "true");
        config.setString(Keys.GEOCODER_TYPE, "custom");
        config.setString(Keys.GEOCODER_URL, "http://localhost/?lat=%f&lon=%f");
        config.setString(Keys.GEOCODER_KEY, "mapbox-key");
        assertTrue(MainModule.provideGeocoder(config) instanceof CustomGeocoder);
    }
}
