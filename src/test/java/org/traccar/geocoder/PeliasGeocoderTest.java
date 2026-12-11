package org.traccar.geocoder;

import org.junit.Test;

import javax.json.Json;
import javax.json.JsonObject;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class PeliasGeocoderTest {

    @Test
    public void parsesFirstFeatureAndRejectsMissingLabels() {
        PeliasGeocoder geocoder = new PeliasGeocoder("http://localhost/v1", null, 0, new AddressFormat("%f"));
        JsonObject properties = Json.createObjectBuilder()
                .add("label", "5 Virginia Opazo, Santiago, RM, Chile")
                .add("housenumber", "5")
                .add("street", "Virginia Opazo")
                .add("locality", "Santiago")
                .add("country_code", "CL")
                .build();
        JsonObject response = Json.createObjectBuilder().add("features", Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("properties", properties))).build();
        Address address = geocoder.parseAddress(response);
        assertEquals("5 Virginia Opazo, Santiago, RM, Chile", address.getFormattedAddress());
        assertEquals("5", address.getHouse());
        assertEquals("Virginia Opazo", address.getStreet());
        assertEquals("Santiago", address.getSettlement());
        assertEquals("CL", address.getCountry());
        assertNull(geocoder.parseAddress(Json.createObjectBuilder()
                .add("features", Json.createArrayBuilder()).build()));
        assertNull(geocoder.parseAddress(Json.createObjectBuilder()
                .add("features", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("properties", Json.createObjectBuilder().add("label", " ")))).build()));
    }
}
