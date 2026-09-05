package com.andye.warmod.civildefence;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WirelessFrequencyTest {
    @Test void equivalentNumbersShareAChannel() {
        assertEquals("42", WirelessFrequency.normalize(" +00042 "));
        assertEquals("0", WirelessFrequency.normalize("-000"));
        assertEquals("-42", WirelessFrequency.normalize("-00042"));
    }
    @Test void frequenciesAreNotLimitedToLongs() {
        String huge = "9".repeat(128);
        assertEquals(huge, WirelessFrequency.normalize(huge));
        assertNotEquals(WirelessFrequency.normalize(huge), WirelessFrequency.normalize("8"+huge.substring(1)));
    }
    @Test void rejectsMalformedOrOversizedInput() {
        for (String input : new String[]{"", " ", "+", "12.3", "1e6", "1 2", "hello", "9".repeat(129)})
            assertThrows(IllegalArgumentException.class, () -> WirelessFrequency.normalize(input), input);
    }
}
