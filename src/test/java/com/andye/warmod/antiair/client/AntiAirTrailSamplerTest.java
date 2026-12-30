package com.andye.warmod.antiair.client;

import static org.junit.jupiter.api.Assertions.*;

import com.andye.warmod.antiair.AntiAirFlightPhase;
import com.andye.warmod.antiair.AntiAirLaunchMode;
import com.andye.warmod.antiair.AntiAirMissileVariant;
import com.andye.warmod.antiair.network.ClientboundAntiAirLaunchPayload;
import com.andye.warmod.antiair.network.ClientboundAntiAirPhasePayload;
import com.andye.warmod.antiair.network.ClientboundAntiAirRouteLockPayload;
import com.andye.warmod.icbm.client.render.IcbmLongRangeRenderContext.Lod;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class AntiAirTrailSamplerTest {
    @Test void aMissLeavesExhaustOnTheOldRouteAndAFadingUnpoweredWake() {
        UUID interceptor = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        var state = new AntiAirVisualState(new ClientboundAntiAirLaunchPayload(interceptor, null,
            AntiAirMissileVariant.MK_I, target, Vec3.ZERO, new Vec3(0, 150, 0), Vec3.ZERO,
            AntiAirLaunchMode.TRACKED_INTERCEPT, 0, 10, 80, 1, 1, false));
        var end = new Vec3(300, 450, 0);
        state.lock(new ClientboundAntiAirRouteLockPayload(interceptor, target,
            new Vec3(0, 310, 0), new Vec3(170, 430, 0), end, 120, 15, 90));
        Vec3 before = state.position(190, .5);
        var oldVelocity = state.velocity(190, .5);
        var velocity = new Vec3(3, 0, 0);
        state.phase(new ClientboundAntiAirPhasePayload(interceptor, AntiAirFlightPhase.FALLBACK,
            210, end, velocity));
        assertEquals(before, state.position(230, -39.5));
        assertEquals(oldVelocity, state.velocity(230, -39.5));
        assertEquals(end, state.position(210, 0));
        assertTrue(state.position(230, 0).x > end.x);
        var wake = AntiAirTrailSampler.sample(state, 230, 0, Lod.FAR);
        assertEquals(0, wake.getFirst().exhaust());
        assertTrue(wake.stream().anyMatch(point -> point.exhaust() > 0 && point.opacity() > 0));
        assertTrue(AntiAirTrailSampler.sample(state, 340, 0, Lod.FAR).isEmpty());
    }
}
