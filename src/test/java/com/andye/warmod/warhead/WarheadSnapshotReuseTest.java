package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.*;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class WarheadSnapshotReuseTest {
    static { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    private static final ChunkPos POS = new ChunkPos(20, 0);
    private static final int SOIL = WarheadSnapshotFlags.SOIL | WarheadSnapshotFlags.NATURAL_SURFACE;
    private static final WarheadStateMetadata METADATA = new WarheadStateMetadata(
        new int[]{WarheadSnapshotFlags.AIR, SOIL}, new float[2], 0);

    private static WarheadSnapshotRequirement job(WarheadYield yield, double x, double y) {
        var spec = new PreparedImpactSpec(new UUID(0, 1), new Vec3(x, y, 8),
            WarheadPayloadType.NUCLEAR, yield, 0x5eedL, true);
        return new WarheadSnapshotRequirement(spec,
            WarheadFootprintCalculator.calculate(spec.payload(), yield, spec.target()));
    }

    private static final class Source implements WarheadChunkRevisionAccess {
        private final WarheadSectionRevisionCounter counter = new WarheadSectionRevisionCounter();
        public long war_mod$getChunkIncarnation() { return counter.incarnation(); }
        public long war_mod$getChunkRevision() { return counter.chunkRevision(); }
        public long war_mod$getSectionRevision(int y) { return counter.sectionRevision(y); }
        public void war_mod$markBulkSectionChanged(int y) { counter.markChanged(y); }
    }

    private static WarheadChunkSnapshot flat(WarheadSnapshotRequirement job, Source source) {
        int features = WarheadWorldSnapshotter.requiredFeatures(POS, List.of(job));
        boolean surface = (features & WarheadSnapshotFeatures.SURFACE) != 0;
        int[] top = new int[256];
        Arrays.fill(top, 64);
        var halo = new Long2IntOpenHashMap();
        if (surface) WarheadSurfaceHalo.visit(POS, top, -64, 319,
            (x,y,z) -> halo.put(BlockPos.asLong(x,y,z), y <= 64 ? 1 : 0));
        byte[] coverage = new byte[24];
        int[] required = new int[24];
        for (int i = 7; i <= 12; i++) {
            coverage[i] = (i <= 8 ? WarheadSectionCoverage.CAPTURED_PACKED
                : WarheadSectionCoverage.PROVEN_ALL_AIR).wireId();
            required[i] = i <= 8 ? features : WarheadSnapshotFeatures.VERTICAL_FEATURES;
        }
        long[] words = new long[64];
        Arrays.fill(words, 0, 4, -1L);
        return new WarheadChunkSnapshot(POS, 0, -4, new long[24], -64, 319,
            0, -1, features, top, top, METADATA, List.of(
                new WarheadPackedSection(3, new int[]{1}, 0, new long[0]),
                new WarheadPackedSection(4, new int[]{0, 1}, 1, words)),
            coverage, required, halo, surface
                ? WarheadSnapshotSources.capture(source, source, source, source, source)
                : WarheadSnapshotSources.capture(source));
    }

    @Test
    void strategicToHeavyMustRecaptureEvenWhenNeitherNeedsCraterVolume() {
        var before = job(WarheadYield.STRATEGIC_NUCLEAR, 8, 64);
        var after = job(WarheadYield.HEAVY_NUCLEAR, 8, 64);
        var source = new Source();
        var old = flat(before, source);
        var fresh = flat(after, source);
        assertTrue(old.reusableFor(List.of(before), METADATA, (x,z) -> source));
        assertFalse(old.reusableFor(List.of(after), METADATA, (x,z) -> source));
        assertFalse(old.reusableFor(List.of(before, after), METADATA, (x,z) -> source));
        assertTrue(fresh.reusableFor(List.of(before, after), METADATA, (x,z) -> source));
        assertFalse(fresh.reusableFor(List.of(after), null, (x,z) -> source));
        var palette = WarheadStatePalette.capture();
        old.preflight();
        fresh.preflight();
        var stale = WarheadPlanCompiler.statistics(WarheadPlanCompiler.compile(
            after.impact(), after.footprint(), old, palette));
        var correct = WarheadPlanCompiler.statistics(WarheadPlanCompiler.compile(
            after.impact(), after.footprint(), fresh, palette));
        assertEquals(0, stale.changedBlocks());
        assertEquals(0, stale.changedBiomeQuarts());
        assertEquals(122, correct.changedBlocks());
        assertEquals(404, correct.changedBiomeQuarts());
        source.war_mod$markBulkSectionChanged(3);
        assertFalse(fresh.reusableFor(List.of(after), METADATA, (x,z) -> source));
    }

    @Test
    void missingEditedAndReloadedSourcesAreAllRejected() {
        var world = new HashMap<Long, Source>();
        WarheadSnapshotSources.Lookup lookup = (x,z) -> world.get(ChunkPos.pack(x,z));
        for (int side = 0; side < 5; side++) {
            Source[] chunks = new Source[5];
            int[] dx = {0,-1,1,0,0}, dz = {0,0,0,-1,1};
            for (int i = 0; i < 5; i++)
                world.put(ChunkPos.pack(POS.x()+dx[i], POS.z()+dz[i]), chunks[i] = new Source());
            var sources = WarheadSnapshotSources.capture(chunks);
            assertTrue(sources.current(POS, lookup));
            long key = ChunkPos.pack(POS.x()+dx[side], POS.z()+dz[side]);
            world.remove(key);
            assertFalse(sources.current(POS, lookup));
            world.put(key, new Source());
            assertFalse(sources.current(POS, lookup));
            world.put(key, chunks[side]);
            chunks[side].war_mod$markBulkSectionChanged(4);
            assertFalse(sources.current(POS, lookup));
        }
    }

    @Test
    void craterBandsUseTheSameBuildLimitClippingAsCapture() {
        var low = job(WarheadYield.HEAVY_NUCLEAR, 8, -60);
        var high = job(WarheadYield.HEAVY_NUCLEAR, 8, 310);
        assertArrayEquals(new int[]{-64,319}, WarheadWorldSnapshotter.requiredCraterBand(
            new ChunkPos(0,0), List.of(low,high), -64,319));
        assertArrayEquals(new int[]{0,-1}, WarheadWorldSnapshotter.requiredCraterBand(
            POS, List.of(low, high), -64,319));
    }

    @Test
    void haloContainsExactlyTheUniqueExposureAndWaterReadsEvenAtCliffs() {
        int[] top = new int[256];
        var random = new java.util.SplittableRandom(2);
        for (int scenario = 0; scenario < 150; scenario++) {
            if (scenario > 0)
                Arrays.setAll(top, i -> random.nextInt(-65, 320));
            var expected = new LongOpenHashSet();
            for (int i = 0; i < top.length; i++) {
                int x = POS.getMinBlockX() + i % 16, z = POS.getMinBlockZ() + i / 16;
                for (int d : new int[]{-2,-1,1,2}) {
                    for (int y = Math.max(-64, top[i] - (Math.abs(d) == 1 ? 3 : 0));
                         y <= Math.min(319, top[i]+1); y++) {
                        if (((x+d) >> 4) != POS.x()) expected.add(BlockPos.asLong(x+d,y,z));
                        if (((z+d) >> 4) != POS.z()) expected.add(BlockPos.asLong(x,y,z+d));
                    }
                }
            }
            if (scenario == 0) assertEquals(448, expected.size());
            WarheadSurfaceHalo.visit(POS, top, -64, 319,
                (x,y,z) -> assertTrue(expected.remove(BlockPos.asLong(x,y,z))));
            assertTrue(expected.isEmpty());
        }
    }
}
