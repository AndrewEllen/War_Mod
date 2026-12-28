package com.andye.warmod.acoustics.client;

import static com.andye.warmod.acoustics.client.ShockwaveHearingManager.envelope;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

final class ShockwaveHearingManagerTest {
    @Test void impactThenSilenceThenRingThenRecovery() {
        assertEquals(1, envelope(0, 500, 1).world());
        for (int age = 2; age <= 17; age++) {
            var quiet = envelope(age, 500, 1);
            assertEquals(0, quiet.world());
            assertEquals(0, quiet.ring());
        }
        assertTrue(envelope(25, 500, 1).ring() > 0);
        assertTrue(envelope(25, 500, 1).ring() < envelope(40, 500, 1).ring());
        assertEquals(0, envelope(32, 500, 1).world());
        assertTrue(envelope(120, 500, 1).world() < envelope(320, 500, 1).world());
        assertTrue(envelope(120, 500, 1).ring() > envelope(320, 500, 1).ring());
        assertEquals(0, envelope(500, 500, 1).ring());
        assertEquals(1, envelope(500, 500, 1).world());
    }

    @Test void glancingPressureOnlyPartlyDucksTheWorld() {
        assertTrue(envelope(5, 160, 0.1).world() > 0);
        assertEquals(0, envelope(5, 160, 0.1).ring());
        assertEquals(1, envelope(160, 160, 0.1).world());
    }
}
