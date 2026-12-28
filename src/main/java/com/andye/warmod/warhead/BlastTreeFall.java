package com.andye.warmod.warhead;

import com.mojang.math.Transformation;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Short, rigid trunk falls. Only nearby observers need interpolated displays. */
final class BlastTreeFall {
    private static final int MAX_HEIGHT = 11;
    private static final int DURATION = 20;
    private static final int STEP = 3;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final Map<ServerLevel, Active> ACTIVE = new IdentityHashMap<>();
    private static final class Active {
        final ArrayList<Fall> falls = new ArrayList<>();
        int attempted, felled, probes;
    }

    private BlastTreeFall() {}

    static void radial(ServerLevel level, Vec3 center, List<PreparedChunkPlan.TreeSite> candidates) {
        Active active = ACTIVE.computeIfAbsent(level, ignored -> new Active());
        for (var candidate : candidates) {
            if (active.felled >= 5 || active.attempted >= 32) break;
            active.attempted++;
            var state = level.getBlockState(candidate.root());
            if (Block.getId(state) == candidate.expected()) {
                tryFall(level, active, center, candidate.root(), state);
            }
        }
    }

    // Conventional impacts have no prepared vegetation mask. Sample the height map
    // just outside the crater, skipping unloaded columns and the canopy itself.
    static void conventional(ServerLevel level, Vec3 center, double radius, long seed) {
        Active active = ACTIVE.computeIfAbsent(level, ignored -> new Active());
        int limit = active.felled + (radius < 10 ? 1 : 3);
        double offset = NuclearPolicyHash.unit(seed) * Math.TAU;
        for (int i = 0; i < 192 && active.probes < 384 && active.felled < Math.min(5, limit); i++) {
            active.probes++;
            double bearing = offset + i * 2.399963;
            double distance = radius + 2 + (4 + radius * 0.6) * NuclearPolicyHash.unit(seed + i);
            int x = (int)Math.floor(center.x + Math.cos(bearing) * distance);
            int z = (int)Math.floor(center.z + Math.sin(bearing) * distance);
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) continue;
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15);
            if (Math.abs(center.y - y) > distance + MAX_HEIGHT) continue;
            BlockPos root = new BlockPos(x, y, z);
            BlockState state = chunk.getBlockState(root);
            if (!vertical(state)) continue;
            for (int j = 1; j < MAX_HEIGHT && chunk.getBlockState(root.below()) == state; j++) {
                root = root.below();
            }
            if (Math.abs(center.y - root.getY()) <= radius + 6) tryFall(level, active, center, root, state);
        }
    }

    static Direction away(double x, double z) {
        if (Math.abs(x) > Math.abs(z)) return x > 0 ? Direction.EAST : Direction.WEST;
        return z > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static boolean vertical(BlockState state) {
        return state.is(BlockTags.LOGS) && state.hasProperty(BlockStateProperties.AXIS)
            && state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y && !state.hasBlockEntity();
    }

    private static boolean leaves(BlockState state) {
        return state.is(BlockTags.LEAVES) && state.hasProperty(BlockStateProperties.PERSISTENT)
            && !state.getValue(BlockStateProperties.PERSISTENT);
    }

    private static boolean clear(BlockState state) {
        return state.isAir() || state.is(Blocks.SNOW) || state.is(Blocks.SHORT_GRASS)
            || state.is(Blocks.FERN) || leaves(state);
    }

    private static void tryFall(ServerLevel level, Active active, Vec3 center, BlockPos root, BlockState log) {
        if (!vertical(log)) return;
        var soil = level.getBlockState(root.below());
        if (!soil.is(BlockTags.DIRT) && !soil.is(Blocks.GRASS_BLOCK) && !soil.is(Blocks.PODZOL)
            && !soil.is(Blocks.MYCELIUM)) return;
        int height = 1, crown = 0;
        while (height <= MAX_HEIGHT && level.getBlockState(root.above(height)) == log) height++;
        if (height < 4 || height > MAX_HEIGHT || !leaves(level.getBlockState(root.above(height)))) return;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos column = root.relative(side);
            if (!level.hasChunkAt(column)) return;
            for (int i = 0; i < height; i++) {
                BlockState neighbor = level.getBlockState(column.above(i));
                if (leaves(neighbor) && i >= height - 3) crown++;
                if (!clear(neighbor)) return;
            }
        }
        if (crown < 3) return;
        Direction dir = away(root.getX() + 0.5 - center.x, root.getZ() + 0.5 - center.z);
        int length = height - 1;
        // Require a clear sweep and continuous supporting ground. Do not tunnel
        // through walls or lay a suspended beam across a hollow.
        for (int i = 1; i <= length; i++) {
            BlockPos base = root.relative(dir, i);
            if (!level.hasChunkAt(base) || !support(level.getBlockState(base.below()))) return;
            int top = (int)Math.ceil(Math.sqrt(height * height - i * i));
            for (int y = 0; y <= top; y++) if (!clear(level.getBlockState(base.above(y)))) return;
        }
        boolean nearby = active.falls.size() < 10
            && level.players().stream().anyMatch(player -> player.distanceToSqr(Vec3.atCenterOf(root)) < 96 * 96);
        // Let natural leaves recompute their distance from remaining logs.
        for (int i = length; i > 0; i--) level.setBlock(root.above(i), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        active.felled++;
        Fall fall = new Fall(root, dir, log, length, level.getGameTime(), new ArrayList<>());
        if (!nearby) {
            fall.settle(level);
            return;
        }
        for (int i = 1; i <= length; i++) {
            var display = new Segment(level);
            display.setPos(root.getX() + 0.5, root.getY(), root.getZ() + 0.5);
            display.setWidth(height * 2);
            display.setHeight(height);
            display.setBlockState(log);
            display.setTransformation(pose(dir, i, 0));
            if (!level.addFreshEntity(display)) {
                fall.settle(level);
                return;
            }
            fall.pieces.add(display);
        }
        active.falls.add(fall);
    }

    private static boolean support(BlockState state) {
        return state.isSolidRender() && !state.is(BlockTags.LOGS) && !state.hasBlockEntity();
    }

    private static final class Segment extends Display.BlockDisplay {
        Segment(ServerLevel level) { super(EntityTypes.BLOCK_DISPLAY, level); }
        @Override public boolean shouldBeSaved() { return false; }
    }

    static Transformation pose(Direction dir, int segment, double progress) {
        float dx = dir.getStepX(), dz = dir.getStepZ();
        float angle = (float)(Math.PI * 0.5 * progress * (0.26 + 0.74 * progress));
        Quaternionf rotation = new Quaternionf().rotationAxis(angle, dz, 0f, -dx);
        Vector3f corner = rotation.transform(new Vector3f(-0.5f, segment - 0.5f, -0.5f));
        corner.y += 0.5f;
        return new Transformation(corner, rotation, new Vector3f(1f), new Quaternionf());
    }

    private record Fall(BlockPos root, Direction dir, BlockState log, int length, long start,
                        List<Segment> pieces) {
        boolean update(ServerLevel level) {
            int age = (int)(level.getGameTime() - start);
            if (age >= DURATION || age < 0) {
                settle(level);
                return true;
            }
            // Allow one tick for the upright pose to reach tracking clients.
            if (age > 0 && (age - 1) % STEP == 0) {
                int step = Math.min(STEP, DURATION - age);
                for (int i = 0; i < pieces.size(); i++) {
                    Segment d = pieces.get(i);
                    d.setTransformationInterpolationDuration(step);
                    d.setTransformationInterpolationDelay(0);
                    d.setTransformation(pose(dir, i + 1, (age + step) / (double)DURATION));
                }
            }
            return false;
        }

        void settle(ServerLevel level) {
            pieces.forEach(Segment::discard);
            BlockState horizontal = log.setValue(BlockStateProperties.AXIS, dir.getAxis());
            for (int i = 1; i <= length; i++) {
                BlockPos target = root.relative(dir, i);
                if (!level.hasChunkAt(target) || !clear(level.getBlockState(target))
                    || !support(level.getBlockState(target.below()))) break;
                level.setBlock(target, horizontal, FLAGS);
            }
        }
    }

    static void tick(ServerLevel level) {
        Active active = ACTIVE.get(level);
        if (active == null) return;
        active.falls.removeIf(fall -> fall.update(level));
        if (active.falls.isEmpty()) ACTIVE.remove(level);
        else active.attempted = active.felled = active.probes = 0;
    }

    static void clear(ServerLevel level) {
        Active active = ACTIVE.remove(level);
        if (active != null) active.falls.forEach(fall -> fall.settle(level));
    }
}
