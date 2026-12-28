package com.andye.warmod.warhead.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class ParticlePressureWaveTest {
    @Test void beachReceivesExactlyOneInwardSweep() {
        double distance = 1196.75;
        int impulses = 0;
        for (int tick = 0; tick < 400; tick++) {
            var front = ParticlePressureWave.returnSweep(Vec3.ZERO, tick, 3.55F / 2.7F);
            if (front == null) continue;
            if (front.impulse(distance * distance) < 0) impulses++;
        }
        assertEquals(1, impulses);
    }

    @Test void openBeachHasStrongPressureButCoverReducesIt() {
        float open = BlastGust.strength(1196.75, true, 3.55F, 1);
        assertTrue(open > 0.8 && open <= 1);
        assertEquals(open * 0.14, BlastGust.strength(1196.75, true, 3.55F, 0.14), 0.0001);
        assertEquals(0, BlastGust.strength(4000, true, 3.55F, 1));
        assertEquals(0, BlastGust.strength(1196.75, false, 1.38F, 1));
    }

    @Test
    void crossingTheBoundaryBetweenTicksGivesOneImpulse() {
        var first = new ParticlePressureWave(Vec3.ZERO, 0, 100, 0.6);
        var next = new ParticlePressureWave(Vec3.ZERO, 100, 400, 0.5);
        assertEquals(0, first.impulse(0));
        assertEquals(0.6, first.impulse(100));
        assertEquals(0, next.impulse(100));
        assertEquals(0.5, next.impulse(101));
        assertEquals(0.5, next.impulse(400));
        assertEquals(0, next.impulse(401));
    }
}
