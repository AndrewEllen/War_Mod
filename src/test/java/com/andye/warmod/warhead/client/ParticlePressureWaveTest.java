package com.andye.warmod.warhead.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class ParticlePressureWaveTest {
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
