package com.andye.warmod.civildefence;

import java.math.BigInteger;

/** Decimal integer identifiers, independent of machine integer size. */
public final class WirelessFrequency {
    public static final int MAX_LENGTH = 128;
    private WirelessFrequency() { }
    public static String normalize(String value) {
        if (value == null) throw new IllegalArgumentException("Enter a numeric frequency");
        String text = value.trim();
        if (text.length() > MAX_LENGTH || !text.matches("[+-]?[0-9]+"))
            throw new IllegalArgumentException("Use a whole number of up to 128 characters");
        return new BigInteger(text).toString();
    }
}
