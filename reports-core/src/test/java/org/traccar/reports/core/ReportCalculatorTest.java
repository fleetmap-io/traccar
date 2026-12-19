package org.traccar.reports.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.BeforeClass;
import org.junit.Test;
import org.traccar.model.Position;
import org.traccar.reports.model.StopReport;
import org.traccar.reports.model.TripReport;
import org.traccar.reports.model.TripsConfig;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The expected files were made by the server code before it moved into this module, from the same synthetic
 * positions, with report.trip.minimalTripDuration 59, minimalTripDistance 15, minimalParkingDuration 150,
 * useIgnition true and processing.engineHours.enable true. The server's JSON escapes HTML, hence the device name.
 */
public class ReportCalculatorTest {

    private static final TripsConfig TRIPS_CONFIG = new TripsConfig(15, 59000, 150000, 3600000, true, false, 0.01);

    private static ObjectMapper mapper;
    private static ReportCalculator calculator;
    private static List<Position> positions;

    @BeforeClass
    public static void init() throws Exception {
        mapper = new ObjectMapper().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        calculator = new ReportCalculator(new ReportSettings(0.01, 120000, true), new ReportDataProvider() {
            @Override
            public String getDeviceName(long deviceId) {
                return "Test &lt;device&gt;";
            }

            @Override
            public String getDriverName(String driverUniqueId) {
                return driverUniqueId != null ? "Driver " + driverUniqueId : null;
            }

            @Override
            public String getAddress(double latitude, double longitude) {
                return null;
            }
        });
        positions = readPositions("positions-day.csv");
    }

    private static String resource(String name) throws Exception {
        try (InputStream in = ReportCalculatorTest.class.getClassLoader().getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<Position> readPositions(String name) throws Exception {
        List<Position> result = new ArrayList<>();
        String[] lines = resource(name).split("\n");
        for (int i = 1; i < lines.length; i++) {
            String[] f = lines[i].split(",", -1);
            Position p = new Position();
            p.setId(Long.parseLong(f[0]));
            p.setDeviceId(1);
            p.setProtocol("teltonika");
            p.setFixTime(Date.from(Instant.parse(f[1])));
            p.setDeviceTime(p.getFixTime());
            p.setServerTime(Date.from(Instant.parse(f[2])));
            p.setValid(f[3].equals("1"));
            p.setLatitude(Double.parseDouble(f[4]));
            p.setLongitude(Double.parseDouble(f[5]));
            p.setSpeed(Double.parseDouble(f[6]));
            p.setCourse(Double.parseDouble(f[7]));
            p.set(Position.KEY_IGNITION, f[8].equals("1"));
            p.set(Position.KEY_ODOMETER, Double.parseDouble(f[9]));
            p.set(Position.KEY_TOTAL_DISTANCE, Double.parseDouble(f[10]));
            if (!f[11].isEmpty()) {
                p.set(Position.KEY_DRIVER_UNIQUE_ID, f[11]);
            }
            result.add(p);
        }
        return result;
    }

    @Test
    public void trips() throws Exception {
        assertEquals(resource("expected/trips.json"), mapper.writeValueAsString(
                calculator.detectTripsAndStops(positions, TRIPS_CONFIG, false, TripReport.class)));
    }

    @Test
    public void stops() throws Exception {
        assertEquals(resource("expected/stops.json"), mapper.writeValueAsString(
                calculator.detectTripsAndStops(positions, TRIPS_CONFIG, false, StopReport.class)));
    }

    @Test
    public void summary() throws Exception {
        assertEquals(resource("expected/summary.json"),
                mapper.writeValueAsString(calculator.calculateSummary(1, positions, false)));
    }

    @Test
    public void position() throws Exception {
        assertEquals(resource("expected/position.json"), mapper.writeValueAsString(positions.get(40)));
    }

    /** Invalid, ignition off and received more than an hour late: the gt06 filter removes it. */
    @Test
    public void gt06WithEveryPositionFiltered() {
        Position p = new Position();
        p.setDeviceId(1);
        p.setProtocol("gt06");
        p.setValid(false);
        p.set(Position.KEY_IGNITION, false);
        p.setFixTime(Date.from(Instant.parse("2026-12-01T08:00:00Z")));
        p.setServerTime(Date.from(Instant.parse("2026-12-01T09:30:00Z")));
        List<Position> list = Collections.singletonList(p);
        assertTrue(calculator.detectTripsAndStops(list, TRIPS_CONFIG, false, TripReport.class).isEmpty());
        assertTrue(calculator.detectTripsAndStops(list, TRIPS_CONFIG, false, StopReport.class).isEmpty());
    }

}
