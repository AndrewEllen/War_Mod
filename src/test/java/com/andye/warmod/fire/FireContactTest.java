package com.andye.warmod.fire;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class FireContactTest {
    @Test
    void spreadEntersNearTheCornerAndAdvancesAcrossTheFace() {
        BlockPos host = new BlockPos(-3, 8, 4);
        var entry = FireSurfaceAnchor.contact(host, Direction.UP, new Vec3(-3.12, 9, 4.10));
        assertEquals(0, entry.key().gridU());
        assertEquals(0, entry.key().gridV());
        assertEquals(1, entry.localY());
        assertNotEquals(FireSurfaceAnchor.center(host, Direction.UP).key(), entry.key());
        assertEquals(1, entry.gridOffset(1, 0).key().gridU());
    }

    @Test
    void emberUsesIntersectionRatherThanEndOfStep() {
        var contact = FireSurfaceAnchor.landing(BlockPos.ZERO, Direction.EAST,
            new Vec3(1.2, 0.1, 0.2), new Vec3(0.2, 0.6, 0.8));
        assertEquals(1, contact.localX());
        assertEquals(0.2, contact.localY(), 1e-5);
        assertEquals(0.32, contact.localZ(), 1e-5);
    }
}
