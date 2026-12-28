package com.andye.warmod.warhead.client.render;

import com.andye.warmod.warhead.WarheadVisualMath;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** A small, read-only patch of the top water surface. Some renderers leave
 * the depth of the lake bed in the main buffer. Use the fluid plane and the
 * exact shoreline mask, never the colour or the height of the lake bed. */
final class BlastWaterSurface {
    static final int SIZE = 96;
    static final float DRY = -65536;
    static final float DECAY_TICKS = 46;
    private static final double EXTENT = SIZE * 0.71;
    private static Patch cached;
    private static WeakReference<ClientLevel> owner = new WeakReference<>(null);

    record Patch(int x, int z, long tick, float plane, float[] water) {}
    record Pulse(Vec3 source, float radius, float speed, float reach, float strength) {
        double ageAt(double distance) {
            return (radius - distance) / speed;
        }
    }

    private BlastWaterSurface() {}

    static void clear() {
        cached = null;
        owner.clear();
    }

    /** Keep propagating the clock past the radius limit for the settling wake.
     * A negative speed reverses both the leading edge and the travelling ripples. */
    static Pulse pulse(Vec3 source, double age, float scale, double reach, boolean nuclear) {
        if (!(age >= 0) || !(reach > 0)) return null;
        double radius = age * WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
        double speed = WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
        double distance = source.length();
        if (distance > reach + EXTENT) return null;
        double strength = (nuclear ? 1.0 : 0.68) * Math.min(1, scale);
        if (nuclear && age >= WarheadVisualMath.nuclearReturnWaveStartTicks(scale)) {
            double inward = -reach / WarheadVisualMath.nuclearReturnWaveDurationTicks(scale);
            double r = reach + inward * (age - WarheadVisualMath.nuclearReturnWaveStartTicks(scale));
            if (r < distance + EXTENT) {
                radius = r;
                speed = inward;
                strength *= 0.21;
            }
        }
        double elapsed = (radius - distance) / speed;
        double margin = EXTENT / Math.abs(speed);
        if (elapsed < -margin || elapsed > DECAY_TICKS + margin) return null;
        return new Pulse(source, (float)radius, (float)speed, (float)reach, (float)strength);
    }

    static Patch sample(ClientLevel level, Vec3 eye, long tick) {
        int x0 = (Mth.floor(eye.x) & ~15) - SIZE / 2 + 8;
        int z0 = (Mth.floor(eye.z) & ~15) - SIZE / 2 + 8;
        if (owner.get() != level || cached == null || cached.x != x0 || cached.z != z0
                || tick < cached.tick || tick - cached.tick >= 10) {
            owner = new WeakReference<>(level);
            cached = scan(level, x0, z0, tick, eye);
        }
        return cached.plane == DRY ? null : cached;
    }

    private static Patch scan(ClientLevel level, int x0, int z0, long tick, Vec3 eye) {
        float[] map = new float[SIZE * SIZE];
        Arrays.fill(map, DRY);
        var pos = new BlockPos.MutableBlockPos();
        float plane = DRY;
        double nearest = Double.POSITIVE_INFINITY;
        var chunks = level.getChunkSource();
        for (int cz = z0 >> 4; cz <= (z0 + SIZE - 1) >> 4; cz++) {
            for (int cx = x0 >> 4; cx <= (x0 + SIZE - 1) >> 4; cx++) {
                var chunk = chunks.getChunkNow(cx, cz);
                if (chunk == null) continue;
                int endX = Math.min(x0 + SIZE, (cx + 1) * 16);
                int endZ = Math.min(z0 + SIZE, (cz + 1) * 16);
                for (int z = Math.max(z0, cz * 16); z < endZ; z++) {
                    for (int x = Math.max(x0, cx * 16); x < endX; x++) {
                        int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                        if (top < level.getMinY()) continue;
                        var state = chunk.getBlockState(pos.set(x, top, z));
                        var fluid = state.getFluidState();
                        if (!fluid.is(FluidTags.WATER) || state.blocksMotion()) continue;
                        float y = top + fluid.getOwnHeight();
                        if (y >= eye.y) continue;
                        map[(z - z0) * SIZE + x - x0] = y;
                        double distance = eye.distanceToSqr(x + 0.5, y, z + 0.5);
                        if (distance < nearest) {
                            plane = y;
                            nearest = distance;
                        }
                    }
                }
            }
        }
        return new Patch(x0, z0, tick, plane, map);
    }
}
