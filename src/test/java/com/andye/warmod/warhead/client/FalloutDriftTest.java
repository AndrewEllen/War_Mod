package com.andye.warmod.warhead.client;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

final class FalloutDriftTest {
    @Test void reverseFlowBrakesAndFeedsGradualOutwardDrift() {
        assertTrue(FalloutDrift.travel(22) > FalloutDrift.travel(42));
        assertTrue(FalloutDrift.travel(62) > FalloutDrift.travel(77));
        assertTrue(FalloutDrift.travel(140) < FalloutDrift.travel(180));
        for (int age = 156; age < 4800; age++) {
            double step = FalloutDrift.travel(age + 1) - FalloutDrift.travel(age);
            assertTrue(step > 0 && step < 0.25);
        }
    }

    @Test void dustPersistsForMinutesThenSettles() {
        int lifetime = FalloutDrift.duration(3.55F);
        assertEquals(4800, lifetime);
        assertEquals(0, FalloutDrift.envelope(10, lifetime));
        assertEquals(1, FalloutDrift.envelope(3200, lifetime));
        assertTrue(FalloutDrift.envelope(4000, lifetime) > FalloutDrift.envelope(4400, lifetime));
        assertEquals(0, FalloutDrift.envelope(lifetime, lifetime));
    }
}
