package com.andye.warmod.warhead;

import net.minecraft.world.phys.Vec3;

/** Pure timing and shaping helpers shared by the client visual systems. */
public final class WarheadVisualMath {
    private static final double CONE_ACTIVATION_START = 0.32;
    private static final double CONE_ACTIVATION_FULL = 0.55;
    private static final double CONE_ATTACK_TICKS = 4.0;
    public static final double NUCLEAR_TIME_SCALE = 1.0;
    public static final double BLAST_PROPAGATION_SPEED_BLOCKS_PER_SECOND = 343.0;
    public static final double AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK =
        BLAST_PROPAGATION_SPEED_BLOCKS_PER_SECOND / 20.0;
    public static final double AIR_SHOCKWAVE_DURATION_TICKS = 108.0;
    public static final double FLASH_TICKS = 114.0;
    public static final double SKY_GLOW_TICKS = 260.0;
    public static final double NUCLEAR_BLOCKS_PER_TICK =
        AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK * NUCLEAR_TIME_SCALE;

    /** Physical game ticks. The renderer uses scaled visual age for the same front. */
    public static int nuclearArrivalTick(final double distance) {
        return (int)Math.ceil(Math.max(0.0, distance) / NUCLEAR_BLOCKS_PER_TICK);
    }

    /** Atmospheric light lingers briefly after the glare. Keep this independent
     * of view angle so the horizon stays lit as the player turns around. */
    public static float skyIllumination(double age, double distance, float scale) {
        if (!(age >= 0 && age < SKY_GLOW_TICKS && distance >= 0 && distance < 5000 && scale > 0)) return 0;
        double strength = clamp(scale / 3.55, 0.25, 1.25);
        double range = distance / (2450 * Math.sqrt(strength));
        double attenuation = (1 - smoothstep(4100, 5000, distance)) / (1 + range * range);
        double pulse = 0.52 * (1 - smoothstep(19, 96, age))
            + 0.48 * (1 - smoothstep(54, SKY_GLOW_TICKS, age));
        return (float) clamp(strength * attenuation * pulse, 0, 1);
    }

    /** Extra white-hot light on heavy nuclear impacts. The pulse is gone before
     * the front reaches a shoreline 1,200 blocks away, leaving the original afterglow. */
    public static double flashPeak(double age, float scale) {
        if (!(age >= 0 && age < 64 && scale > 2.70F)) return 0;
        return smoothstep(2.70F, 3.55F, scale) * (1 - smoothstep(10, 64, age));
    }

    /** Shader radiance can exceed one. Keep the normalised sky tint and HUD
     * opacity separate so the extra energy only affects lighting and bloom. */
    public static float nuclearRadiance(double age, double distance, float scale) {
        return skyIllumination(age, distance, scale) * (float)(1 + 1.45 * flashPeak(age, scale));
    }

    /** Expansion of the incandescent envelope, in rendered game ticks.
     * Its light recedes into the rising column as the surface cools. */
    public static float fireballExpansion(double age, float scale) {
        if (!(age >= 0 && age < 246 && scale > 0)) return 0;
        double growth = 0.35 + 0.65 * (1 - Math.exp(-age / 10));
        double cooling = 1 - smoothstep(99, 246, age);
        return (float) (growth * cooling * clamp(scale / 3.55, 0.30, 1));
    }

    /** Bright near the source, with a brief, bounded wash even for overlapping blasts. */
    public static double flashOpacity(double age, double distance, double facing, float scale) {
        if (age < 0 || age >= FLASH_TICKS || distance >= 4096) return 0;
        double strength = clamp(scale / 2.70, 0.65, 1.25);
        double falloff = 1 / (1 + Math.pow(distance / (1350 * strength), 1.5));
        double decay = 0.72 * Math.exp(-age / 11) + 0.28 * Math.exp(-age / 26);
        return Math.min(0.52, (0.055 + 0.42 * Math.pow(clamp(facing, 0, 1), 4))
            * strength * falloff * decay * clamp((60 - age) / 10, 0, 1));
    }

    /** Radius of the glare in world space. Only distant observers need the
     * broad atmospheric bloom. Nearby views retain a visible horizon. */
    public static double flashRadius(double age, double distance, float scale) {
        if (age < 0 || age >= FLASH_TICKS || distance <= 0) return 0;
        double reach = Math.sqrt(clamp(scale / 2.70, 0.48, 1.55));
        double haze = smoothstep(320, 1950, distance);
        double attack = 0.58 + 0.42 * -Math.expm1(-age / 1.65);
        return Math.min(distance * 0.54, (192 + 337 * haze) * reach * attack);
    }

    public static double airReach(boolean nuclear, float visualScale) {
        if (nuclear) return airShockwaveDurationTicks(WarheadYieldScaling.radiusScale(
            WarheadPayloadType.NUCLEAR, visualScale)) * NUCLEAR_BLOCKS_PER_TICK;
        if (visualScale < 0.49F) return 128.0;
        if (visualScale < 0.82F) return 256.0;
        return visualScale < 1.19F ? 384.0 : 512.0;
    }

    /** Mechanical coupling falls off over the first few blocks of air.
     * The pressure pulse itself is independent of this weight. */
    public static double groundContact(double clearance) {
        if (!Double.isFinite(clearance)) return 0;
        return 1 - smoothstep(0.04, 2.65, Math.max(0, clearance));
    }

    public static boolean pressureArrived(double age, double distance, boolean nuclear, float scale) {
        return distance >= 0 && distance <= airReach(nuclear, scale)
            && age >= 0 && age * AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK >= distance;
    }

    /** A listener-local tremor travels ahead of the air pulse. Outside its
     * reach the tremor crests and decays by itself, without a second impact. */
    public static double groundRumble(double age, double distance, boolean nuclear, float visualScale) {
        double reach = airReach(nuclear, visualScale);
        double limit = reach * (nuclear ? 1.88 : 1.75);
        if (distance < 5 || distance >= limit || age < 0) return 0;
        double air = distance / AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
        double onset = air * 0.24;
        double peak = Math.min(air, onset + 0.76 * reach / AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK);
        if (age <= onset || age >= peak + (nuclear ? 13 : 7)) return 0;
        double envelope = smoothstep(onset, peak, age)
            * (1 - smoothstep(peak, peak + (nuclear ? 13 : 7), age));
        double gain = nuclear ? 1.0 : Math.min(0.55, visualScale * 0.44);
        return gain * envelope * (1 - smoothstep(reach, limit, distance))
            / (1 + Math.pow(distance / (reach * 0.24), 1.45));
    }

    /** The rumble loop is quiet and bass-heavy. Lift soft signals while
     * retaining a silent cutoff and the close-range volume ceiling. */
    public static float groundRumbleVolume(double strength) {
        double signal = clamp(strength, 0, 1);
        return (float) (0.46 * Math.sqrt(signal));
    }

    private WarheadVisualMath() { }

    public static double normalizedSpeed(final Vec3 velocity, final double expectedMaximumSpeed) {
        if (velocity == null || !velocity.isFinite() || !Double.isFinite(expectedMaximumSpeed)
            || expectedMaximumSpeed <= 0.0) return 0.0;
        return clamp(velocity.length() / expectedMaximumSpeed, 0.0, 1.0);
    }

    public static double coneActivation(final double normalizedSpeed) {
        if (!Double.isFinite(normalizedSpeed)) return 0.0;
        return smoothstep((normalizedSpeed - CONE_ACTIVATION_START)
            / (CONE_ACTIVATION_FULL - CONE_ACTIVATION_START));
    }

    /** A free-falling payload has no exhaust. Warm the tip as the payload
     * descends into thicker air. Shock colour is handled separately. */
    public static double descentHeat(double heightAboveTarget, Vec3 velocity) {
        if (!Double.isFinite(heightAboveTarget) || velocity == null || !velocity.isFinite()) return 0;
        double descent = smoothstep(1.5, 9.0, -velocity.y);
        double density = 1 - smoothstep(120, 1460, heightAboveTarget);
        double speed = smoothstep(5, AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK * 1.16, velocity.length());
        return density * descent * speed;
    }

    public static double diveCone(Vec3 velocity) {
        if (velocity == null || !velocity.isFinite() || velocity.y >= 0) return 0;
        return smoothstep(0.88, 1.06, velocity.length() / AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK);
    }

    public static double coneAttack(final double elapsedTicksSinceThreshold) {
        if (!Double.isFinite(elapsedTicksSinceThreshold)) return 0.0;
        return smoothstep(elapsedTicksSinceThreshold / CONE_ATTACK_TICKS);
    }

    public static double conePulse(final double elapsedTicks, final long visualSeed) {
        if (!Double.isFinite(elapsedTicks)) return 1.0;
        double seedPhase = (visualSeed & 0xFFFFL) / 65536.0 * Math.PI * 2.0;
        return 0.93 + 0.07 * (0.5 + 0.5 * Math.sin(elapsedTicks * 0.58 + seedPhase));
    }

    public static double coneFade(final double remainingTicks) {
        return smoothstep(remainingTicks / 4.0);
    }

    public static double reentryHeat(final double progress, final Vec3 velocity, final double remainingTicks) {
        double p = Double.isFinite(progress) ? clamp(progress, 0.0, 1.0) : 0.0;
        double speed = normalizedSpeed(velocity, WarheadConstants.TRAJECTORY_SPEED_BLOCKS_PER_TICK * 1.65);
        double progressHeat = smoothstep(0.45, 0.62, p) * 0.16
            + smoothstep(0.62, 0.82, p) * 0.34
            + smoothstep(0.82, 0.96, p) * 0.50;
        double speedGate = smoothstep(0.28, 0.62, speed);
        double finalTaper = remainingTicks < 1.0 ? 0.82 + 0.18 * smoothstep(remainingTicks) : 1.0;
        return clamp(progressHeat * speedGate * finalTaper, 0.0, 1.0);
    }

    public static double reentryWidthProgress(final double progress) {
        return smoothstep(0.52, 0.90, clamp(progress, 0.0, 1.0));
    }

    public static double reentryElongationProgress(final double progress) {
        return smoothstep(0.68, 0.98, clamp(progress, 0.0, 1.0));
    }

    public static double reentryShimmer(final double elapsedTicks, final long visualSeed) {
        if (!Double.isFinite(elapsedTicks)) return 1.0;
        double phase = (visualSeed & 0xFFFFL) / 65536.0 * Math.PI * 2.0;
        return clamp(1.0 + 0.075 * Math.sin(elapsedTicks * 0.43 + phase)
            + 0.045 * Math.sin(elapsedTicks * 0.79 - phase * 1.7)
            + 0.025 * Math.sin(elapsedTicks * 1.31 + phase * 0.4), 0.82, 1.18);
    }

    public static double terminalConeCompression(final double progress) {
        return smoothstep(0.72, 0.98, progress);
    }

    public static double vaporBandPhase(final double elapsedTicks, final int bandIndex,
        final int bandCount, final long visualSeed) {
        if (!Double.isFinite(elapsedTicks) || bandCount <= 0) return 0.0;
        double seedOffset = ((visualSeed >>> 16) & 0xFFFFL) / 65536.0;
        return fractionalPart(elapsedTicks * 0.10 + bandIndex / (double) bandCount + seedOffset);
    }

    /** Yield changes how long the physical-speed front remains energetic. */
    public static double airShockwaveDurationTicks(final double radiusScale) {
        double safeScale = Double.isFinite(radiusScale) ? clamp(radiusScale, 0.22, 1.75) : 1.0;
        return AIR_SHOCKWAVE_DURATION_TICKS * safeScale;
    }

    public static double airShockwaveRadius(final double ageTicks) {
        return airShockwaveRadius(ageTicks, 1.0);
    }

    public static double airShockwaveRadius(final double ageTicks, final double radiusScale) {
        double safeAge = Double.isFinite(ageTicks) ? Math.max(0.0, ageTicks) : 0.0;
        return Math.min(safeAge, airShockwaveDurationTicks(radiusScale))
            * AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
    }

    public static double airShockwaveAlpha(final double ageTicks) {
        return airShockwaveAlpha(ageTicks, 1.0);
    }

    public static double airShockwaveAlpha(final double ageTicks, final double radiusScale) {
        double duration = airShockwaveDurationTicks(radiusScale);
        if (!Double.isFinite(ageTicks) || ageTicks < 0.0 || ageTicks >= duration) return 0.0;
        double fadeStart = duration * 0.64;
        double fade = ageTicks <= fadeStart ? 1.0 : 1.0 - smoothstep(fadeStart, duration, ageTicks);
        return 0.56 * Math.pow(fade, 0.62);
    }

    public static double airShockwaveThickness(final double ageTicks, final double thicknessScale) {
        return airShockwaveThickness(ageTicks, thicknessScale, 1.0);
    }

    public static double airShockwaveThickness(final double ageTicks, final double thicknessScale,
        final double radiusScale) {
        double progress = clamp(ageTicks / airShockwaveDurationTicks(radiusScale), 0.0, 1.0);
        double safe = Double.isFinite(thicknessScale) ? Math.max(0.05, thicknessScale) : 1.0;
        return safe * (1.15 + 3.25 * smoothstep(progress));
    }

    public static double groundShockwaveDistance(final double ageTicks) {
        return groundShockwaveDistance(ageTicks, 1.0);
    }

    public static double groundShockwaveDistance(final double ageTicks, final double radiusScale) {
        return airShockwaveRadius(ageTicks, radiusScale);
    }

    public static double groundShockwaveRadius(final double ageTicks) {
        return groundShockwaveDistance(ageTicks);
    }

    public static double groundShockwaveAlpha(final double ageTicks) {
        return groundShockwaveAlpha(ageTicks, 1.0);
    }

    public static double groundShockwaveAlpha(final double ageTicks, final double radiusScale) {
        return Math.min(0.94, airShockwaveAlpha(ageTicks, radiusScale) * 1.82);
    }

    public static double nuclearReturnWaveStartTicks(final double radiusScale) {
        // Allow the leading dust bank to clear before the return begins.
        return airShockwaveDurationTicks(radiusScale) + 8;
    }

    public static double nuclearReturnWaveDurationTicks(final double radiusScale) {
        // A brief return stroke. Keep the outbound clock and turnaround fixed.
        return airShockwaveDurationTicks(radiusScale) * 0.265;
    }

    public static double nuclearReturnWaveMaximumRadius(final double radiusScale) {
        return airShockwaveDurationTicks(radiusScale) * AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
    }

    public static double nuclearReturnWaveArrivalTicks(double distance, double radiusScale) {
        double fraction = clamp(distance / nuclearReturnWaveMaximumRadius(radiusScale), 0, 1);
        return nuclearReturnWaveStartTicks(radiusScale) + (1 - fraction) * nuclearReturnWaveDurationTicks(radiusScale);
    }

    /** Clamped distance for swept crossings, including the first and last partial tick. */
    public static double nuclearReturnFront(double ageTicks, double radiusScale) {
        double elapsed = ageTicks - nuclearReturnWaveStartTicks(radiusScale);
        return nuclearReturnWaveMaximumRadius(radiusScale)
            * (1 - clamp(elapsed / nuclearReturnWaveDurationTicks(radiusScale), 0, 1));
    }

    public static double nuclearReturnWaveRadius(final double ageTicks, final double radiusScale) {
        double start = nuclearReturnWaveStartTicks(radiusScale);
        double duration = nuclearReturnWaveDurationTicks(radiusScale);
        if (!Double.isFinite(ageTicks) || ageTicks < start || ageTicks >= start + duration) return -1.0;
        return nuclearReturnFront(ageTicks, radiusScale);
    }

    public static double nuclearReturnWaveAlpha(final double ageTicks, final double radiusScale) {
        double start = nuclearReturnWaveStartTicks(radiusScale);
        double duration = nuclearReturnWaveDurationTicks(radiusScale);
        if (!Double.isFinite(ageTicks) || ageTicks < start || ageTicks >= start + duration) return 0.0;
        double progress = clamp((ageTicks - start) / duration, 0.0, 1.0);
        return 0.40 * Math.pow(Math.sin(Math.PI * progress), 0.68);
    }

    public static double fireballRise(final double ageTicks) {
        if (!Double.isFinite(ageTicks) || ageTicks <= 10.0) return 0.0;
        return 18.0 * smoothstep(clamp((ageTicks - 10.0) / 65.0, 0.0, 1.0));
    }

    public static double fireballAlpha(final double ageTicks) {
        if (!Double.isFinite(ageTicks) || ageTicks < 0.0 || ageTicks >= 80.0) return 0.0;
        if (ageTicks <= 3.0) return 1.0 - 0.12 * smoothstep(ageTicks / 3.0);
        return 0.88 * Math.pow(1.0 - clamp((ageTicks - 3.0) / 77.0, 0.0, 1.0), 0.64);
    }

    public static double clamp(final double value, final double minimum, final double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private static double smoothstep(final double value) {
        double t = clamp(value, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double smoothstep(final double edge0, final double edge1, final double value) {
        if (edge1 <= edge0) return value < edge0 ? 0.0 : 1.0;
        return smoothstep((value - edge0) / (edge1 - edge0));
    }

    private static double fractionalPart(final double value) {
        return value - Math.floor(value);
    }
}
