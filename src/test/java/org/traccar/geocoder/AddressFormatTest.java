package org.traccar.geocoder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class AddressFormatTest {

    private void test(Address address, String format, String expected) {
        assertEquals(expected, new AddressFormat(format).format(address));
    }

    @Test
    public void testFormat() {

        Address address = new Address();
        address.setCountry("NZ");
        address.setSettlement("Auckland");
        address.setStreet("Queen St");
        address.setHouse("1A");

        test(address, "%h %r %t %d %s %c %p", "1A Queen St Auckland NZ");
        test(address, "%h %r %t", "1A Queen St Auckland");
        test(address, "%h %r, %t", "1A Queen St, Auckland");
        test(address, "%h %r, %t %p", "1A Queen St, Auckland");
        test(address, "%t %d %c", "Auckland NZ");
        test(address, "%t, %d, %c", "Auckland, NZ");
        test(address, "%d %c", "NZ");
        test(address, "%d, %c", "NZ");
        test(address, "%p", "");
    }

    @Test
    public void testEmptyValues() {

        Address address = new Address();
        address.setStreet("Queen St");
        address.setSettlement("");
        address.setState(" ");
        address.setCountry("NZ");

        test(address, "%r, %t, %s, %c", "Queen St, NZ");
        test(address, "%h %r, %t, %s, %c", "Queen St, NZ");

        address.setFormattedAddress(", ,");
        test(address, "%f", "");

        address.setFormattedAddress("Queen St, , Auckland, , NZ, ");
        test(address, "%f", "Queen St, Auckland, NZ");
    }

}
