package com.andye.warmod.civildefence;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Placement, support and cached shapes for a model whose base lies on local y=0. */
public final class SurfaceMount {
    private final VoxelShape[][] shapes = new VoxelShape[AttachFace.values().length][Direction.values().length];

    public SurfaceMount(VoxelShape floorShape) {
        for (AttachFace face : AttachFace.values()) for (Direction facing : Direction.Plane.HORIZONTAL) {
            VoxelShape result = Shapes.empty();
            for (var box : floorShape.toAabbs()) {
                double[] min = {1, 1, 1}, max = {0, 0, 0};
                for (double x : new double[]{box.minX, box.maxX})
                    for (double y : new double[]{box.minY, box.maxY})
                        for (double z : new double[]{box.minZ, box.maxZ}) {
                            double[] point = transform(x, y, z, face, facing);
                            for (int i = 0; i < 3; i++) {
                                min[i] = Math.min(min[i], point[i]);
                                max[i] = Math.max(max[i], point[i]);
                            }
                        }
                result = Shapes.or(result, Shapes.box(min[0], min[1], min[2], max[0], max[1], max[2]));
            }
            shapes[face.ordinal()][facing.ordinal()] = result.optimize();
        }
    }

    public VoxelShape shape(AttachFace face, Direction facing) { return shapes[face.ordinal()][facing.ordinal()]; }

    private static double[] transform(double x, double y, double z, AttachFace face, Direction facing) {
        // Java blockstate rotations apply negative X first, then negative Y, around the block centre.
        double mountedY = face == AttachFace.FLOOR ? y : face == AttachFace.WALL ? z : 1-y;
        double mountedZ = face == AttachFace.FLOOR ? z : face == AttachFace.WALL ? 1-y : 1-z;
        return switch (facing) {
            case EAST -> new double[]{1-mountedZ, mountedY, x};
            case SOUTH -> new double[]{1-x, mountedY, 1-mountedZ};
            case WEST -> new double[]{mountedZ, mountedY, 1-x};
            default -> new double[]{x, mountedY, mountedZ};
        };
    }

    public static AttachFace attachment(Direction clickedFace) {
        return clickedFace == Direction.UP ? AttachFace.FLOOR : clickedFace == Direction.DOWN ? AttachFace.CEILING : AttachFace.WALL;
    }

    public static Direction facing(Direction clickedFace, Direction playerFacing) {
        return clickedFace.getAxis().isVertical() ? playerFacing.getOpposite() : clickedFace;
    }

    public static Direction outward(AttachFace face, Direction facing) {
        return face == AttachFace.FLOOR ? Direction.UP : face == AttachFace.CEILING ? Direction.DOWN : facing;
    }

    public static boolean supported(LevelReader level, BlockPos pos, AttachFace face, Direction facing) {
        Direction outward = outward(face, facing);
        BlockPos support = pos.relative(outward.getOpposite());
        return level.getBlockState(support).isFaceSturdy(level, support, outward);
    }
}
