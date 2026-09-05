package com.andye.warmod.civildefence;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.shapes.Shapes;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SurfaceMountTest {
    @Test void clickedSurfaceDeterminesMountInsteadOfPlayerLookDirection() {
        for (Direction clicked : Direction.values()) for (Direction player : Direction.Plane.HORIZONTAL) {
            AttachFace face = SurfaceMount.attachment(clicked);
            Direction facing = SurfaceMount.facing(clicked, player);
            assertEquals(clicked, SurfaceMount.outward(face, facing));
            assertTrue(facing.getAxis().isHorizontal());
        }
        assertEquals(AttachFace.FLOOR, SurfaceMount.attachment(Direction.UP));
        assertEquals(AttachFace.CEILING, SurfaceMount.attachment(Direction.DOWN));
    }

    @Test void baseRemainsFlushWithEverySupportingSurface() {
        var mount = new SurfaceMount(Shapes.box(0, 0, 0, 1, .125, 1));
        for (AttachFace face : AttachFace.values()) for (Direction facing : Direction.Plane.HORIZONTAL) {
            var box = mount.shape(face, facing).bounds();
            switch (SurfaceMount.outward(face, facing)) {
                case UP -> { assertEquals(0, box.minY); assertEquals(.125, box.maxY); }
                case DOWN -> { assertEquals(.875, box.minY); assertEquals(1, box.maxY); }
                case NORTH -> { assertEquals(.875, box.minZ); assertEquals(1, box.maxZ); }
                case SOUTH -> { assertEquals(0, box.minZ); assertEquals(.125, box.maxZ); }
                case EAST -> { assertEquals(0, box.minX); assertEquals(.125, box.maxX); }
                case WEST -> { assertEquals(.875, box.minX); assertEquals(1, box.maxX); }
            }
        }
    }

    @Test void wallAndCeilingShapesDoNotKeepTheFloorHeightBounds() {
        var mount = new SurfaceMount(Shapes.box(3.0/16, 0, 3.0/16, 13.0/16, 11.64/16, 13.0/16));
        var ceiling = mount.shape(AttachFace.CEILING, Direction.NORTH).bounds();
        assertEquals(1-11.64/16, ceiling.minY, 1e-8);
        assertEquals(1, ceiling.maxY);
        var north = mount.shape(AttachFace.WALL, Direction.NORTH).bounds();
        assertEquals(3.0/16, north.minY);
        assertEquals(13.0/16, north.maxY);
        assertEquals(1-11.64/16, north.minZ, 1e-8);
        assertEquals(1, north.maxZ);
    }
}
