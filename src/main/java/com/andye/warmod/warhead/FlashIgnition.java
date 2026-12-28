package com.andye.warmod.warhead;

import com.andye.warmod.fire.FireFuelProfile;
import com.andye.warmod.fire.FireSimulationManager;
import com.andye.warmod.fire.FireSurfaceAnchor;
import com.andye.warmod.item.component.FireDebugConfig;
import java.util.ArrayDeque;
import java.util.Iterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

/** Surface flash for the custom fire system. Candidate extraction runs on
 * snapshot workers. Only the final visibility check touches the live world. */
final class FlashIgnition {
    static final int PER_CHUNK = 96;
    private static final int MAX_PATCHES = 512;
    private static final int MAX_PROBES = 2048;
    private static final int WINDOW_TICKS = 24;
    private final ArrayDeque<Iterator<BlockPos>> chunks = new ArrayDeque<>();
    private final ArrayDeque<Iterator<PreparedChunkPlan.ScorchSite>> walls = new ArrayDeque<>();
    private int probes;
    private int lit;
    private int published;
    private boolean closed;
    private int lastRequest = -3;
    private int sampledAge = -1;

    static boolean candidate(int flags, double distance, double radius, long hash) {
        int wood = WarheadSnapshotFlags.LOG | WarheadSnapshotFlags.PLANK | WarheadSnapshotFlags.WOOD_DETAIL;
        int excluded = WarheadSnapshotFlags.NATURAL_TREE | WarheadSnapshotFlags.FLUID
            | WarheadSnapshotFlags.INDESTRUCTIBLE;
        if ((flags & wood) == 0 || (flags & excluded) != 0 || distance >= radius) return false;
        double fade = Math.min(1, (1 - distance / radius) * 3.6);
        return NuclearPolicyHash.unit(hash) < 0.88 * fade;
    }

    static boolean scorchCandidate(int flags, double fraction, long hash) {
        int excluded = WarheadSnapshotFlags.INDESTRUCTIBLE | WarheadSnapshotFlags.FLUID
            | WarheadSnapshotFlags.SEMANTIC;
        return (flags & WarheadSnapshotFlags.TERRACOTTA) != 0 && (flags & excluded) == 0
            && fraction < 0.90 && (fraction <= 0.68
                || NuclearPolicyHash.unit(hash) < (0.90 - fraction) / 0.22);
    }

    // A close-up chunk may have been visited in the flash tick already.
    private final LongOpenHashSet scheduled = new LongOpenHashSet();

    void enqueue(PreparedChunkPlan chunk) {
        if (closed || chunk == null || chunk.flashSurfaces().isEmpty() && chunk.scorchSites().isEmpty()
            || !scheduled.add(chunk.chunk().pack())) return;
        if (!chunk.flashSurfaces().isEmpty()) chunks.addLast(chunk.flashSurfaces().iterator());
        if (!chunk.scorchSites().isEmpty()) walls.addLast(chunk.scorchSites().iterator());
    }

    boolean finished() { return chunks.isEmpty() && walls.isEmpty(); }

    void advance(ServerLevel level, Vec3 origin, double radius, long seed, int age, long deadline) {
        if (closed || finished() || age == sampledAge) return;
        sampledAge = age;
        long limit = Math.min(deadline, System.nanoTime() + 1_500_000L);
        Vec3 light = origin.add(0, Math.max(6, radius * 0.48), 0);
        Sight sight = new Sight(level);
        for (int i = 0; i < 128 && !finished(); i++) {
            if (lit >= MAX_PATCHES) chunks.clear();
            if (finished() || probes >= MAX_PROBES || age >= WINDOW_TICKS) {
                walls.clear();
                chunks.clear();
                closed = true;
                break;
            }
            // Guarantee a small first sample even on a cold JVM. Each
            // candidate is local, preselected, and checked without loading.
            if ((age != 0 || probes >= 12 || lit >= 3) && System.nanoTime() >= limit) break;
            // Share the existing ray budget. Give timber the first samples
            // so a terrace cannot delay the first visible flames.
            if (chunks.isEmpty() || (!walls.isEmpty() && (probes & 1) != 0)) {
                var sites = walls.removeFirst();
                var site = sites.next();
                if (sites.hasNext()) walls.addLast(sites);
                probes++;
                BlockPos wall = site.position();
                var chunk = sight.chunk(wall);
                if (chunk == null || Block.getId(chunk.getBlockState(wall)) != site.expected()) continue;
                Vec3 cell = Vec3.atCenterOf(wall);
                if (age > 0 && age >= WarheadVisualMath.nuclearArrivalTick(cell.distanceTo(origin))) continue;
                if (exposedFace(cell, light, sight) == null) continue;
                var charred = Blocks.DYED_TERRACOTTA.pick(site.blackened() ? DyeColor.BLACK : DyeColor.GRAY);
                level.setBlock(wall, charred.defaultBlockState(), Block.UPDATE_CLIENTS
                    | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
                continue;
            }
            var cells = chunks.removeFirst();
            BlockPos host = cells.next();
            if (cells.hasNext()) chunks.addLast(cells);
            probes++;
            if (!sight.fuel(host)) continue;
            Vec3 center = Vec3.atCenterOf(host);
            // A parcel hidden from the original pulse must not become a
            // flash ignition when a later pressure mutation removes cover.
            if (age > 0 && age >= WarheadVisualMath.nuclearArrivalTick(center.distanceTo(origin))) continue;
            Direction face = exposedFace(center, light, sight);
            if (face == null) continue;
            long hash = seed ^ host.asLong();
            float heat = (float)(0.76 + 0.23 * NuclearPolicyHash.unit(hash ^ 0x464C414D45L));
            lit += FireSimulationManager.igniteSurfaceNuclear(level, FireSurfaceAnchor.center(host, face),
                new FireDebugConfig(heat, 1), hash);
        }
        // Publish the first hot faces in this tick, then coalesce the rest.
        // Crater embers use the regular network cadence.
        if (lit > published && (published == 0 || age - lastRequest >= 3 || chunks.isEmpty())) {
            FireSimulationManager.publishFlash(level, published == 0);
            published = lit;
            lastRequest = age;
        }
    }

    interface Obstruction { boolean blocked(BlockPos cell); }

    static Direction exposedFace(Vec3 center, Vec3 light, Obstruction sight) {
        Vec3 delta = light.subtract(center);
        Direction x = delta.x > 0 ? Direction.EAST : Direction.WEST;
        Direction z = delta.z > 0 ? Direction.SOUTH : Direction.NORTH;
        boolean alongX = Math.abs(delta.x) >= Math.abs(delta.z);
        Direction first = alongX ? x : z;
        Direction second = alongX ? z : x;
        if (visible(center, first, light, sight)) return first;
        if (visible(center, Direction.UP, light, sight)) return Direction.UP;
        return visible(center, second, light, sight) ? second : null;
    }

    private static boolean visible(Vec3 center, Direction face, Vec3 light, Obstruction sight) {
        Vec3 normal = Vec3.atLowerCornerOf(face.getUnitVec3i());
        if (light.subtract(center).dot(normal) <= 0.5) return false;
        Vec3 start = center.add(normal.scale(0.501));
        return BlockGetter.traverseBlocks(start, light, sight,
            (ray, cell) -> ray.blocked(cell) ? Boolean.FALSE : null, ignored -> Boolean.TRUE);
    }

    private static final class Sight implements Obstruction {
        private final ServerLevel level;
        private LevelChunk current;
        Sight(ServerLevel level) { this.level = level; }

        private LevelChunk chunk(BlockPos p) {
            int x = p.getX() >> 4, z = p.getZ() >> 4;
            if (current == null || current.getPos().x() != x || current.getPos().z() != z)
                current = level.getChunkSource().getChunkNow(x, z);
            return current;
        }

        boolean fuel(BlockPos host) {
            var loaded = chunk(host);
            if (loaded == null) return false;
            var state = loaded.getBlockState(host);
            return state.getFluidState().isEmpty() && FireFuelProfile.of(state) == FireFuelProfile.MEDIUM;
        }

        public boolean blocked(BlockPos p) {
            var loaded = chunk(p);
            if (loaded == null) return true;
            var state = loaded.getBlockState(p);
            return !state.isAir() && (state.blocksMotion() || !state.getFluidState().isEmpty());
        }
    }
}
