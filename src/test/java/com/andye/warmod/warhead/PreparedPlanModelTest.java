package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class PreparedPlanModelTest {
    static { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test
    void duplicateChecksAreBoundedAndCannotIncreaseMutationBudget() {
        var mixed = new WarheadPreparedCommitManager.TickBudget();
        for (int i = 0; i < 32; i++) {
            assertTrue(mixed.available());
            mixed.charge(WarheadPreparedCommitManager.CommitCost.UNCHANGED);
            mixed.charge(WarheadPreparedCommitManager.CommitCost.FULL);
        }
        assertFalse(mixed.available());
        var duplicates = new WarheadPreparedCommitManager.TickBudget();
        for (int i = 0; i < 128; i++) {
            assertTrue(duplicates.available());
            duplicates.charge(WarheadPreparedCommitManager.CommitCost.UNCHANGED);
        }
        assertFalse(duplicates.available());
        var biomes = new WarheadPreparedCommitManager.TickBudget();
        for (int i = 0; i < 63; i++) {
            assertTrue(biomes.available());
            biomes.charge(WarheadPreparedCommitManager.CommitCost.BIOME_ONLY);
        }
        assertFalse(biomes.available());
    }

    @Test
    void streamingDiagnosticsDoNotMutatePublishedCounts() {
        var section = new PreparedSectionPlan(1, 5, PreparedMutationPhase.IMMEDIATE_CRATER,
            new int[] {2, 3, 8}, new int[] {4, 5, 6}, new int[] {1, 1, 2},
            BitSet.valueOf(new long[] {2}), new BitSet());
        var plan = new PreparedChunkPlan(new ChunkPos(0, 1), 5, 0, List.of(section),
            List.of(new PreparedBiomeSectionPlan(1, Long.MIN_VALUE | 3)), List.of(), new int[0], 77);
        var sum = new PlanStatistics.Accumulator();
        var part = WarheadPlanCompiler.statistics(plan);
        sum.add(part);
        var first = sum.snapshot();
        sum.add(part);
        assertEquals(1L, first.semanticMutations());
        assertEquals(3L, first.changedBiomeQuarts());
        assertEquals(java.util.Map.of(1, 2L, 2, 1L), first.replacementHistogram());
        assertEquals(first.add(first), sum.snapshot());
    }

    @Test
    void sectionConstructorDefensivelyCopiesMutationArraysAndMasks() {
        int[] indices = {1, 7};
        int[] expected = {10, 11};
        int[] replacements = {20, 21};
        BitSet semantic = new BitSet();
        semantic.set(1);
        PreparedSectionPlan plan = new PreparedSectionPlan(4, 9L,
            PreparedMutationPhase.RADIAL_AFTERMATH, indices, expected, replacements,
            semantic, new BitSet());
        indices[0] = 99;
        expected[0] = 99;
        replacements[0] = 99;
        semantic.clear();
        assertArrayEquals(new int[] {1, 7}, plan.localIndicesUnsafe());
        assertArrayEquals(new int[] {10, 11}, plan.expectedStateIdsUnsafe());
        assertArrayEquals(new int[] {20, 21}, plan.finalStateIdsUnsafe());
        assertEquals(1, plan.semanticMaskUnsafe().cardinality());
    }

    @Test
    void impactPlanCopiesAndFreezesItsChunkMap() {
        ChunkPos chunk = new ChunkPos(0, 0);
        PreparedChunkPlan chunkPlan = new PreparedChunkPlan(chunk, 1L, 15,
            List.of(), List.of(), List.of(), new int[0], 0L);
        Long2ObjectOpenHashMap<PreparedChunkPlan> chunks = new Long2ObjectOpenHashMap<>();
        chunks.put(chunk.pack(), chunkPlan);
        WarheadFootprint footprint = WarheadFootprintCalculator.calculate(
            WarheadPayloadType.NUCLEAR, WarheadYield.TACTICAL_NUCLEAR,
            new Vec3(8.0, 64.0, 8.0));
        PreparedImpactPlan plan = new PreparedImpactPlan(UUID.randomUUID(),
            new Vec3(8.0, 64.0, 8.0), footprint, chunks, 15,
            PlanStatistics.empty());
        chunks.clear();
        assertEquals(1, plan.chunks().size());
        assertThrows(UnsupportedOperationException.class,
            () -> plan.chunks().clear());
    }

    @Test
    void radialApplicationReservesFourTicksForLightingAndTrackingSync() {
        assertEquals(0, WarheadPreparedCommitManager.applicationTick(0));
        assertEquals(15, WarheadPreparedCommitManager.applicationTick(18));
        assertEquals(15, WarheadPreparedCommitManager.applicationTick(19));
    }

    @Test
    void sparsePaletteChangesUseExactLightingWhileDenseCraterChangesRebuild() {
        assertFalse(WarheadPreparedCommitManager.usesExactLightChecks(0, 0));
        assertTrue(WarheadPreparedCommitManager.usesExactLightChecks(512, 3));
        assertTrue(WarheadPreparedCommitManager.usesExactLightChecks(4_096, 1));
        assertFalse(WarheadPreparedCommitManager.usesExactLightChecks(513, 2));
    }

    @Test
    void craterAcceptsPropertyOnlyDriftButSurfaceMutationsRemainExact() {
        var snowyGrass = Blocks.GRASS_BLOCK.defaultBlockState()
            .setValue(BlockStateProperties.SNOWY, true);
        var exposedGrass = Blocks.GRASS_BLOCK.defaultBlockState()
            .setValue(BlockStateProperties.SNOWY, false);
        int expected = Block.getId(snowyGrass);

        assertTrue(WarheadPreparedCommitManager.matchesExpectedState(exposedGrass, expected,
            WarheadMutationCategory.CRATER_EXCAVATION.wireId()));
        assertFalse(WarheadPreparedCommitManager.matchesExpectedState(exposedGrass, expected,
            WarheadMutationCategory.SURFACE.wireId()));
        assertFalse(WarheadPreparedCommitManager.matchesExpectedState(
            Blocks.DIRT.defaultBlockState(), expected,
            WarheadMutationCategory.CRATER_EXCAVATION.wireId()));
    }

    @Test
    void craterWorkUsesSpareTimeAndBacksOffOnSlowTicks() {
        assertEquals(10_500_000L, WarheadPreparedCommitManager.commitBudgetNanos(1, 15_000_000L));
        assertEquals(6_000_000L, WarheadPreparedCommitManager.commitBudgetNanos(4, 15_000_000L));
        assertEquals(6_000_000L, WarheadPreparedCommitManager.commitBudgetNanos(1, 26_000_000L));
        assertEquals(3_000_000L, WarheadPreparedCommitManager.commitBudgetNanos(1, 43_000_000L));
    }
}
