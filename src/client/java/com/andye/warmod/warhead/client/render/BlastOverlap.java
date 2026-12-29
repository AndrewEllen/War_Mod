package com.andye.warmod.warhead.client.render;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Share ground cloud coverage among near-simultaneous overlapping impacts.
 * The first impact keeps all its samples. Adding a new impact never changes
 * the existing plumes' sample indices or their seeded paths. */
final class BlastOverlap {
    private record Source(Vec3 center, double age, float radius) { }
    private final List<Source> sources = new ArrayList<>();

    record Slice(int first, int stride) {
        static final Slice FULL = new Slice(0, 1);
    }

    Slice add(Vec3 center, double age, float scale, long seed) {
        int covering = 0;
        float radius = 92 * scale;
        for (Source other : sources) {
            if (Math.abs(other.age - age) > 18 || other.radius < radius * 0.8F) continue;
            double overlap = Math.min(radius, other.radius);
            if (other.center.distanceToSqr(center) <= overlap * overlap) covering++;
        }
        sources.add(new Source(center, age, radius));
        if (covering == 0) return Slice.FULL;
        // Diminishing additional layers, with distinct jets and sectors at
        // every epicentre. Sixteen colocated impacts cost about 2.66 layers.
        int stride = Math.min(32, covering * 2);
        return new Slice(Math.floorMod(Long.hashCode(seed), stride), stride);
    }
}
