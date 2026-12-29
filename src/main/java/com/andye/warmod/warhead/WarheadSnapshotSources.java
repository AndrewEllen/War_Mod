package com.andye.warmod.warhead;

import net.minecraft.world.level.ChunkPos;

/** Source identities and edit counters only. Never retain chunks on a worker. */
final class WarheadSnapshotSources {
    private static final int[] DX = {0, -1, 1, 0, 0};
    private static final int[] DZ = {0, 0, 0, -1, 1};
    private final long[] stamps;

    @FunctionalInterface
    interface Lookup {
        WarheadChunkRevisionAccess loaded(int x, int z);
    }

    private WarheadSnapshotSources(int count) {
        stamps = new long[count * 2];
    }

    static WarheadSnapshotSources capture(WarheadChunkRevisionAccess... chunks) {
        int count = chunks.length;
        if (count != 1 && count != 5) throw new IllegalArgumentException("Incomplete source set");
        WarheadSnapshotSources sources = new WarheadSnapshotSources(count);
        for (int i = 0; i < count; i++) {
            var chunk = chunks[i];
            if (chunk == null) return null;
            sources.stamps[i * 2] = chunk.war_mod$getChunkIncarnation();
            sources.stamps[i * 2 + 1] = chunk.war_mod$getChunkRevision();
        }
        return sources;
    }

    boolean current(ChunkPos pos, Lookup chunks) {
        for (int i = 0; i < stamps.length / 2; i++) {
            var chunk = chunks.loaded(pos.x() + DX[i], pos.z() + DZ[i]);
            if (chunk == null || stamps[i * 2] != chunk.war_mod$getChunkIncarnation()
                || stamps[i * 2 + 1] != chunk.war_mod$getChunkRevision()) return false;
        }
        return true;
    }
}
