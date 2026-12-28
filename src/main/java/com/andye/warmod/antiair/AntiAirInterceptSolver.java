package com.andye.warmod.antiair;

import java.util.Optional;
import net.minecraft.world.phys.Vec3;

/**
 * Builds bounded powered routes for anti-air missiles.
 *
 * Exact solutions place the interceptor and target at the same point at the
 * same time. When that is not possible but the target is inside the defended
 * near-term projection, a bounded attempt route is still returned. Attempt
 * routes always end after a finite duration and therefore cannot loiter.
 */
public final class AntiAirInterceptSolver {
    private AntiAirInterceptSolver() {
    }

    public static Optional<AntiAirInterceptSolution> solve(
        final Vec3 burnout,
        final long burnoutGameTime,
        final AntiAirTargetSelection selection
    ) {
        long earliest =
            burnoutGameTime
                + AntiAirConstants.MINIMUM_INTERCEPT_LEAD_TICKS;

        long latest =
            Math.min(
                selection.projection().estimatedImpactGameTime(),
                burnoutGameTime
                    + AntiAirConstants.MAXIMUM_POWERED_INTERCEPT_TICKS
            );

        if (latest < earliest) {
            return Optional.empty();
        }

        // Prefer a meeting above the vertical climb. A low crossing on a
        // rising track can be feasible but forces an immediate hairpin. Keep
        // it as a fallback if the higher arc isn't reachable in this window.
        AntiAirInterceptSolution first = null;
        for (long time = earliest; ; time = Math.min(latest, time + AntiAirConstants.INTERCEPT_SAMPLE_STEP_TICKS)) {
            var candidate = exactRouteFor(burnout, burnoutGameTime, selection, time);
            if (candidate != null) {
                if (first == null) first = candidate;
                Vec3 end = candidate.perfectInterceptPosition();
                double across = AntiAirTargetSelector.horizontal(burnout, end);
                if (end.y - burnout.y >= across * 0.55 || candidate.targetVelocityAtIntercept().y <= 0) {
                    return Optional.of(candidate);
                }
            }
            if (time == latest) break;
        }
        return Optional.ofNullable(first);
    }

    /**
     * Produces the best finite powered attempt available inside the same
     * near-term interception horizon.
     *
     * The returned route stays within the powered arc budget,
     * no faster than six blocks per tick and no longer than the powered-flight
     * timeout. It may end short of the projected target point, which is why the
     * chance of interception can be low. The live fuse check can still score a
     * hit anywhere along the route.
     */
    public static Optional<AntiAirInterceptSolution> bestEffort(
        final Vec3 burnout,
        final long burnoutGameTime,
        final AntiAirTargetSelection selection
    ) {
        long earliest =
            burnoutGameTime
                + AntiAirConstants.MINIMUM_INTERCEPT_LEAD_TICKS;

        long latest =
            Math.min(
                selection.projection().estimatedImpactGameTime(),
                burnoutGameTime
                    + AntiAirConstants.MAXIMUM_POWERED_INTERCEPT_TICKS
            );

        if (latest < earliest) {
            return Optional.empty();
        }

        Attempt best = null;

        for (
            long targetTime = earliest;
            targetTime <= latest;
            targetTime += AntiAirConstants.INTERCEPT_SAMPLE_STEP_TICKS
        ) {
            Attempt attempt =
                boundedAttemptFor(
                    burnout,
                    burnoutGameTime,
                    selection,
                    targetTime
                );

            if (
                attempt != null
                && (
                    best == null
                    || attempt.missDistance() < best.missDistance()
                    || (
                        attempt.missDistance() == best.missDistance()
                        && attempt.targetTime() < best.targetTime()
                    )
                )
            ) {
                best = attempt;
            }
        }

        if (
            (latest - earliest)
                % AntiAirConstants.INTERCEPT_SAMPLE_STEP_TICKS
                != 0
        ) {
            Attempt attempt =
                boundedAttemptFor(
                    burnout,
                    burnoutGameTime,
                    selection,
                    latest
                );

            if (
                attempt != null
                && (
                    best == null
                    || attempt.missDistance() < best.missDistance()
                    || (
                        attempt.missDistance() == best.missDistance()
                        && attempt.targetTime() < best.targetTime()
                    )
                )
            ) {
                best = attempt;
            }
        }

        if (best == null) {
            return Optional.empty();
        }

        /*
         * "feasible" here means the powered route is physically flyable. The
         * rangeLimited flag records that this is not an exact synchronization.
         * Returning it as a normal tracked route lets the existing controller
         * retain guidance inaccuracy, live fuse checks and finite fallback.
         */
        return Optional.of(
            new AntiAirInterceptSolution(
                best.targetTime(),
                best.route().end(),
                best.targetVelocity(),
                best.route(),
                best.route().arcLength()
                    / best.route().durationTicks(),
                peakSpeed(best.route()),
                true,
                false,
                true,
                best.originalArcLength(),
                best.route().arcLength()
            )
        );
    }

    private static AntiAirInterceptSolution exactRouteFor(
        final Vec3 burnout,
        final long burnoutGameTime,
        final AntiAirTargetSelection selection,
        final long targetTime
    ) {
        int duration =
            Math.toIntExact(
                targetTime - burnoutGameTime
            );

        if (
            duration < AntiAirConstants.MINIMUM_INTERCEPT_LEAD_TICKS
            || duration
                > AntiAirConstants.MAXIMUM_POWERED_INTERCEPT_TICKS
        ) {
            return null;
        }

        Vec3 target =
            AntiAirTargetSelector.positionAt(
                selection.targetLock(),
                targetTime
            );

        Vec3 velocity =
            AntiAirTargetSelector.velocityAt(
                selection.targetLock(),
                targetTime
            );

        if (
            !burnout.isFinite()
            || target == null
            || velocity == null
            || !target.isFinite()
            || !velocity.isFinite()
        ) {
            return null;
        }

        if (
            AntiAirTargetSelector.horizontal(
                burnout,
                target
            ) > AntiAirConstants.DEFENDED_TRAJECTORY_RADIUS_BLOCKS
        ) {
            return null;
        }

        // Most of a long incoming track is outside the playable route.
        // Skip curve sampling until its endpoints are inside the budget.
        double limit = Math.min(AntiAirConstants.MAX_POWERED_INTERCEPT_ARC_BLOCKS,
            duration * AntiAirConstants.MAXIMUM_INTERCEPTOR_SPEED_BLOCKS_PER_TICK);
        if (target.distanceToSqr(burnout) > limit * limit) return null;

        AntiAirRoute route =
            rawRoute(burnout, target, duration);

        double arcLength =
            route.arcLength();

        if (
            !Double.isFinite(arcLength)
            || arcLength <= 0.0
            || arcLength
                > AntiAirConstants.MAX_POWERED_INTERCEPT_ARC_BLOCKS
        ) {
            return null;
        }

        double averageSpeed =
            arcLength / duration;

        double peakSpeed =
            peakSpeed(route);

        if (
            !Double.isFinite(averageSpeed)
            || !Double.isFinite(peakSpeed)
            || averageSpeed
                > AntiAirConstants
                    .MAXIMUM_INTERCEPTOR_SPEED_BLOCKS_PER_TICK
                    + 1.0E-8
            || peakSpeed
                > AntiAirConstants
                    .MAXIMUM_INTERCEPTOR_SPEED_BLOCKS_PER_TICK
                    + 1.0E-8
        ) {
            return null;
        }

        return new AntiAirInterceptSolution(
            targetTime,
            target,
            velocity,
            route,
            averageSpeed,
            peakSpeed,
            true,
            false,
            false,
            arcLength,
            arcLength
        );
    }

    private static Attempt boundedAttemptFor(
        final Vec3 burnout,
        final long burnoutGameTime,
        final AntiAirTargetSelection selection,
        final long targetTime
    ) {
        int duration =
            Math.toIntExact(
                targetTime - burnoutGameTime
            );

        if (
            duration < AntiAirConstants.MINIMUM_INTERCEPT_LEAD_TICKS
            || duration
                > AntiAirConstants.MAXIMUM_POWERED_INTERCEPT_TICKS
        ) {
            return null;
        }

        Vec3 target =
            AntiAirTargetSelector.positionAt(
                selection.targetLock(),
                targetTime
            );

        Vec3 velocity =
            AntiAirTargetSelector.velocityAt(
                selection.targetLock(),
                targetTime
            );

        if (
            target == null
            || velocity == null
            || !burnout.isFinite()
            || !target.isFinite()
            || !velocity.isFinite()
        ) {
            return null;
        }

        if (
            AntiAirTargetSelector.horizontal(
                burnout,
                target
            ) > AntiAirConstants.DEFENDED_TRAJECTORY_RADIUS_BLOCKS
        ) {
            return null;
        }

        AntiAirRoute raw =
            rawRoute(burnout, target, duration);

        double originalArcLength =
            raw.arcLength();

        if (
            !Double.isFinite(originalArcLength)
            || originalArcLength <= 0.0
        ) {
            return null;
        }

        double maximumTravel =
            Math.min(
                AntiAirConstants.MAX_POWERED_INTERCEPT_ARC_BLOCKS,
                duration
                    * AntiAirConstants
                        .MAXIMUM_INTERCEPTOR_SPEED_BLOCKS_PER_TICK
            );

        if (
            !Double.isFinite(maximumTravel)
            || maximumTravel <= 0.0
        ) {
            return null;
        }

        AntiAirRoute route = null;

        /*
         * Cubic control points can produce a peak speed above the average
         * speed. Repeatedly shorten the route until both limits are satisfied.
         */
        for (int attempt = 0; attempt < 16; attempt++) {
            double requestedLength =
                Math.min(
                    originalArcLength,
                    maximumTravel
                );

            AntiAirRoute candidate =
                requestedLength
                        >= originalArcLength - 1.0E-6
                    ? raw.withDuration(duration)
                    : raw
                        .truncatedAtArcLength(
                            requestedLength
                        )
                        .withDuration(duration);

            double candidateLength =
                candidate.arcLength();

            double candidatePeak =
                peakSpeed(candidate);

            if (
                Double.isFinite(candidateLength)
                && Double.isFinite(candidatePeak)
                && candidateLength > 0.0
                && candidateLength
                    <= AntiAirConstants
                        .MAX_POWERED_INTERCEPT_ARC_BLOCKS
                        + 1.0E-6
                && candidatePeak
                    <= AntiAirConstants
                        .MAXIMUM_INTERCEPTOR_SPEED_BLOCKS_PER_TICK
                        + 1.0E-8
            ) {
                route = candidate;
                break;
            }

            maximumTravel *= 0.82;
        }

        if (route == null) {
            return null;
        }

        return new Attempt(
            targetTime,
            target,
            velocity,
            route,
            originalArcLength,
            route.end().distanceTo(target)
        );
    }

    static AntiAirRoute rawRoute(
        final Vec3 burnout,
        final Vec3 target,
        final int duration
    ) {
        Vec3 chord = target.subtract(burnout);
        double distance = chord.length();
        double across = Math.hypot(chord.x, chord.z);
        // Cubic handles are in blocks. The first tangent matches the last
        // vertical boost frame. Put the bend in the upper portion of the
        // curve rather than aiming sideways just as the boost ends.
        double ascent = AntiAirConstants.VERTICAL_ASCENT_ABOVE_SEA_OR_LAUNCH_BLOCKS
            / AntiAirConstants.BOOST_TICKS;
        double lift = Math.min(distance * 0.65, duration * ascent / 3);
        double bank = Math.min(across * 0.50, duration * 1.72);
        Vec3 up = burnout.add(0, lift, 0);
        double climb = Math.max(0, chord.y);
        double shoulder = Math.min(across * 0.24, duration * 0.74);
        double y = burnout.y + Math.max(lift, climb * 0.73 + shoulder)
            + Math.min(0, chord.y) * 0.22;
        Vec3 upper = new Vec3(target.x, y, target.z);
        if (across > 0.001) upper = upper.add(-chord.x * bank / across, 0, -chord.z * bank / across);
        return new AntiAirRoute(burnout, up, upper, target, duration);
    }

    private static double peakSpeed(
        final AntiAirRoute route
    ) {
        double peak = 0.0;

        for (int sample = 0; sample <= 64; sample++) {
            peak = Math.max(
                peak,
                route.velocity(
                    route.durationTicks()
                        * sample / 64.0
                ).length()
            );
        }

        return peak;
    }

    private record Attempt(
        long targetTime,
        Vec3 targetPosition,
        Vec3 targetVelocity,
        AntiAirRoute route,
        double originalArcLength,
        double missDistance
    ) {
    }
}
