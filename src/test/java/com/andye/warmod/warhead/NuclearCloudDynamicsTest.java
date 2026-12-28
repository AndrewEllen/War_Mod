package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

final class NuclearCloudDynamicsTest {
    @Test
    void coolingAndReturnNeverShrinkTheVisibleBody() {
        for (float scale : new float[]{1.4F, 1.82F, 2.7F, 3.55F, 4.2F}) {
            float last = 0;
            for (int tick = 0; tick < 1100; ++tick) {
                float radius = NuclearCloudDynamics.bodyRadius(tick, scale);
                assertTrue(radius >= last);
                if (tick >= 95) assertTrue(radius >= NuclearCloudDynamics.craterRadius(scale) * 1.42F);
                last = radius;
            }
        }
    }

    @Test
    void risingColumnMaintainsCoverageUnderTheGrowingCap() {
        for (float scale : new float[]{1.4F, 2.7F, 3.55F}) {
            float radius = 0;
            for (int tick = 270; tick <= 2650; tick += 10) {
                float next = NuclearCloudDynamics.columnRadius(tick, scale);
                assertTrue(next >= radius);
                assertTrue(next * NuclearCloudDynamics.columnProfile(0.5F)
                    >= 0.39F * NuclearCloudDynamics.capRadius(tick, scale));
                radius = next;
            }
            assertTrue(NuclearCloudDynamics.columnProfile(1) > NuclearCloudDynamics.columnProfile(0.5F));
        }
    }

    @Test
    void cloudKeepsRisingAndExpandingThroughTheOldPhaseBoundaries() {
        for (float scale : new float[]{1.82F, 2.70F, 3.55F, 3.90F, 4.20F}) {
            float previousHeight = 0, previousRadius = 0;
            for (int age = 0; age <= 5600; age++) {
                float height = NuclearCloudDynamics.capHeight(age, scale);
                float radius = NuclearCloudDynamics.capRadius(age, scale);
                assertTrue(height >= previousHeight);
                assertTrue(radius >= previousRadius);
                if (age > 0) assertTrue(height - previousHeight < 1.5F,
                    "no sudden rise jump at age " + age);
                previousHeight = height;
                previousRadius = radius;
            }
        }
        assertTrue(NuclearCloudDynamics.capHeight(1200, 2.70F) > 350);
        assertTrue(NuclearCloudDynamics.capHeight(4500, 2.70F) > 470);
        for (double age : new double[]{150, 520, 1600, 3000}) {
            double before = NuclearCloudDynamics.capHeight(age, 2.70F)
                - NuclearCloudDynamics.capHeight(age - 1, 2.70F);
            double after = NuclearCloudDynamics.capHeight(age + 1, 2.70F)
                - NuclearCloudDynamics.capHeight(age, 2.70F);
            assertEquals(before, after, 0.004);
        }
    }

    @Test
    void adjacentUpdraftsShareShapeWhileDirectionsAndSeedsDiffer() {
        float min = 1, max = -1;
        for (int sector = 0; sector < 128; sector++) {
            double angle = sector * Math.PI * 2 / 128;
            float a = NuclearCloudDynamics.billow(angle, 600, 1234);
            float b = NuclearCloudDynamics.billow(angle + 0.001, 600, 1234);
            assertEquals(a, b, 0.005);
            min = Math.min(min, a);
            max = Math.max(max, a);
        }
        assertTrue(max - min > 1.0F);
        assertNotEquals(NuclearCloudDynamics.billow(1.0, 600, 1234),
            NuclearCloudDynamics.billow(1.0, 600, 5678));
    }

    @Test
    void CoolingConservesOpacityAndNeverSwitchesAWholeMaterialInOneFrame() {
        float previousSmoke = 1;
        for (int step = 0; step <= 1000; step++) {
            float heat = step / 1000.0F;
            float smoke = NuclearCloudDynamics.smokeWeight(heat);
            assertEquals(1.0F, smoke + NuclearCloudDynamics.coolingWeight(heat)
                + NuclearCloudDynamics.hotWeight(heat), 0.00001F);
            assertTrue(Math.abs(smoke - previousSmoke) < 0.01F);
            previousSmoke = smoke;
        }
    }

    @Test
    void windingColumnStaysAttachedWhileNeighbouringBillowsMoveContinuously() {
        for (boolean z : new boolean[]{false, true}) {
            assertEquals(0, NuclearCloudDynamics.columnOffset(0, 1800, 2.7F, 1234, z), 0.00001);
            assertEquals(0, NuclearCloudDynamics.columnOffset(1, 1800, 2.7F, 1234, z), 0.00001);
            assertNotEquals(0, NuclearCloudDynamics.columnOffset(0.5, 1800, 2.7F, 1234, z));
            for (int part = 0; part <= 100; part++) {
                double fraction = part / 100.0;
                float a = NuclearCloudDynamics.columnOffset(fraction, 1800, 2.7F, 1234, z);
                float b = NuclearCloudDynamics.columnOffset(fraction + 0.0001, 1800.01, 2.7F, 1234, z);
                assertTrue(Math.abs(a - b) < 0.04);
                float billow = NuclearCloudDynamics.columnBillow(fraction, 1800, 1234);
                assertTrue(billow >= 0.64 && billow <= 1.36);
            }
        }
    }

    @Test
    void groundSmokeDispersesBeforeTheMatureCloudWithoutASuddenPhaseCut() {
        float previous = 1;
        for (int age = 0; age <= 2100; age++) {
            float weight = NuclearCloudDynamics.baseSmokeWeight(age);
            assertTrue(weight >= 0 && weight <= previous);
            assertTrue(previous - weight < 0.001);
            previous = weight;
        }
        assertTrue(NuclearCloudDynamics.baseSmokeWeight(600) > 0.7);
        assertTrue(NuclearCloudDynamics.baseSmokeWeight(1800) < 0.01);
        assertEquals(0, NuclearCloudDynamics.baseSmokeWeight(2000));
    }
}
