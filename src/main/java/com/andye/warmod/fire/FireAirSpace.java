package com.andye.warmod.fire;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

/** Same conservative shelter tests on both sides. Skylight can pass through
 * glass. Air cannot. Never request chunk generation for a wind sample. */
public final class FireAirSpace {
    private FireAirSpace() {}

    public static boolean sky(Level level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
            SectionPos.blockToSectionCoord(pos.getZ()));
        return chunk != null && chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,
            pos.getX() & 15, pos.getZ() & 15) < pos.getY();
    }

    public static boolean clear(Level level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()),
            SectionPos.blockToSectionCoord(pos.getZ()));
        if (chunk == null) return false;
        var state = chunk.getBlockState(pos);
        return state.isAir() || (state.getFluidState().isEmpty()
            && state.getCollisionShape(level, pos).isEmpty());
    }
}
