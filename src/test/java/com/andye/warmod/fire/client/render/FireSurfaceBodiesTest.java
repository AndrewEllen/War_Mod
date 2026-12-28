package com.andye.warmod.fire.client.render;

import static org.junit.jupiter.api.Assertions.*;
import com.andye.warmod.fire.FirePhase;
import com.andye.warmod.fire.client.ClientFireVisualManager.VisualCell;
import com.andye.warmod.fire.network.FireVisualBand;
import com.andye.warmod.fire.network.FireVisualCell;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class FireSurfaceBodiesTest {
    @Test void pooledParticlesKeepTheDenseSourceFieldAtEveryDistance() {
        var sources = new ArrayList<VisualCell>();
        for (int z = 1; z <= 3; z++) for (int x = 1; x <= 3; x++) sources.add(surface(x, z));
        var bodies = new FireSurfaceBodies();
        var cell = bodies.collect(sources).getFirst().cell();
        var close = bodies.particlePlan(cell, 1000, 1, 1, 0, 1);
        var distant = bodies.particlePlan(cell, 100, 1, 1, 0, 0);
        assertEquals(close.flames(), distant.flames());
        assertEquals(close.smoke(), distant.smoke());
        assertFalse(close.smoke().isEmpty());
        assertTrue(close.smoke().size() <= 9 * 6);
        assertTrue(close.flames().size() > 9 * 8, "keep many small puffs instead of four sheets per block");
        assertTrue(close.flames().size() <= 9 * 96);
    }

    @Test void pooledParticlesRetainSubBlockAnchorsAndIndependentHeat() {
        var bodies = new FireSurfaceBodies();
        var sources = List.of(localized(10, 1.12, 1.19, 0.95F), localized(20, 1.83, 1.70, 0.25F));
        var cell = bodies.collect(sources).getFirst().cell();
        var plan = bodies.particlePlan(cell, 180, 1, 1, 0, 1);
        for (var source : sources) {
            var puffs = plan.flames().stream().filter(card ->
                card.position().distanceTo(source.cell().centroid()) < 0.3).toList();
            assertFalse(puffs.isEmpty());
            assertTrue(puffs.stream().allMatch(card -> Math.abs(card.heat() - source.cell().maximumHeat()) < 1e-5));
        }
    }

    @Test void temperatureAndFadesUpdateAttributesWithoutRebuildingParticlePositions() {
        var bodies = new FireSurfaceBodies();
        var cell = surface(1, 1).cell();
        var before = bodies.particlePlan(bodies.collect(List.of(new VisualCell(cell, 1, 10, null)))
            .getFirst().cell(), 180, 1, 1, 0, 1);
        var cool = new FireVisualCell(cell.id(), cell.parentId(), cell.band(), 1, 1, 63, 1,
            cell.centroid(), cell.extents(), cell.occupancyMask(), cell.flameEnergy(),
            cell.flameEnvelopeHeight(), cell.smokeMass(), 0.35F, cell.averageIntensity(),
            cell.coveredArea(), cell.clumpStrength(), cell.wind(), 1, cell.seed(), cell.dominantFace(), cell.phase(), 0);
        var after = bodies.particlePlan(bodies.collect(List.of(new VisualCell(cool, 0.5F, 20, null)))
            .getFirst().cell(), 180, 1, 1, 0, 1);
        assertEquals(before.flames().size(), after.flames().size());
        for (var old : before.flames()) {
            var current = after.flames().stream().filter(card -> card.seed() == old.seed()).findFirst().orElseThrow();
            assertSame(old.position(), current.position(), "cache the geometry during every changing fade tick");
            assertEquals(0.35F, current.heat(), 1e-5);
            assertEquals(old.opacity() * 0.5F, current.opacity(), 1e-5);
            assertTrue(current.radius() < old.radius());
        }
    }

    @Test void denseFacesHaveABoundedPoolAndCrossfadesDoNotDuplicateParticles() {
        var sources = new ArrayList<VisualCell>();
        for (int sub = 0; sub < 16; sub++) sources.add(patch(1, sub, Direction.UP, 1, FirePhase.FLAMING));
        var bodies = new FireSurfaceBodies();
        var cell = bodies.collect(sources).getFirst().cell();
        var plan = bodies.particlePlan(cell, 300, 1, 1, 0, 1);
        assertTrue(plan.flames().size() <= 96);
        var first = sources.getFirst();
        var fading = bodies.collect(List.of(new VisualCell(first.cell(), 0.5F, 11, null),
            new VisualCell(first.cell(), 0.5F, 11, null)));
        var fade = bodies.particlePlan(fading.getFirst().cell(), 300, 1, 1, 0, 1);
        assertEquals(fade.flames().size(), fade.flames().stream().map(card -> card.seed()).distinct().count());
    }

    private VisualCell patch(int host, int sub, Direction face, float fade, FirePhase phase) {
        return new VisualCell(new FireVisualCell(host * 100L + sub + 1, host + 1,
            FireVisualBand.PATCH, 1, host, 63, 0, new Vec3(host + sub / 16.0, 64.035, 0.5),
            new Vec3(0.2, 0.2, 0.2), 1L << sub, 0.4F, 2, 0.3F, 0.9F, 0.8F,
            0.7F, 0.4F, Vec3.ZERO, 1, sub, face, phase, 0), fade, 10, null);
    }
    @Test void thousandsOfSubPatchesBecomeBoundedBodiesWithoutLosingWeightedHeatOrSmoke() {
        var patches = new ArrayList<VisualCell>();
        for (int host = 1; host <= 400; host++) for (int sub = 0; sub < 16; sub++)
            patches.add(patch(host, sub, Direction.UP, 0.5F, FirePhase.FLAMING));
        var result = new FireSurfaceBodies().collect(patches);
        assertEquals(100, result.size());
        assertTrue(result.stream().allMatch(v -> v.cell().hostCount() <= 16));
        assertEquals(6400 * 0.4 * 0.5, result.stream().mapToDouble(v -> v.cell().flameEnergy()).sum(), 0.01);
        assertEquals(6400 * 0.3 * 0.5, result.stream().mapToDouble(v -> v.cell().smokeMass()).sum(), 0.01);
        assertTrue(result.stream().allMatch(v -> v.cell().valid() && v.cell().dominantFace() == Direction.UP));
    }
    @Test void facesStaySeparateAndBodyIdentitySurvivesMembershipChanges() {
        var bodies = new FireSurfaceBodies();
        var first = bodies.collect(List.of(patch(1, 0, Direction.UP, 1, FirePhase.SMOLDERING)));
        long id = first.getFirst().cell().id();
        var next = bodies.collect(List.of(patch(1, 0, Direction.UP, 1, FirePhase.SMOLDERING),
            patch(1, 1, Direction.UP, 1, FirePhase.FLAMING), patch(1, 2, Direction.EAST, 1, FirePhase.FLAMING)));
        assertEquals(2, next.size());
        var top = next.stream().filter(v -> v.cell().dominantFace() == Direction.UP).findFirst().orElseThrow();
        assertEquals(id, top.cell().id()); assertEquals(FirePhase.FLAMING, top.cell().phase());
        assertEquals(64.035, top.cell().centroid().y, 1e-6);
    }
    @Test void stableInputsReuseGeometryButFadingSourcesInvalidateIt() {
        var bodies = new FireSurfaceBodies();
        var source = patch(1, 0, Direction.UP, 1, FirePhase.FLAMING);
        var first = bodies.collect(List.of(source)).getFirst().cell();
        assertSame(first, bodies.collect(new ArrayList<>(List.of(source))).getFirst().cell());
        var faded = new VisualCell(source.cell(), 0.5F, 11, null);
        assertNotSame(first, bodies.collect(List.of(faded)).getFirst().cell());
    }

    private VisualCell surface(int x, int z) {
        long id = 100_000L + x * 100 + z;
        return new VisualCell(new FireVisualCell(id, id + 1_000_000,
            FireVisualBand.PATCH, 1, x, 63, z, new Vec3(x + 0.5, 64.035, z + 0.5),
            new Vec3(0.55, 0.1, 0.55), -1L, 1, 2, 0.7F, 0.95F, 0.9F,
            1, 0.8F, Vec3.ZERO, 1, id, Direction.UP, FirePhase.FLAMING, 0), 1, 10, null);
    }

    @Test void threeByThreeIsOneBodyWithContinuousRootsAcrossEveryBlockSeam() {
        var sources = new ArrayList<VisualCell>();
        for (int z = 1; z <= 3; z++) for (int x = 1; x <= 3; x++) sources.add(surface(x, z));
        var bodies = new FireSurfaceBodies();
        var collected = bodies.collect(sources);
        assertEquals(1, collected.size());
        assertEquals(9, collected.getFirst().cell().hostCount());
        var plan = bodies.plan(collected.getFirst().cell(), 180, 1, 1, 0, 1);
        assertEquals(36, plan.flames().size());
        assertTrue(plan.smoke().size() <= 24);
        // Probe the whole footprint, including x/z integer boundaries. No
        // uncovered strip is allowed just because a block boundary lies here.
        for (double x = 1.15; x <= 3.85; x += 0.10) for (double z = 1.15; z <= 3.85; z += 0.10) {
            double px = x, pz = z;
            assertTrue(plan.flames().stream().anyMatch(card -> Math.hypot(
                px - card.position().x, pz - card.position().z) < card.radius()),
                "uncovered burning surface at " + x + "," + z);
        }
        assertTrue(plan.flames().stream().noneMatch(card ->
            Math.abs(card.position().x % 1 - 0.5) < 0.1 && Math.abs(card.position().z % 1 - 0.5) < 0.1));
    }

    @Test void connectedRingKeepsItsColdCenterAndSeparateFuelAcrossAGapDoesNotMerge() {
        var sources = new ArrayList<VisualCell>();
        for (int z = 1; z <= 3; z++) for (int x = 1; x <= 3; x++)
            if (x != 2 || z != 2) sources.add(surface(x, z));
        sources.add(surface(5, 2));
        var bodies = new FireSurfaceBodies();
        var collected = bodies.collect(sources);
        assertEquals(2, collected.size());
        var ring = collected.stream().filter(v -> v.cell().hostCount() == 8).findFirst().orElseThrow();
        var plan = bodies.plan(ring.cell(), 180, 1, 1, 0, 1);
        assertEquals(32, plan.flames().size());
        assertTrue(plan.flames().stream().noneMatch(card ->
            (int)Math.floor(card.position().x) == 2 && (int)Math.floor(card.position().z) == 2));
        assertTrue(plan.flames().stream().noneMatch(card ->
            Math.hypot(card.position().x - 2.5, card.position().z - 2.5) < card.radius()));
    }

    @Test void existingRootsDoNotMoveOrReseedWhenNeighbouringFuelJoinsTheBody() {
        var bodies = new FireSurfaceBodies();
        var source = surface(1, 1);
        var before = bodies.plan(bodies.collect(List.of(source)).getFirst().cell(), 100, 1, 1, 0, 1);
        var after = bodies.plan(bodies.collect(List.of(source, surface(2, 1), surface(1, 2)))
            .getFirst().cell(), 200, 1, 1, 0, 1);
        for (var root : before.flames()) {
            var surviving = after.flames().stream().filter(card -> card.seed() == root.seed()).findFirst().orElseThrow();
            assertEquals(root, surviving);
        }
    }

    @Test void tinyIgnitionRetainsExactOffCenterSourceAndColdFaceEdgesStaySeparate() {
        var full = surface(1, 1).cell();
        var tiny = new FireVisualCell(full.id(), full.parentId(), full.band(), 1, 1, 63, 1,
            new Vec3(1.08, 64.035, 1.09), new Vec3(0.04, 0.04, 0.04), 1,
            0.2F, 1, 0.1F, 0.8F, 0.7F, 0.03F, 0, Vec3.ZERO, 1, full.seed(),
            Direction.UP, FirePhase.GROWING, 0);
        var bodies = new FireSurfaceBodies();
        var collected = bodies.collect(List.of(new VisualCell(tiny, 1, 10, null), surface(2, 1)));
        assertEquals(2, collected.size());
        var small = collected.stream().filter(v -> v.cell().centroid().x < 1.1).findFirst().orElseThrow();
        var plan = bodies.plan(small.cell(), 80, 1, 1, 0, 1);
        assertEquals(1, plan.flames().size());
        assertEquals(1.08, plan.flames().getFirst().position().x, 1e-6);
        assertEquals(1.09, plan.flames().getFirst().position().z, 1e-6);
        var fading = bodies.collect(List.of(new VisualCell(tiny, 0.1F, 11, null)));
        var fadePlan = bodies.plan(fading.getFirst().cell(), 80, 1, 1, 0, 1);
        assertTrue(fadePlan.flames().getFirst().opacity() < plan.flames().getFirst().opacity() * 0.15,
            "retiring off-center roots must fade with their source");
    }

    @Test void forestFireBatchesStayBoundedWithoutDroppingBurningSurfaces() {
        var sources = new ArrayList<VisualCell>();
        for (int z = 1; z <= 24; z++) for (int x = 1; x <= 24; x++) sources.add(surface(x, z));
        var bodies = new FireSurfaceBodies();
        var collected = bodies.collect(sources);
        assertEquals(576, collected.stream().mapToInt(v -> v.cell().hostCount()).sum());
        assertTrue(collected.size() <= 80);
        for (var visual : collected) {
            assertTrue(visual.cell().hostCount() <= 16);
            assertTrue(bodies.plan(visual.cell(), 300, 1, 1, 0, 1).flames().size() <= 64);
        }
    }

    private VisualCell localized(long id, double x, double z, float heat) {
        return new VisualCell(new FireVisualCell(id, 1_000_000, FireVisualBand.PATCH,
            1, 1, 63, 1, new Vec3(x, 64.035, z), new Vec3(0.18, 0.10, 0.18),
            1, 0.3F, 1, 0.1F, heat, 0.7F, 0.08F, 0, Vec3.ZERO, 1, id * 31,
            Direction.UP, FirePhase.GROWING, 0), 1, 10, null);
    }

    @Test void distinctSubBlockSourcesKeepTheirActualPlacementAndLocalTemperature() {
        var bodies = new FireSurfaceBodies();
        var sources = List.of(localized(10, 1.12, 1.19, 0.95F), localized(20, 1.83, 1.70, 0.25F));
        var body = bodies.collect(sources).getFirst().cell();
        var plan = bodies.plan(body, 180, 1, 1, 0, 1);
        assertEquals(2, plan.flames().size());
        for (var source : sources) {
            var card = plan.flames().stream().filter(root -> root.position().distanceTo(source.cell().centroid()) < 0.05)
                .findFirst().orElseThrow();
            assertEquals(source.cell().centroid().x, card.position().x, 1e-6);
            assertEquals(source.cell().centroid().z, card.position().z, 1e-6);
            assertEquals(source.cell().maximumHeat(), card.heat(), 1e-5);
        }
    }

    @Test void adjacentFacesDoNotRepeatTheSameFourLocalEmissionCoordinates() {
        var bodies = new FireSurfaceBodies();
        var collected = bodies.collect(List.of(surface(1, 1), surface(2, 1)));
        var plan = bodies.plan(collected.getFirst().cell(), 180, 1, 1, 0, 1);
        var first = plan.flames().stream().filter(root -> root.position().x < 2).toList();
        var second = plan.flames().stream().filter(root -> root.position().x > 2).toList();
        assertEquals(4, first.size()); assertEquals(4, second.size());
        assertTrue(first.stream().allMatch(root -> second.stream().noneMatch(other ->
            Math.hypot(root.position().x + 1 - other.position().x,
                root.position().z - other.position().z) < 0.035)), "repeating block-local patterns must be absent");
    }

    @Test void coolingSourcesKeepSmokeAfterTheirFlamesHaveGoneOut() {
        var original = surface(1, 1).cell();
        var cooling = new FireVisualCell(original.id(), original.parentId(), original.band(), 1,
            1, 63, 1, original.centroid(), original.extents(), -1, 0, 0.2F, 0.5F,
            0.01F, 0.1F, 0.8F, 0, Vec3.ZERO, 1, original.seed(), Direction.UP, FirePhase.DECAYING, 0);
        var bodies = new FireSurfaceBodies();
        var collected = bodies.collect(List.of(new VisualCell(cooling, 1, 10, null)));
        var plan = bodies.plan(collected.getFirst().cell(), 180, 1, 1, 0, 1);
        assertTrue(plan.flames().isEmpty());
        assertFalse(plan.smoke().isEmpty());
    }

    @Test void crossFadingTwoSizesOfTheSamePatchDoesNotDuplicateFlameStreams() {
        var cell = surface(1, 1).cell();
        var old = new FireVisualCell(cell.id(), cell.parentId(), cell.band(), 1, 1, 63, 1,
            cell.centroid(), new Vec3(0.18, 0.10, 0.18), 1, 0.3F, 1, 0.1F,
            0.8F, 0.7F, 0.1F, 0, Vec3.ZERO, 1, cell.seed(), Direction.UP, FirePhase.GROWING, 0);
        var bodies = new FireSurfaceBodies();
        var visual = bodies.collect(List.of(new VisualCell(old, 0.5F, 10, null), new VisualCell(cell, 0.5F, 10, null)));
        var plan = bodies.plan(visual.getFirst().cell(), 180, 1, 1, 0, 1);
        assertEquals(plan.flames().size(), plan.flames().stream().map(root -> root.seed()).distinct().count());
    }

    @Test void coolingAStableSourceUpdatesHeatWithoutMovingOrRestartingItsStreams() {
        var cell = surface(1, 1).cell();
        var bodies = new FireSurfaceBodies();
        var before = bodies.plan(bodies.collect(List.of(new VisualCell(cell, 1, 10, null)))
            .getFirst().cell(), 180, 1, 1, 0, 1);
        var cool = new FireVisualCell(cell.id(), cell.parentId(), cell.band(), 1, 1, 63, 1,
            cell.centroid(), cell.extents(), cell.occupancyMask(), cell.flameEnergy(),
            cell.flameEnvelopeHeight(), cell.smokeMass(), 0.35F, cell.averageIntensity(),
            cell.coveredArea(), cell.clumpStrength(), cell.wind(), 1, cell.seed(), cell.dominantFace(), cell.phase(), 0);
        var after = bodies.plan(bodies.collect(List.of(new VisualCell(cool, 1, 20, null)))
            .getFirst().cell(), 180, 1, 1, 0, 1);
        assertEquals(before.flames().size(), after.flames().size());
        for (var old : before.flames()) {
            var current = after.flames().stream().filter(card -> card.seed() == old.seed()).findFirst().orElseThrow();
            assertEquals(old.position(), current.position());
            assertEquals(old.radius(), current.radius());
            assertEquals(0.35F, current.heat(), 1e-5);
            assertTrue(current.opacity() < old.opacity());
        }
    }
}
