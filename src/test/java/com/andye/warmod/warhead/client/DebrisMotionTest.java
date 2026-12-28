package com.andye.warmod.warhead.client;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class DebrisMotionTest {
    @Test
    void reboundLosesEnergyAndStopsAfterTwoGroundContacts() {
        var falling = new Vec3(0.8, -2, 0.5);
        var first = ClientDebrisBatchManager.rebound(falling, 1, 0);
        var second = ClientDebrisBatchManager.rebound(new Vec3(first.x, -first.y, first.z), 1, 1);
        assertTrue(first.x > 0 && first.y > 0 && first.length() < falling.length());
        assertTrue(second.y > 0 && second.length() < first.length());
        assertTrue(ClientDebrisBatchManager.rebound(falling, 12, 0).y < first.y);
        assertEquals(Vec3.ZERO, ClientDebrisBatchManager.rebound(falling, 1, 2));
        assertEquals(Vec3.ZERO, ClientDebrisBatchManager.rebound(first, 1, 0));
        assertEquals(Vec3.ZERO, ClientDebrisBatchManager.rebound(new Vec3(1, -0.02, 0), 1, 0));
    }

    @Test
    void restingBlocksStopEmittingAndOldSnapshotsStayStable() {
        var wake = new ClientDebrisBatchManager.Wake(0);
        Vec3 origin = new Vec3(142, 64, 37);
        Vec3 falling = new Vec3(0.8, -1.5, 0.1);
        for (int t = 0; t < 80; t++) {
            wake.expire(t);
            wake.shed(t, origin, falling.scale(t), falling, 160);
            assertTrue(wake.snapshot().size() <= ClientDebrisBatchManager.TRAIL_TICKS / 2);
        }
        var flying = wake.snapshot();
        var last = flying.getLast();
        assertEquals(origin.add(falling.scale(last.tick())), last.position());
        assertEquals(falling, last.velocity());
        wake.expire(90);
        assertSame(last, wake.snapshot().getLast());
        assertTrue(flying.size() > wake.snapshot().size());
        wake.expire(80 + ClientDebrisBatchManager.TRAIL_TICKS);
        assertTrue(wake.snapshot().isEmpty());
        assertSame(last, flying.getLast());
        wake.shed(120, origin, Vec3.ZERO, Vec3.ZERO, 160);
        wake.shed(150, origin, Vec3.ZERO, falling, 160);
        assertTrue(wake.snapshot().isEmpty());
    }
}
