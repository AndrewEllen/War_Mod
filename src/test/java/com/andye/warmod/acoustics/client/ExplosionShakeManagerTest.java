package com.andye.warmod.acoustics.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class ExplosionShakeManagerTest {
    private final ExplosionShakeManager shake = ExplosionShakeManager.INSTANCE;

    @AfterEach
    void reset() {
        shake.clear();
    }

    @Test
    void distantGroundTremorAndExposedAirImpactSettleIndependently() {
        shake.clear();
        shake.tick(100);
        shake.setApproach(0.25);
        assertNotEquals(0, shake.sample(0.5).vertical());
        shake.setApproach(0);
        shake.addVisualImpact(1L, 1200, 1.31, true, 0);
        assertEquals(ExplosionShakeSample.ZERO, shake.sample(0.5));
        shake.addVisualImpact(1L, 1200, 1.31, true, 1);
        shake.tick(109);
        assertNotEquals(0, shake.sample(0.5).pitch());
        shake.tick(140);
        assertEquals(ExplosionShakeSample.ZERO, shake.sample(0.5));
    }
}
