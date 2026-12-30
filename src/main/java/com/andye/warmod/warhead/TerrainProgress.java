package com.andye.warmod.warhead;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/** Count every owner, including chunks whose worker plans have yet to arrive.
 * Reveal only complete eight-block bands behind the moving pressure front. */
final class TerrainProgress {
    private final Vec3 center;
    private final LongOpenHashSet crater = new LongOpenHashSet();
    private final int[] remaining;
    private int first;

    TerrainProgress(Vec3 center, WarheadFootprint footprint) {
        this.center = center;
        remaining = new int[1 + (int)(footprint.maximumMutationRadius() / 8)];
        for (long packed : footprint.requiredChunks()) {
            double distance = WarheadPlanCompiler.nearestDistance(center, ChunkPos.unpack(packed));
            if (distance <= footprint.craterRadius() + 1.5) crater.add(packed);
            remaining[band(distance)]++;
        }
    }

    private int band(double distance) {
        return Math.min(remaining.length - 1, (int)(distance / 8));
    }

    void craterDone(long packed) { crater.remove(packed); }
    boolean excavated() { return crater.isEmpty(); }

    void finished(long packed) {
        remaining[band(WarheadPlanCompiler.nearestDistance(center, ChunkPos.unpack(packed)))]--;
    }

    double completedInterior(double front) {
        while (first < remaining.length && remaining[first] == 0) first++;
        return first == remaining.length ? front : Math.min(front, 8.0 * first);
    }
}
