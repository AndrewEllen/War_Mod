package com.andye.warmod.icbm.client;

import com.andye.warmod.icbm.IcbmFlightPlan;
import com.andye.warmod.icbm.IcbmConstants;
import com.andye.warmod.icbm.IcbmTrajectory;
import com.andye.warmod.icbm.client.render.IcbmVisualGeometry;
import com.andye.warmod.icbm.network.ClientboundIcbmGuidanceUpdatePayload;
import com.andye.warmod.icbm.network.ClientboundIcbmLaunchPayload;
import com.andye.warmod.warhead.WarheadDeliveryMode;
import com.andye.warmod.warhead.WarheadYield;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

public final class IcbmVisualState {
    private final IcbmFlightPlan flightPlan;
    private final WarheadYield yield;
    private final WarheadDeliveryMode deliveryMode;
    private final Map<Integer, IcbmTrailSample> trailSamples = new HashMap<>();
    private boolean boosterReleased;
    private double lastPrunedStart = -1.0;

    public IcbmVisualState(final IcbmFlightPlan flightPlan, final WarheadYield yield,
        final WarheadDeliveryMode deliveryMode) {
        this.flightPlan = flightPlan;
        this.yield = yield;
        this.deliveryMode = deliveryMode;
    }

    public IcbmFlightPlan flightPlan() { return flightPlan; }
    public WarheadYield yield() { return yield; }
    public WarheadDeliveryMode deliveryMode() { return deliveryMode; }
    public static IcbmVisualState fromPayload(final ClientboundIcbmLaunchPayload payload) {
        IcbmFlightPlan plan = new IcbmFlightPlan(payload.missileId(), new UUID(0, 0),
            payload.launchPosition(), payload.burnoutPosition(), payload.separationPosition(),
            payload.intendedTarget(), payload.launchGameTime(), payload.ignitionTicks(),
            payload.boostTicks(), payload.coastTicks(), payload.visualSeed(), payload.payloadType());
        return new IcbmVisualState(plan, payload.yield(), payload.deliveryMode());
    }

    public IcbmVisualState withGuidance(final ClientboundIcbmGuidanceUpdatePayload payload) {
        IcbmFlightPlan old = flightPlan;
        IcbmFlightPlan revised = new IcbmFlightPlan(old.missileId(), old.ownerPlayerId(),
            old.launchPosition(), old.burnoutPosition(), payload.separationPosition(),
            payload.resolvedTarget(), old.launchGameTime(), old.ignitionTicks(), old.boostTicks(),
            payload.revisedCoastTicks(), old.visualSeed(), old.payloadType());
        IcbmVisualState updated = new IcbmVisualState(revised, yield, deliveryMode);
        // Guidance changes the future path; smoke that was already emitted
        // remains in the air along the path the carrier actually flew.
        updated.trailSamples.putAll(trailSamples);
        updated.lastPrunedStart = lastPrunedStart;
        updated.boosterReleased = boosterReleased;
        return updated;
    }

    /** Deterministic across late joins and guidance updates. The later network
     * handoff only changes the owner of the moving payload. */
    SpentIcbmStageState releaseBooster(long gameTime) {
        if (boosterReleased || elapsed(gameTime, 0) < flightPlan.stageReleaseTick()) return null;
        boosterReleased = true;
        SpentIcbmStageState stage = SpentIcbmStageState.atRelease(flightPlan, yield, deliveryMode);
        return stage.expired(gameTime) ? null : stage;
    }

    public double elapsed(final long time, final double partial) {
        return Math.max(0, time - flightPlan.launchGameTime())
            + Math.max(0, Math.min(1, partial));
    }
    public Vec3 position(final long time, final double partial) {
        return IcbmTrajectory.position(flightPlan, elapsed(time, partial));
    }
    public Vec3 velocity(final long time, final double partial) {
        return IcbmTrajectory.velocity(flightPlan, elapsed(time, partial));
    }
    public boolean expired(final long time) {
        return elapsed(time, 0) > flightPlan.separationTick() + 40;
    }

    public List<IcbmTrailSample> trail(final long time, final double partial) {
        return trail(time, partial, flightPlan.separationTick());
    }

    public List<IcbmTrailSample> trail(final long time, final double partial,
        final double emissionEnd) {
        double now = elapsed(time, partial);
        double end = Math.min(now, Math.min(emissionEnd, flightPlan.separationTick()));
        double start = Math.max(0, now - IcbmConstants.TRAIL_LIFETIME_TICKS);
        if (start > end) return List.of();
        // Fixed time-grid identities keep puffs stable as the camera and fractional
        // tick advance. Exhaust becomes a thinner high-altitude condensation wake.
        int interval = Math.max(2, (int) Math.ceil(IcbmConstants.TRAIL_LIFETIME_TICKS
            / (double) IcbmConstants.MAX_TRAIL_SAMPLES));
        List<IcbmTrailSample> samples = new ArrayList<>();
        if (start > lastPrunedStart + interval) {
            trailSamples.keySet().removeIf(tick -> tick < start);
            lastPrunedStart = start;
        }
        for (double sampleTime = Math.ceil(start / interval) * interval;
            sampleTime <= end; sampleTime += interval) {
            double age = now - sampleTime;
            int sampleTick = (int) sampleTime;
            IcbmTrailSample template = trailSamples.computeIfAbsent(sampleTick, tick -> trailSample(tick));
            IcbmTrailSample sample = template.aged(age);
            // The head of a retained or intercepted wake must stay feathered
            // as it drifts away, even when there are no new samples.
            if (emissionEnd < flightPlan.separationTick() && now >= emissionEnd && end - sampleTime < 24) {
                sample = new IcbmTrailSample(sample.position(), age, sample.size(), sample.drift(),
                    sample.rotation(), sample.exhaust(), (float) (sample.density() * smooth((end - sampleTime) / 24)));
            }
            samples.add(sample);
        }
        // Always terminate a retained trail at the exact handoff point, even
        // if it falls between the regular sample ticks.
        if (end == flightPlan.separationTick() && end % interval != 0 && samples.size() < IcbmConstants.MAX_TRAIL_SAMPLES) {
            samples.add(new IcbmTrailSample(flightPlan.separationPosition(), now - end,
                1.75F, Vec3.ZERO, 0, 0, 0));
        }
        return List.copyOf(samples);
    }

    private IcbmTrailSample trailSample(final double sampleTime) {
        SplittableRandom random = new SplittableRandom(flightPlan.visualSeed()
            ^ (long) (sampleTime * 31));
        Vec3 center = IcbmTrajectory.position(flightPlan, sampleTime);
        Vec3 velocity = IcbmTrajectory.velocity(flightPlan, sampleTime);
        Vec3 axis = velocity.lengthSqr() < 1.0E-8
            ? new Vec3(0.0, 1.0, 0.0) : velocity.normalize();
        boolean attached = sampleTime < flightPlan.stageReleaseTick();
        Vec3 nozzle = center.subtract(axis.scale(attached ? IcbmVisualGeometry.TOTAL_VISUAL_HEIGHT * 0.5 : 0.62));
        // Leave the first few blocks to the local ground roll. At ignition
        // many samples would otherwise accumulate at exactly the same spot.
        double lift = smooth((nozzle.y - flightPlan.launchPosition().y - 2) / 12);
        double exhaust = smooth((flightPlan.burnoutTick() - sampleTime) / 36);
        // A star-like reflection is the primary cue high above the clouds.
        // Thin the wake in rarefied air and fade it out ahead of the dive.
        double altitude = nozzle.y - Math.max(flightPlan.launchPosition().y, flightPlan.intendedTarget().y);
        double condensation = smooth((flightPlan.separationTick() - sampleTime) / 90)
            * (1 - 0.68 * smooth((altitude - 780) / 880));
        // Correlated air motion avoids a sawtooth along an old, narrow contrail.
        double phase = sampleTime * .037 + (flightPlan.visualSeed() & 255);
        Vec3 wind = new Vec3(.013 + .004 * Math.sin(phase), .005 + .002 * Math.cos(phase),
            -.002 + .004 * Math.cos(phase * .7));
        return new IcbmTrailSample(nozzle, 0,
            (float) (1.62 + .12 * Math.sin(phase) + exhaust * random.nextDouble(.55, 1.36)),
            wind, (float) random.nextDouble(0, Math.PI * 2), (float) exhaust, (float) (lift * condensation));
    }

    private static double smooth(double value) {
        double t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
