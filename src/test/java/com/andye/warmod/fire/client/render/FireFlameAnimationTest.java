package com.andye.warmod.fire.client.render;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

final class FireFlameAnimationTest {
    @Test void fuelRemainsAlightThroughManyUpdraftRespawns() {
        for (double radius : new double[] {0.06, 0.18, 0.42}) {
            for (double phase : new double[] {0, 0.23, 0.77}) {
                var first = FlameMotion.surface(0, (float)radius, 0.9F, 0.5, phase, 0, 0);
                for (double tick = 0; tick < 600; tick += 0.5) {
                    var root = FlameMotion.surface(tick, (float)radius, 0.9F, 0.5, phase, 1, -1);
                    assertTrue(root.alpha() >= 0.89F, "fuel must stay alight as rising parcels recycle");
                    assertEquals(first.y(), root.y(), "the combustion layer must not bob off the wood");
                    assertEquals(first.radius(), root.radius());
                    assertEquals(first.aspect(), root.aspect());
                    assertTrue(Math.hypot(root.x(), root.z()) <= radius * 0.18001,
                        "wind must not detach the combustion layer from its fuel");
                    double height = root.radius() * root.aspect();
                    // PATCH cards have a 0.065-block surface offset. The opaque
                    // lower half of the mask must overlap that fuel plane.
                    assertTrue(root.y() + 0.065 - height * 0.75 < 0.02);
                }
            }
        }
    }

    @Test void anchoredFlamesOverlapTheSourceAndKeepIndependentMotionAndTemperature() {
        var cool = FlameMotion.surface(14, 0.2F, 0.3F, 0.8, 0.1, 0, 0);
        var hot = FlameMotion.surface(14, 0.2F, 0.9F, 0.8, 0.1, 0, 0);
        assertTrue(hot.heat() > cool.heat() * 2.5);
        assertEquals(cool.radius(), hot.radius());
        assertTrue(hot.radius() > 0.2F, "small overlapping flames fill gaps in the burning footprint");
        assertTrue(FlameMotion.surface(14, 0.42F, 0.9F, 0.8, 0.1, 0, 0).radius() <= 0.28F,
            "a few oversized glowing cards must not replace the small surface flame field");
        var neighbour = FlameMotion.surface(14, 0.2F, 0.9F, 0.8, 0.6, 0, 0);
        assertNotEquals(hot.x(), neighbour.x());
        assertNotEquals(hot.alpha(), neighbour.alpha());
    }

    @Test void burningGasRisesCoolsAndNarrowsInsteadOfPulsingTheWholeFlame() {
        var previous = FlameMotion.puff(3, 30, 0.45F, 1.8F, 0.9F, 0.5, 0, 0.3, 0.1);
        for (int tick = 4; tick < 28; tick++) {
            var gas = FlameMotion.puff(tick, 30, 0.45F, 1.8F, 0.9F, 0.5, 0, 0.3, 0.1);
            assertTrue(gas.y() > previous.y(), "the parcel must travel upwards");
            assertTrue(gas.radius() < previous.radius());
            assertTrue(gas.heat() < previous.heat());
            assertTrue(Math.hypot(gas.x(), gas.z()) <= 0.45 * 0.85001);
            previous = gas;
        }
    }

    @Test void respawnsAreInvisibleAndPuffsKeepTheOriginalParticleProportions() {
        var before = FlameMotion.puff(29.999, 30, 0.45F, 1.8F, 0.9F, 0.5, 0, 1, -1);
        var after = FlameMotion.puff(30.001, 30, 0.45F, 1.8F, 0.9F, 0.5, 0, 1, -1);
        assertTrue(before.alpha() < 1e-6 && after.alpha() < 1e-6);
        var gas = FlameMotion.puff(15, 30, 0.45F, 1.8F, 0.9F, 0.5, 0, 0.3, 0);
        assertTrue(gas.aspect() >= 1.05 && gas.aspect() <= 1.70);
        assertTrue(gas.radius() > 0.45 * 0.4, "retain a full particle body rather than a thin glyph");
    }

    @Test void fineWispsHaveTheirOwnScaleCurlAndInvisibleRespawns() {
        var body = FlameMotion.puff(12, 30, 0.3F, 1.8F, 0.9F, 0.7, 0, 0, 0);
        var fine = FlameMotion.wisp(12, 30, 0.3F, 1.8F, 0.9F, 0.7, 0, 0, 0);
        assertTrue(fine.radius() < body.radius() * 0.5);
        assertTrue(fine.aspect() > body.aspect());
        var later = FlameMotion.wisp(22, 30, 0.3F, 1.8F, 0.9F, 0.7, 0, 0, 0);
        assertTrue(later.y() > fine.y());
        assertNotEquals(fine.x(), later.x());
        assertTrue(later.heat() < fine.heat());
        assertTrue(FlameMotion.wisp(29.999, 30, 0.3F, 1.8F, 0.9F, 0.7, 0, 0, 0).alpha() < 1e-6);
        assertTrue(FlameMotion.wisp(30.001, 30, 0.3F, 1.8F, 0.9F, 0.7, 0, 0, 0).alpha() < 1e-6);
    }

    @Test void staggeredParcelsKeepTheBodyAliveWhenAnotherParcelRecycles() {
        for (int tick = 0; tick < 300; tick++) {
            float density = 0;
            for (int lane = 0; lane < 3; lane++)
                density += FlameMotion.puff(tick, 25, 0.45F, 1.8F, 0.9F, 0.5, lane / 3.0, 0, 0).alpha();
            assertTrue(density >= 1.4F, "staggered births must not blink together");
        }
    }

    @Test void smokeStartsInTheUpdraftAndGraduallyExposesItselfToWind() {
        assertTrue(FlameMotion.smokeWindExposure(0.03) < 0.03);
        double previous = 0;
        for (int step = 0; step <= 100; step++) {
            double exposure = FlameMotion.smokeWindExposure(step / 100.0);
            assertTrue(exposure + 1e-12 >= previous);
            assertTrue(exposure <= 0.351);
            previous = exposure;
        }
        assertTrue(FlameMotion.smokeWindExposure(0.6) > 0.34);
    }

    @Test void originalEnvelopeAndLocalTemperatureDetermineEachParticle() {
        var cool = FlameMotion.puff(15, 30, 0.45F, 0.7F, 0.4F, 0.5, 0, 0, 0);
        var hot = FlameMotion.puff(15, 30, 0.45F, 2.1F, 0.9F, 0.5, 0, 0, 0);
        assertTrue(hot.y() > cool.y() * 2.5);
        assertTrue(hot.heat() > cool.heat() * 2);
        assertEquals(cool.radius(), hot.radius(), "heat must not pulse the entire footprint");
    }

    @Test void puffsRollContinuouslyAndTheirClockSurvivesSourceUpdates() {
        for (double tick = 2; tick < 27; tick += 0.1) {
            var first = FlameMotion.puff(tick, 30, 0.45F, 1.8F, 0.9F, 0.8, 0.3, 0, 0);
            var second = FlameMotion.puff(tick + 0.1, 30, 0.45F, 1.8F, 0.9F, 0.8, 0.3, 0, 0);
            if (second.progress() < first.progress()) continue;
            assertTrue(Math.abs(second.x() - first.x()) < 0.025);
            assertTrue(Math.abs(second.y() - first.y()) < 0.025);
        }
    }
}
