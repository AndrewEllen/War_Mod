package com.andye.warmod.fire;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Visits each crossed voxel once, with its actual entry face for landing ignition. */
final class EmberVoxelTraversal {
    interface Contact { boolean stop(BlockPos position, Direction entryFace); }
    private EmberVoxelTraversal() { }

    static boolean trace(Vec3 from, Vec3 to, Contact contact) {
        int x = (int)Math.floor(from.x), y = (int)Math.floor(from.y), z = (int)Math.floor(from.z);
        int endX = (int)Math.floor(to.x), endY = (int)Math.floor(to.y), endZ = (int)Math.floor(to.z);
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        int sx = Double.compare(dx, 0), sy = Double.compare(dy, 0), sz = Double.compare(dz, 0);
        Direction face = Math.abs(dy) >= Math.max(Math.abs(dx), Math.abs(dz))
            ? (sy > 0 ? Direction.DOWN : Direction.UP)
            : Math.abs(dx) >= Math.abs(dz) ? (sx > 0 ? Direction.WEST : Direction.EAST)
            : (sz > 0 ? Direction.NORTH : Direction.SOUTH);
        if (contact.stop(new BlockPos(x, y, z), face)) return true;
        double tx = boundary(from.x, x, dx), ty = boundary(from.y, y, dy), tz = boundary(from.z, z, dz);
        double ix = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx);
        double iy = dy == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dy);
        double iz = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        // The wind engine caps speed at 2.5 blocks/tick. Twelve crossings also
        // bound malformed restored velocities without requesting unloaded chunks.
        for (int count = 0; count < 12; count++) {
            if (x == endX && y == endY && z == endZ) return false;
            double t = Math.min(tx, Math.min(ty, tz));
            if (t > 1) return false;
            if (tx <= ty && tx <= tz) {
                x += sx; tx += ix; face = sx > 0 ? Direction.WEST : Direction.EAST;
            } else if (ty <= tz) {
                y += sy; ty += iy; face = sy > 0 ? Direction.DOWN : Direction.UP;
            } else {
                z += sz; tz += iz; face = sz > 0 ? Direction.NORTH : Direction.SOUTH;
            }
            if (contact.stop(new BlockPos(x, y, z), face)) return true;
        }
        return true; // Retire an excessive path rather than tunnelling past its sweep.
    }

    private static double boundary(double origin, int cell, double delta) {
        return delta == 0 ? Double.POSITIVE_INFINITY
            : ((delta > 0 ? cell + 1 : cell) - origin) / delta;
    }
}
