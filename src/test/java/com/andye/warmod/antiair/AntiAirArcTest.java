package com.andye.warmod.antiair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class AntiAirArcTest {
    @Test
    void highInterceptLeavesTheShaftVerticallyAndBanksWithoutStopping() {
        Vec3 start = new Vec3(3580.5, 64, 2700.5);
        Vec3 top = start.add(0, AntiAirConstants.VERTICAL_ASCENT_ABOVE_SEA_OR_LAUNCH_BLOCKS, 0);
        Vec3 meeting = new Vec3(3499.5, 1218, 2182.5);
        int boost = AntiAirConstants.BOOST_TICKS;
        int ignition = 10;
        for (int tick = 0; tick <= ignition + boost; tick++) {
            Vec3 p = AntiAirTrajectory.boostPosition(start, top, Vec3.ZERO, ignition, boost, tick);
            assertEquals(start.x, p.x);
            assertEquals(start.z, p.z);
        }
        var route = AntiAirInterceptSolver.rawRoute(top, meeting, 257);
        assertEquals(top, route.position(0));
        Vec3 previous = AntiAirTrajectory.boostVelocity(start, top, Vec3.ZERO, ignition, boost, ignition + boost);
        assertEquals(0, previous.distanceTo(route.velocity(0)), 1e-8);
        for (int tick = 1; tick <= route.durationTicks(); tick++) {
            Vec3 v = route.velocity(tick);
            assertTrue(v.length() > 0.5);
            assertTrue(v.length() <= AntiAirConstants.MAXIMUM_INTERCEPTOR_SPEED_BLOCKS_PER_TICK);
            assertTrue(previous.normalize().dot(v.normalize()) > Math.cos(Math.toRadians(2)));
            previous = v;
        }
        assertEquals(meeting, route.position(route.durationTicks()));
    }
}
