package com.andye.warmod.client;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

final class EffectClockTest {
    private final EffectClock clock = new EffectClock();

    private double tick(double observed, double dt) {
        return clock.advance((long) observed, observed % 1.0, dt, false, false, false);
    }

    @Test void followsFractionalTicksAtArbitraryFrameRates() {
        double time = 1_544_240.125;
        assertEquals(time, tick(time, 0));
        for (int i = 1; i <= 300; i++) {
            double dt = i % 2 == 0 ? 0.375 : 1.125;
            time += dt;
            assertEquals(time, tick(time, dt), 1e-7);
        }
    }

    @Test void correctedAscentDoesNotRetraceOrJump() {
        double prev = tick(100, 0);
        for (int i = 1; i <= 360; i++) {
            double observed = 100 + i * 0.5;
            if (i >= 40 && i < 73) observed -= 12;
            if (i >= 73 && i < 98) observed += 9;
            double sample = tick(observed, 0.5);
            assertTrue(sample - prev >= 0.399 && sample - prev <= 0.601);
            prev = sample;
        }
        assertEquals(280, prev, 0.001);
    }

    @Test void extendedStallHoldsThenResumesWithoutSkippingAhead() {
        tick(100, 0);
        double prev = 100;
        for (int i = 0; i < 200; i++) {
            double sample = tick(100, 0.5);
            assertTrue(sample >= prev && sample <= 116);
            prev = sample;
        }
        double resumed = tick(101, 1);
        assertTrue(resumed > prev);
        assertEquals(resumed, tick(105, 0));
    }

    @Test void blastDoesNotCrossTheSameListenerTwiceWhenWorldTimeRewinds() {
        double last = tick(0, 0);
        int crossings = 0;
        for (int frame = 1; frame < 250; frame++) {
            double raw = frame * 0.5 - (frame >= 102 ? 17 : 0) - (frame >= 146 ? 16 : 0);
            double now = tick(raw, 0.5);
            assertTrue(now >= last);
            if (last < 45 && now >= 45) crossings++;
            last = now;
        }
        assertEquals(1, crossings);
    }

    @Test void pauseAndFrozenStepsKeepTheirOwnTime() {
        tick(45.5, 0);
        assertEquals(45.5, clock.advance(45, .5, 30, true, false, false));
        assertEquals(45.5, clock.advance(45, .9, 30, false, true, false));
        assertEquals(46, clock.advance(46, .8, 30, false, true, true));
        assertEquals(46.5, tick(46.5, .5));
    }
}
