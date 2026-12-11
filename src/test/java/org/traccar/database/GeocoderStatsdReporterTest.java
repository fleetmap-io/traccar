package org.traccar.database;

import org.junit.Test;
import org.traccar.config.Config;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;

public class GeocoderStatsdReporterTest {

    private static String receive(DatagramSocket socket) throws Exception {
        byte[] bytes = new byte[256];
        DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
        socket.receive(packet);
        return new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
    }

    @Test
    public void sendsDeltasAndFlushesOnClose() throws Exception {
        StatisticsManager statistics = new StatisticsManager(new Config(), null, null, null);
        try (DatagramSocket receiver = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            receiver.setSoTimeout(2000);
            GeocoderStatsdReporter reporter = new GeocoderStatsdReporter(
                    statistics, new InetSocketAddress("127.0.0.1", receiver.getLocalPort()));
            statistics.registerGeocoderProviderRequest();
            statistics.registerGeocoderProviderRequest();
            statistics.registerGeocoderProviderFailure();
            statistics.registerGeocoderFallbackSuccess();
            statistics.registerGeocoderProviderFailure(false);
            statistics.registerGeocoderCacheHit();
            reporter.report();
            assertEquals("geocoder_main_success:2|c", receive(receiver));
            assertEquals("geocoder_fallback_success:1|c", receive(receiver));
            assertEquals("geocoder_fallback_error:1|c", receive(receiver));
            assertEquals("geocoder_cache_hits:1|c", receive(receiver));
            assertEquals("geocoder_address_reuses:0|c", receive(receiver));

            statistics.registerGeocoderAddressReuse();
            reporter.close();
            assertEquals("geocoder_main_success:0|c", receive(receiver));
            assertEquals("geocoder_fallback_success:0|c", receive(receiver));
            assertEquals("geocoder_fallback_error:0|c", receive(receiver));
            assertEquals("geocoder_cache_hits:0|c", receive(receiver));
            assertEquals("geocoder_address_reuses:1|c", receive(receiver));
        }
    }
}
