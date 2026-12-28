package com.andye.warmod.icbm;

import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.defence.MissileAffiliation;
import java.util.*;

import net.minecraft.world.phys.Vec3;

public record IcbmFlightPlan(UUID missileId, UUID ownerPlayerId, MissileAffiliation affiliation, Vec3 launchPosition, Vec3 burnoutPosition,
    Vec3 separationPosition, Vec3 intendedTarget, long launchGameTime, int ignitionTicks, int boostTicks,
    int coastTicks, long visualSeed, WarheadPayloadType payloadType) {


    public IcbmFlightPlan {
        Objects.requireNonNull(missileId); Objects.requireNonNull(ownerPlayerId); Objects.requireNonNull(affiliation); Objects.requireNonNull(launchPosition);
        Objects.requireNonNull(burnoutPosition); Objects.requireNonNull(separationPosition); Objects.requireNonNull(intendedTarget);
        Objects.requireNonNull(payloadType);
        if (launchPosition.isFinite() && burnoutPosition.isFinite() && separationPosition.isFinite()) {
            burnoutPosition = IcbmTrajectory.alignedBurnout(launchPosition, burnoutPosition, separationPosition);
        }
        double boostHorizontal = Math.hypot(burnoutPosition.x - launchPosition.x, burnoutPosition.z - launchPosition.z);
        if (!launchPosition.isFinite() || !burnoutPosition.isFinite() || !separationPosition.isFinite() || !intendedTarget.isFinite()
            || launchGameTime < 0 || ignitionTicks < 1 || ignitionTicks > IcbmConstants.SILO_IGNITION_TICKS || boostTicks < 1 || boostTicks > 200
            || coastTicks < IcbmConstants.MINIMUM_COAST_TICKS || coastTicks > IcbmConstants.MAXIMUM_COAST_TICKS
            || boostHorizontal > IcbmConstants.MAXIMUM_BOOST_HORIZONTAL_DRIFT_BLOCKS
            || burnoutPosition.y <= launchPosition.y || !IcbmRouteRules.strategicRangeValid(launchPosition, intendedTarget)) {
            throw new IllegalArgumentException("Invalid ICBM flight plan");
        }
    }

    public IcbmFlightPlan(UUID missileId, UUID ownerPlayerId, Vec3 launchPosition, Vec3 burnoutPosition,
        Vec3 separationPosition, Vec3 intendedTarget, long launchGameTime, int ignitionTicks,
        int boostTicks, int coastTicks, long visualSeed, WarheadPayloadType payloadType) {
        this(missileId, ownerPlayerId, MissileAffiliation.ofOwner(ownerPlayerId), launchPosition,
            burnoutPosition, separationPosition, intendedTarget, launchGameTime, ignitionTicks,
            boostTicks, coastTicks, visualSeed, payloadType);
    }

    /** Engine cutoff, physical staging, and the handoff to the terminal entity are distinct. */
    public int burnoutTick() { return ignitionTicks + boostTicks; }
    public int stageReleaseTick() {
        // Release just before the crest while the vehicle still has a little upward motion.
        double up = IcbmTrajectory.coastInitialVelocity(this).y;
        double down = -IcbmTrajectory.velocity(this, separationTick()).y;
        double crest = Math.clamp(up / (up + down), 0, 1);
        return burnoutTick() + Math.clamp((int) Math.round(coastTicks * (crest - .045)), 1, coastTicks - 1);
    }
    public int separationTick() { return burnoutTick() + coastTicks; }
    public Vec3 terminalVelocity() { return IcbmTrajectory.velocity(this, separationTick()); }
    public int terminalTicks() {
        return com.andye.warmod.warhead.WarheadTrajectory.terminalFlightTicks(
            separationPosition, intendedTarget, terminalVelocity());
    }
    public int totalCarrierTicks() { return separationTick(); }
}
