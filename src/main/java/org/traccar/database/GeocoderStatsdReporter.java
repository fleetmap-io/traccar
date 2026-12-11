/*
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
package org.traccar.database;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Timer;
import java.util.TimerTask;

public class GeocoderStatsdReporter implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(GeocoderStatsdReporter.class);
    private static final long REPORT_INTERVAL = 10000;

    private final StatisticsManager statistics;
    private final DatagramSocket socket;
    private final InetSocketAddress destination;
    private final Timer timer;
    private long mainSuccess;
    private long fallbackSuccess;
    private long fallbackError;
    private long cacheHits;
    private long addressReuses;

    public GeocoderStatsdReporter(StatisticsManager statistics, InetSocketAddress destination)
            throws IOException {
        this.statistics = statistics;
        this.destination = destination;
        socket = new DatagramSocket();
        timer = new Timer("geocoder-statsd", true);
    }

    public void start() {
        timer.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                report();
            }
        }, REPORT_INTERVAL, REPORT_INTERVAL);
    }

    private void send(String name, long value) throws IOException {
        byte[] bytes = (name + ":" + value + "|c").getBytes(StandardCharsets.UTF_8);
        socket.send(new DatagramPacket(bytes, bytes.length, destination));
    }

    synchronized void report() {
        try {
            long current = statistics.getGeocoderProviderRequests();
            send("geocoder_main_success", current - mainSuccess);
            mainSuccess = current;

            current = statistics.getGeocoderFallbackSuccess();
            send("geocoder_fallback_success", current - fallbackSuccess);
            fallbackSuccess = current;

            current = statistics.getGeocoderFallbackError();
            send("geocoder_fallback_error", current - fallbackError);
            fallbackError = current;

            current = statistics.getGeocoderCacheHits();
            send("geocoder_cache_hits", current - cacheHits);
            cacheHits = current;

            current = statistics.getGeocoderAddressReuses();
            send("geocoder_address_reuses", current - addressReuses);
            addressReuses = current;
        } catch (IOException e) {
            LOGGER.error("Failed to send geocoder metrics to StatsD", e);
        }
    }

    @Override
    public void close() {
        timer.cancel();
        synchronized (this) {
            report();
            socket.close();
        }
    }
}
