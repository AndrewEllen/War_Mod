package com.andye.warmod.warhead.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.andye.warmod.warhead.BlastEjectionProfile;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

final class BlastDustFieldTest {
    @Test void thickDustHasShadedCoresAndIrregularSunlitEdges() {
        var dry = new java.util.ArrayList<BlastDustField.Parcel>();
        var wet = new java.util.ArrayList<BlastDustField.Parcel>();
        for (int i = 0; i < 10; i++) {
            BlastDustField.billows(dry, i, 30, 8, 40, 8, 5, 18, 28, 1, 1, false, false, .8F);
            BlastDustField.billows(wet, i, 30, 8, 40, 8, 5, 18, 28, 1, 1, true, false, .8F);
        }
        assertTrue(dry.size() >= 30 && dry.size() <= 50);
        assertTrue(dry.stream().map(p -> p.rgb()).distinct().count() > 20);
        assertTrue(dry.stream().map(p -> p.width()).distinct().count() > 20);
        assertTrue(dry.stream().allMatch(p -> p.bottom() == 8 && p.y() > 8 && p.opacity() < 1));
        assertTrue(dry.stream().mapToDouble(p -> p.y()).average().orElseThrow()
            > wet.stream().mapToDouble(p -> p.y()).average().orElseThrow());
        assertTrue(BlastDustField.dustTint(false, 0.6F, 0.8F) > BlastDustField.dustTint(false, 0.6F, 0));
    }

    private static final BlastEjectionProfile FULL = new BlastEjectionProfile(
        15, 0, (float)(Math.PI * 2), 0.56F, 1);
    @Test
    void crownGrowsContinuouslyWithUnevenRollingLobes() {
        for (float scale : new float[]{1.4F, 2.7F, 3.55F}) {
            float previous = 0;
            for (int t = 0; t <= 720; t++) {
                float current = NuclearCentralColumnRenderer.crownWeight(t, scale);
                assertTrue(current >= previous && current - previous < 0.025F);
                if (t <= 166) assertEquals(0, current);
                previous = current;
            }
            assertEquals(1, previous);
        }
        for (long seed : new long[]{41, 335122, -421, 8012}) {
            float minHeight = 2, maxHeight = -2;
            int falling = 0, rising = 0;
            for (int i = 0; i < NuclearCentralColumnRenderer.CROWN_CELLS; i++) {
                var a = NuclearCentralColumnRenderer.billow(seed, i, 742);
                var b = NuclearCentralColumnRenderer.billow(seed, i, 742.5);
                assertEquals(a, NuclearCentralColumnRenderer.billow(seed, i, 742));
                assertTrue(a.radius() > 0.17F && a.radius() < 0.44F);
                assertTrue(Math.abs(b.height() - a.height()) < 0.005F);
                if (b.height() > a.height()) rising++;
                if (b.height() < a.height()) falling++;
                minHeight = Math.min(minHeight, a.height());
                maxHeight = Math.max(maxHeight, a.height());
            }
            assertTrue(rising >= 3 && falling >= 3 && maxHeight - minHeight > 0.75F);
        }
    }

    @Test
    void fastLaunchSlowsWhileFallingFragmentsAccelerate() {
        for (float drag : new float[] {0.73F, 1.8F, 3.08F}) {
            assertEquals(0, BlastDustField.arc(0, drag), 0.0001);
            assertEquals(0, BlastDustField.arc(1, drag), 0.0001);
            assertEquals(1, BlastDustField.arc(0.5F, drag), 0.0001);
            float first = BlastDustField.travel(0.15F, drag);
            float last = 1 - BlastDustField.travel(0.85F, drag);
            assertTrue(first > last * 1.6F);
            assertTrue(BlastDustField.arc(0.9F, drag)
                > BlastDustField.arc(0.8F, drag) - BlastDustField.arc(0.9F, drag));
        }
    }

    @Test
    void debrisClearsTheBrightCoreThenFallsOutOfView() {
        var cloud = new java.util.ArrayList<BlastDustField.Parcel>();
        BlastDustField.ejecta(cloud, 97, 155, 58, 0.7F, true, Vec3.ZERO, FULL);
        long visible = cloud.stream().filter(p -> p.roll() != 0 && p.y() > 32
            && Math.hypot(p.x(), p.z()) > 130 && p.opacity() > 0.5F).count();
        assertTrue(visible > 20);
        assertTrue(cloud.size() <= 15 * (52 + 24));
        cloud.clear();
        BlastDustField.ejecta(cloud, 97, 312, 58, 0, true, Vec3.ZERO, FULL);
        assertTrue(cloud.isEmpty());
    }

    @Test
    void ejectionsVaryBetweenImpactsAndHoldTheirShapeAcrossFrames() {
        var counts = new java.util.HashSet<Integer>();
        int oneSided = 0, full = 0;
        float steepest = 0, lowest = 10;
        for (long seed = 1; seed <= 100; seed++) {
            var pattern = BlastEjectionProfile.create(seed, 1, false);
            assertEquals(pattern, BlastEjectionProfile.create(seed, 1, false));
            counts.add(pattern.count());
            if (pattern.count() == 0) {
                var cloud = new java.util.ArrayList<BlastDustField.Parcel>();
                BlastDustField.ejecta(cloud, seed, 23, 13, 1, false, Vec3.ZERO, pattern);
                assertTrue(cloud.isEmpty());
            } else if (pattern.sweep() < Math.PI) oneSided++;
            else full++;
            for (int i = 0; i < pattern.count(); i++) {
                var jet = BlastDustField.jet(seed, i, pattern);
                assertTrue(Math.abs(jet.angle() - pattern.heading()) <= pattern.sweep() * 0.5);
                steepest = Math.max(steepest, jet.height() / jet.range());
                lowest = Math.min(lowest, jet.height() / jet.range());
                for (int step = 0; step <= 100; step++) {
                    assertTrue(BlastDustField.jetLift(step / 100.0F, jet.bend()) > 0);
                }
            }
        }
        assertTrue(counts.contains(0) && counts.size() >= 5);
        assertTrue(steepest > 1 && lowest < 0.21F && oneSided > 0 && full > 0);
        assertTrue(BlastDustField.jetLift(1, 0.15F) < BlastDustField.jetLift(0.7F, 0.15F));
        assertTrue(BlastDustField.jetLift(1, 0.86F) > BlastDustField.jetLift(0.7F, 0.86F));
    }

    @Test
    void dustFansTurnOverAndFallWhileStillVisible() {
        for (boolean nuclear : new boolean[]{false, true}) {
            int life = nuclear ? 312 : 116;
            // Jet duration now depends on elevation. Measure the descent
            // over the visible lifetime, including short grazing sprays.
            double[] peaks = new double[life + 1];
            int top = 0, last = 0;
            for (int tick = 0; tick <= life; tick++) {
                var cloud = new java.util.ArrayList<BlastDustField.Parcel>();
                BlastDustField.ejecta(cloud, 97, tick, 23, 0, nuclear, Vec3.ZERO, FULL);
                peaks[tick] = cloud.stream().filter(p -> p.material() == BlastDustField.Material.DIRT && p.opacity() > 0.1F)
                    .mapToDouble(BlastDustField.Parcel::y).max().orElse(0);
                if (peaks[tick] > peaks[top]) top = tick;
                if (peaks[tick] > 0) last = tick;
            }
            assertTrue(peaks[top] > 20 && last - top > life / 5 && last < life);
            assertTrue(peaks[top] > peaks[(top + last) / 2]);
            assertTrue(peaks[(top + last) / 2] > peaks[last]);
            assertTrue(peaks[last] < 0.65 * peaks[top]);
        }
    }

    @Test
    void emittedDustInheritsMotionAndFallsBeforeFading() {
        var v = new Vec3(1, 0.9, -0.5);
        var wind = new Vec3(0, 0, 1);
        assertEquals(Vec3.ZERO, DebrisTrailRendererV7.advect(Vec3.ZERO, v, wind, 0, 1));
        var a = DebrisTrailRendererV7.advect(Vec3.ZERO, v, wind, 3, 1);
        var b = DebrisTrailRendererV7.advect(Vec3.ZERO, v, wind, 12, 1);
        var c = DebrisTrailRendererV7.advect(Vec3.ZERO, v, wind, 21, 1);
        assertTrue(a.y > 0 && b.y > a.y && c.y < b.y);
        assertTrue(c.x > b.x && c.x - b.x < b.x - a.x);
        assertTrue(c.z > DebrisTrailRendererV7.advect(Vec3.ZERO, v, Vec3.ZERO, 21, 1).z);
        assertTrue(DebrisTrailRendererV7.advect(Vec3.ZERO, v.reverse(), wind, 1, 1).y < -0.8);
        assertTrue(DebrisTrailRendererV7.opacity(12, 25) > DebrisTrailRendererV7.opacity(21, 25));
        assertEquals(0, DebrisTrailRendererV7.opacity(25, 25));
    }

    @Test
    void concurrentConventionalAndNuclearFrontsKeepSeparateRipples() {
        var waves = new GroundRippleRenderer.Wave[GroundRippleRenderer.MAX_FRONTS];
        GroundRippleRenderer.collect(waves, new Vec3(95, 0, 0), 90, 128, 0.34F, false, 1);
        GroundRippleRenderer.collect(waves, new Vec3(600, 0, 0), 70, 1800, 1, true, 1);
        assertEquals(90F, waves[0].radius());
        assertTrue(waves[0].height() > 0 && waves[0].air() > 0 && waves[1].height() > 0);
        GroundRippleRenderer.collect(waves, Vec3.ZERO, 128, 128, 1, false, 1);
        assertNull(waves[2]);
    }

    @Test
    void dustSweepsFromTheOriginThenCoastsToRestBehindTheShock() {
        for (float stop : new float[] {9, 120, 2100}) {
            for (float patch : new float[] {0, 0.5F, 1}) {
                float last = 0, previousSpeed = 1;
                assertEquals(0, BlastDustField.sweptRadius(0, stop, patch));
                assertEquals(0, BlastDustField.pickup(0.25F * stop, stop, patch));
                assertEquals(1, BlastDustField.pickup(1.2F * stop, stop, patch));
                for (int i = 1; i <= 200; i++) {
                    float front = stop * i / 40;
                    float r = BlastDustField.sweptRadius(front, stop, patch);
                    float velocity = (r - last) * 40 / stop;
                    assertTrue(r < front && r < stop);
                    assertTrue(velocity >= 0 && velocity <= previousSpeed + 0.0001F);
                    if (i == 1) assertTrue(velocity > 0.74F);
                    last = r;
                    previousSpeed = velocity;
                }
                assertEquals(stop, last, stop * 0.002F);
                assertTrue(previousSpeed < 0.01F);
            }
        }
    }

    @Test
    void crestFollowsPressureFrontAndFadesBeforeItsLimit() {
        for (float patch : new float[] {0, 0.5F, 1}) {
            assertEquals(0, BlastDustField.leadingRadius(0, patch, 0));
            float outer = BlastDustField.leadingRadius(100, patch, 0);
            float inner = BlastDustField.leadingRadius(100, patch, 1);
            assertTrue(inner > 60 && inner < outer);
            assertTrue(outer >= 89.5F && outer < 98, "The leading dust must hug the inside of the shell");
            assertEquals(outer * 2, BlastDustField.leadingRadius(200, patch, 0));
        }
        // Vary the release speed within each row. A fixed radius per row
        // produced two smooth, concentric rings over open water.
        assertTrue(BlastDustField.leadingRadius(100, 0, 0) - BlastDustField.leadingRadius(100, 1, 0) > 5);
        assertTrue(BlastDustField.leadingRadius(100, 0, 1) - BlastDustField.leadingRadius(100, 1, 1) > 26);
        assertEquals(0, BlastDustField.leadingWeight(0, 400, 40));
        assertEquals(0.5F, BlastDustField.leadingWeight(14.4F, 400, 40), 0.001F);
        assertEquals(1, BlastDustField.leadingWeight(150, 400, 40));
        assertEquals(0, BlastDustField.leadingWeight(400, 400, 40));
    }

    @Test
    void overheadDustStaysLongAlongTheWaveAndNarrowAlongItsMotion() {
        Vector3f right = new Vector3f(1, 0, 0), up = new Vector3f(0, 0, -1), eye = new Vector3f(0, 1, 0);
        Vector3f across = new Vector3f(), vertical = new Vector3f();
        for (int i = 0; i < 24; i++) {
            float x = (float)Math.cos(i * Math.PI / 12), z = (float)Math.sin(i * Math.PI / 12);
            var parcel = new BlastDustField.Parcel(80 * x, 1, 80 * z, 12, 3,
                0, 0, 1, 0, BlastDustField.Material.BANK, 0);
            BlastDustField.projectBank(parcel, right, up, eye, across, vertical);
            Vector3f radial = new Vector3f(x, 0, z), tangent = new Vector3f(-z, 0, x);
            assertEquals(0.43, Math.hypot(across.dot(radial), vertical.dot(radial)), 0.0001);
            assertEquals(1, Math.hypot(across.dot(tangent), vertical.dot(tangent)), 0.0001);
            BlastDustField.projectBank(parcel, right, eye, up, across, vertical);
            assertEquals(0, across.y);
            assertEquals(0.25, vertical.y, 0.0001);
        }
    }

    @Test
    void entrainmentBuildsOverMultipleTicksBehindTheCrest() {
        for (boolean nuclear : new boolean[] {true, false}) {
            for (float patch : new float[] {0, 0.5F, 1}) {
                float previous = 0;
                for (int tick = 0; tick <= 20; tick++) {
                    float next = BlastDustField.density(tick, nuclear, patch);
                    assertTrue(next >= previous && next - previous < 0.19F);
                    previous = next;
                }
                assertEquals(1, previous, 0.001F);
            }
        }
    }

    @Test
    void dustStaysAfterPassageThenSettles() {
        for (boolean nuclear : new boolean[]{true, false}) {
            assertEquals(0, BlastDustField.density(-1, nuclear, 1));
            assertTrue(BlastDustField.density(60, nuclear, 1) > 0.9F);
            assertTrue(BlastDustField.density(110, nuclear, 1) > BlastDustField.density(110, nuclear, 0));
            if (nuclear) {
                assertTrue(BlastDustField.active(850, true, 2500));
                assertTrue(BlastDustField.density(640, true, 0.8F) > 0.55F);
                assertTrue(BlastDustField.density(900, true, 1) > BlastDustField.density(900, true, 0));
                assertEquals(0, BlastDustField.density(1211, true, 1));
                assertFalse(BlastDustField.active(1500, true, 2500));
            } else {
                assertEquals(0, BlastDustField.density(355, false, 1));
                assertFalse(BlastDustField.active(520, false, 2500));
            }
        }
        float crest = GroundDustFrontRenderer.drift(60, -1, 1);
        float back = GroundDustFrontRenderer.drift(180, 62, 1);
        assertTrue(crest > 0 && back < 0 && crest - back < 25);
        assertEquals(back, GroundDustFrontRenderer.drift(320, 170, 1));
    }

    @Test
    void smokeIlluminationContractsAndCoolDustRecoversItsOwnColour() {
        for (boolean nuclear : new boolean[]{true, false}) {
            float energy = BlastRadiance.intensity(12, nuclear);
            float near = BlastRadiance.scatter(energy, 10, 0, 0, 18, 1);
            float far = BlastRadiance.scatter(energy, 90, 0, 0, 18, 1);
            assertTrue(near > far && far > 0);
            assertTrue(BlastRadiance.scatter(BlastRadiance.intensity(122, nuclear), 10, 0, 0, 18, 1) < near);
            assertEquals(0xA000F0, BlastRadiance.light(0xA00070, near));
            assertEquals(0x645547, BlastRadiance.warm(0x645547, BlastRadiance.intensity(330, nuclear)));
        }
        assertTrue((BlastRadiance.fire(1) >> 8 & 255) > 235);
    }
}
