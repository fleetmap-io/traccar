package org.traccar.geocoder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CustomGeocoderTest {

    @Test
    public void testFormatAddress() {
        assertEquals("Road, City, Country", CustomGeocoder.formatAddress("Road;;City;;;Country;"));
        assertEquals("Road, City", CustomGeocoder.formatAddress(" Road ; ; City ; "));
        assertEquals("", CustomGeocoder.formatAddress(";;;;"));
        assertEquals("", CustomGeocoder.formatAddress(""));
    }

}
