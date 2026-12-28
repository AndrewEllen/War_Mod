package com.andye.warmod.warhead;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Immutable state-ID metadata captured once, never once per copied block. */
final class WarheadStateMetadata {
    private final int[] flags;
    private final float[] explosionResistance;
    private final int airStateId;
    private final int[] paleTrim;

    WarheadStateMetadata(final int[] flags,
        final float[] explosionResistance, final int airStateId) {
        this(flags, explosionResistance, airStateId, new int[0]);
    }

    private WarheadStateMetadata(int[] flags, float[] explosionResistance, int airStateId,
        int[] paleTrim) {
        this.paleTrim = paleTrim;
        this.flags = flags;
        this.explosionResistance = explosionResistance;
        this.airStateId = airStateId;
    }

    static WarheadStateMetadata capture(final ServerLevel level) {
        int size = Block.BLOCK_STATE_REGISTRY.size();
        int[] flags = new int[size];
        int[] paleTrim = new int[size];
        java.util.Arrays.fill(paleTrim, NuclearStructurePolicy.NO_CHANGE);
        float[] resistance = new float[size];
        BlockPos unsupportedProbe = new BlockPos(0,
            level.dimensionType().minY() + level.dimensionType().height() + 16, 0);
        for (BlockState state : Block.BLOCK_STATE_REGISTRY) {
            int id = Block.getId(state);
            if (id < 0 || id >= size) continue;
            boolean indestructible;
            try {
                indestructible = state.getDestroySpeed(level, BlockPos.ZERO) < 0.0F;
            } catch (RuntimeException failure) {
                indestructible = true;
            }
            flags[id] = WarheadSnapshotFlags.classify(state, indestructible, false);
            if (!indestructible && (flags[id] & WarheadSnapshotFlags.WOOD_DETAIL) != 0
                && !state.hasBlockEntity() && "minecraft".equals(
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace())) {
                BlockState pale = paleTrim(state);
                if (pale != state) paleTrim[id] = Block.getId(pale);
            }
            try {
                if (!state.isAir() && !state.canSurvive(level, unsupportedProbe)) {
                    flags[id] |= WarheadSnapshotFlags.SURVIVAL_SENSITIVE;
                }
            } catch (RuntimeException failure) {
                flags[id] |= WarheadSnapshotFlags.SURVIVAL_SENSITIVE;
            }
            resistance[id] = Math.max(state.getBlock().getExplosionResistance(),
                state.getFluidState().getExplosionResistance());
        }
        return new WarheadStateMetadata(flags, resistance,
            Block.getId(Blocks.AIR.defaultBlockState()), paleTrim);
    }

    // Resolve tags and copy all shape properties once, before handing the
    // detached tables to compiler workers. Paired doors must stay paired.
    static BlockState paleTrim(BlockState state) {
        if (state.is(BlockTags.WOODEN_STAIRS)) return Blocks.PALE_OAK_STAIRS.withPropertiesOf(state);
        if (state.is(BlockTags.WOODEN_SLABS)) return Blocks.PALE_OAK_SLAB.withPropertiesOf(state);
        if (state.is(BlockTags.WOODEN_FENCES)) return Blocks.PALE_OAK_FENCE.withPropertiesOf(state);
        if (state.is(BlockTags.WOODEN_TRAPDOORS)) return Blocks.PALE_OAK_TRAPDOOR.withPropertiesOf(state);
        return state;
    }

    int paleTrim(int id) {
        return id >= 0 && id < paleTrim.length ? paleTrim[id] : NuclearStructurePolicy.NO_CHANGE;
    }

    int flags(final int stateId) {
        return stateId >= 0 && stateId < flags.length
            ? flags[stateId] : WarheadSnapshotFlags.SEMANTIC;
    }

    float explosionResistance(final int stateId) {
        return stateId >= 0 && stateId < explosionResistance.length
            ? explosionResistance[stateId] : Float.POSITIVE_INFINITY;
    }

    boolean relevantVertical(final int stateId) {
        return WarheadSnapshotFlags.relevantVertical(flags(stateId));
    }

    int airStateId() { return airStateId; }
}
