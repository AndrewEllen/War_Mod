package com.andye.warmod.icbm.client;

import static org.junit.jupiter.api.Assertions.*;
import com.andye.warmod.icbm.*;
import com.andye.warmod.icbm.client.render.IcbmLongRangeTransform;
import com.andye.warmod.icbm.network.ClientboundIcbmGuidanceUpdatePayload;
import com.andye.warmod.warhead.*;
import com.andye.warmod.warhead.client.WarheadVisualState;
import com.andye.warmod.warhead.network.ClientboundWarheadTimingCorrectionPayload;
import com.andye.warmod.warhead.network.WarheadNetworkState;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class IcbmTrailPersistenceTest {
    private IcbmVisualState state() {
        var flight = new IcbmFlightPlan(UUID.randomUUID(), UUID.randomUUID(),
            new Vec3(0, 64, 0), new Vec3(0, 704, 0), new Vec3(10_000, 544, 0),
            new Vec3(10_128, 64, 0), 0, IcbmConstants.IGNITION_TICKS,
            IcbmConstants.BOOST_TICKS, 900, 7, WarheadPayloadType.NUCLEAR);
        return new IcbmVisualState(flight, WarheadYield.STRATEGIC_NUCLEAR, WarheadDeliveryMode.SINGLE);
    }

    @Test
    void exhaustClearsPadTapersIntoVaporAndDisappearsBeforeTerminalFlight() {
        var missile = state();
        var plan = missile.flightPlan();
        var trail = missile.trail(plan.separationTick() + 12L, 0);
        var boost = trail.get((plan.burnoutTick() - 40) / 4).aged(20);
        var taper = trail.get((plan.burnoutTick() - 16) / 4).aged(20);
        var vapor = trail.get((plan.burnoutTick() + 40) / 4).aged(20);
        assertEquals(0, trail.getFirst().opacity());
        assertEquals(1, boost.exhaust());
        assertEquals(0, vapor.exhaust());
        for (double distance : new double[] {50, 4000}) {
            assertTrue(boost.radius(distance) > taper.radius(distance));
            assertTrue(taper.radius(distance) > vapor.radius(distance));
            assertTrue(boost.radius(distance) > 2 * vapor.radius(distance));
        }
        assertTrue(boost.opacity() > taper.opacity() && taper.opacity() > vapor.opacity());
        assertTrue(vapor.opacity() > 0 && vapor.aged(1000).opacity() == 0);
        for (int age = 1; age < 21; age++) {
            assertTrue(vapor.aged(age).opacity() > vapor.aged(age - 1).opacity());
            assertTrue(vapor.aged(age).radius(4000) > vapor.aged(age - 1).radius(4000));
        }
        assertEquals(0, vapor.aged(0).radius(4000));
        assertTrue(boost.aged(1000).opacity() > 0);
        assertTrue(trail.get(trail.size() - 6).aged(20).opacity() < vapor.opacity());
        assertEquals(0, trail.getLast().opacity());
    }

    @Test
    void trailFitsEvenWhenNearbyNoseIsInsideTheFarPlane() {
        var near = IcbmLongRangeTransform.create(Vec3.ZERO, new Vec3(0, 0, 90), 512);
        var far = IcbmLongRangeTransform.create(Vec3.ZERO, new Vec3(0, 0, 3100), 512);
        assertFalse(near.compressed());
        assertEquals(1.0, near.trailScale(190));
        assertTrue(near.trailScale(3600) * 3600 < 512);
        assertEquals(far.trailScale(3600), near.trailScale(3600));
        assertEquals(far.compression(), near.trailScale(3100), 1e-8);
    }

    @Test
    void boosterDriftsFromThePayloadOnceNearTheCrestAfterEngineCutoff() {
        var missile = state();
        var plan = missile.flightPlan();
        int release = plan.stageReleaseTick();
        assertNull(missile.releaseBooster(plan.burnoutTick()));
        assertNull(missile.releaseBooster(release - 1));
        var stage = missile.releaseBooster(release);
        assertNotNull(stage);
        assertTrue(missile.position(release, 0).y > .98 * IcbmTrajectory.apexY(plan));
        assertTrue(missile.velocity(release, 0).y > 0);
        assertTrue(stage.startPosition().distanceTo(missile.position(release, 0)) < 1.0);
        assertTrue(stage.startVelocity().distanceTo(missile.velocity(release, 0)) < .16);
        double gap = stage.position(release + 40, 0).distanceTo(missile.position(release + 40, 0));
        assertTrue(gap > 4 && gap < 8);
        assertTrue(stage.expired(plan.separationTick()));
        assertNull(missile.releaseBooster(release + 1));
    }

    @Test
    void terminalWakeStaysConnectedToSeparationAndStopsAtImpact() {
        var start = new Vec3(1_030, 670, 670);
        var target = new Vec3(1_310, 69, 911);
        var flight = new WarheadVisualState(
            UUID.randomUUID(), start, target, 100, 220, 1L, WarheadPayloadType.NUCLEAR);
        var before = flight.terminalTrail(219.75);
        var after = flight.terminalTrail(223);
        assertEquals(start, after.getLast().position());
        assertEquals(target, after.getFirst().position());
        assertEquals(before.getFirst().position(), after.get(1).position());
        assertEquals(111, after.size());
    }

    @Test
    void waitingForTerrainDoesNotDrawSmokeAheadOfTheMissile() {
        var id = UUID.randomUUID();
        var flight = new WarheadVisualState(id, new Vec3(0, 500, 0),
            new Vec3(125, 64, 0), 100, 180, 1L, WarheadPayloadType.NUCLEAR);
        var pause = flight.positionAt(150, 0);
        flight.applyTimingCorrection(new ClientboundWarheadTimingCorrectionPayload(
            id, 2, WarheadNetworkState.WAITING_FOR_WORLD, 151, 1, pause));
        assertEquals(50, flight.elapsedTicks(432, 0.4));
        assertEquals(pause, flight.terminalTrail(flight.elapsedTicks(432, 0.4)).getFirst().position());
        flight.applyTimingCorrection(new ClientboundWarheadTimingCorrectionPayload(
            id, 3, WarheadNetworkState.FLIGHT, 433, 282, pause));
        assertEquals(51, flight.elapsedTicks(433, 0));
    }

    @Test
    void smokeConnectsLaunchToCoastAndDoesNotReseedBetweenFrames() {
        var state = state();
        var first = state.trail(800, 0.1);
        var second = state.trail(800, 0.2);
        assertTrue(first.size() > 150);
        assertTrue(first.size() <= IcbmConstants.MAX_TRAIL_SAMPLES);
        assertTrue(first.getFirst().position().y < 64);
        assertTrue(first.getLast().position().x > 5000);
        for (int index = 0; index < first.size(); index++) {
            assertEquals(first.get(index).position(), second.get(index).position());
            assertEquals(first.get(index).drift(), second.get(index).drift());
            assertEquals(first.get(index).size(), second.get(index).size());
        }
    }

    @Test
    void guidanceCannotMoveSmokeThatHasAlreadyBeenEmitted() {
        var state = state();
        var emitted = state.trail(600, 0);
        var updated = state.withGuidance(new ClientboundIcbmGuidanceUpdatePayload(
            state.flightPlan().missileId(), new Vec3(11_000, 650, 120),
            new Vec3(11_128, 64, 120), 980, 2, 0, 0, 600));
        var revised = updated.trail(604, 0);
        for (int index = 0; index < emitted.size(); index++) {
            assertEquals(emitted.get(index).position(), revised.get(index).position());
            assertEquals(emitted.get(index).drift(), revised.get(index).drift());
        }
        assertNotEquals(state.position(800, 0), updated.position(800, 0));
    }

    @Test
    void removalStopsEmittingButExistingWakeFadesForItsRemainingLifetime() {
        var state = state();
        var trail = state.trail(1000, 0, 600);
        assertFalse(trail.isEmpty());
        assertTrue(trail.getLast().ageTicks() >= 400);
        assertEquals(0, trail.getLast().opacity());
        assertTrue(trail.get(trail.size() - 3).opacity() < trail.get(trail.size() - 6).opacity());
        var retained = new ClientIcbmVisualManager.RetainedTrail(state, 600);
        assertFalse(retained.expired(2999));
        assertTrue(retained.expired(3001));
        assertTrue(state.trail(3001, 0, 600).isEmpty());
    }
}
