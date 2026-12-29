package com.andye.warmod.warhead;

import net.minecraft.world.level.ChunkPos;

/** The exact out-of-chunk block reads shared by capture and worker validation. */
final class WarheadSurfaceHalo {
    private WarheadSurfaceHalo() { }

    @FunctionalInterface
    interface Visitor {
        void visit(int x, int y, int z);
    }

    static void visit(ChunkPos chunk, int[] support, int minY, int maxY, Visitor visitor) {
        int x = chunk.getMinBlockX(), z = chunk.getMinBlockZ();
        for (int i = 0; i < 16; i++) {
            int row = i * 16;
            lane(x - 1, z + i, -1, 0, support[row], support[row + 1], minY, maxY, visitor);
            lane(x + 16, z + i, 1, 0, support[row + 15], support[row + 14], minY, maxY, visitor);
            lane(x + i, z - 1, 0, -1, support[i], support[16 + i], minY, maxY, visitor);
            lane(x + i, z + 16, 0, 1, support[240 + i], support[224 + i], minY, maxY, visitor);
        }
    }

    private static void lane(int x, int z, int dx, int dz, int edge, int inner,
        int minY, int maxY, Visitor visitor) {
        // Exposure probes only cross the first edge, at the five sampled layers.
        int low = edge + 2 - WarheadChunkSnapshot.SURFACE_LAYERS;
        int high = edge + 1;
        for (int y = Math.max(minY, low); y <= Math.min(maxY, high); y++)
            visitor.visit(x, y, z);
        // Water probes reach two blocks, at the support and one block above.
        // Do not bridge gaps between disjoint height intervals on cliffs.
        for (int y = Math.max(minY, inner); y <= Math.min(maxY, inner + 1); y++)
            if (y < low || y > high) visitor.visit(x, y, z);
        for (int y = Math.max(minY, edge); y <= Math.min(maxY, edge + 1); y++)
            visitor.visit(x + dx, y, z + dz);
    }
}
