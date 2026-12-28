package com.andye.warmod.fire;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class EmberFlightTest {
    @Test void hotEmbersRiseThenCoolAndLandDownwindBeforeTheyExpire() {
        for (int lifetime : new int[] {120, 200, 280}) for (long seed = 0; seed < 20; seed++) {
            Vec3 position = new Vec3(0, 0.155, 0), velocity = new Vec3(0.6, 0.25, 0);
            double peak = 0;
            int tick;
            for (tick = 1; tick <= lifetime; tick++) {
                velocity = FireSimulationManager.stepEmberVelocity(velocity, new Vec3(0.4, 0, 0),
                    seed, 0, tick, tick / (double)lifetime);
                position = position.add(velocity); peak = Math.max(peak, position.y);
                if (position.y <= 0) break;
            }
            assertTrue(peak > 1.5 && peak < 5);
            assertTrue(tick < lifetime, "Ember must reach level-ground fuel before expiry");
            assertTrue(position.x > 10, "Wind must carry a cooled ember across a meaningful gap");
        }
    }
    @Test void landingFaceFollowsTheCrossedSurfaceEvenWhenWindIsFasterThanDescent() {
        var hits = new ArrayList<Direction>();
        assertTrue(EmberVoxelTraversal.trace(new Vec3(0.2, 1.1, 0.5), new Vec3(0.7, 0.95, 0.5),
            (block, face) -> { if (block.getY() == 0) { hits.add(face); return true; } return false; }));
        assertEquals(java.util.List.of(Direction.UP), hits);
    }
    @Test void fastPathsCannotSkipAThinFuelOrWaterVoxelAndAirIsVisitedOnlyOnce() {
        var visits = new ArrayList<BlockPos>();
        assertTrue(EmberVoxelTraversal.trace(new Vec3(-0.2, 2.5, 0.5), new Vec3(3.2, 2.5, 0.5),
            (block, face) -> { visits.add(block); return block.getX() == 1; }));
        assertEquals(java.util.List.of(new BlockPos(-1, 2, 0), new BlockPos(0, 2, 0), new BlockPos(1, 2, 0)), visits);
        visits.clear();
        assertFalse(EmberVoxelTraversal.trace(new Vec3(0.5, 0.5, 0.5), new Vec3(0, 0.5, 0.5),
            (block, face) -> { visits.add(block); return false; }));
        assertEquals(java.util.List.of(BlockPos.ZERO), visits);
    }
}
