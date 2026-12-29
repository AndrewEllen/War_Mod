package com.andye.warmod.warhead;

import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import java.util.Map;
import net.minecraft.world.level.chunk.LevelChunk;

/** Select transport only after the light fence, using the final published states. */
final class BlastReplication {
    static final boolean BATCH = !Boolean.getBoolean("war_mod.vanillaBlastPackets");
    private static final boolean DENSE = Boolean.getBoolean("war_mod.denseChunks");
    private static final int MIN_CHANGES = 512;
    private static final int MIN_BORDER_AIR = 64;

    private BlastReplication() {}

    static int size(Map<Integer, ShortOpenHashSet> changes) {
        int size = 0;
        for (var cells : changes.values()) size += cells.size();
        return size;
    }

    static boolean boundary(int packed) {
        // SectionPos.sectionRelativePos packs X Z Y. Count edges and corners once.
        return edge(packed & 15) || edge(packed >> 4 & 15) || edge(packed >> 8 & 15);
    }

    private static boolean edge(int coord) { return coord == 0 || coord == 15; }

    static boolean useFullChunk(LevelChunk chunk, Map<Integer, ShortOpenHashSet> changes) {
        if (!DENSE || size(changes) < MIN_CHANGES || !chunk.getBlockEntities().isEmpty()) return false;
        int removals = 0;
        for (var entry : changes.entrySet()) {
            int index = chunk.getSectionIndexFromSectionY(entry.getKey());
            if (index < 0 || index >= chunk.getSectionsCount()) continue;
            var section = chunk.getSection(index);
            var cells = entry.getValue().iterator();
            while (cells.hasNext()) {
                int p = cells.nextShort();
                if (boundary(p) && section.getBlockState(p >> 8 & 15, p & 15, p >> 4 & 15).isAir()
                    && ++removals >= MIN_BORDER_AIR) return true;
            }
        }
        return false;
    }
}
