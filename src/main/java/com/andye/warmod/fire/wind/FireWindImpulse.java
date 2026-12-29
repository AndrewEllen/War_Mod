package com.andye.warmod.fire.wind;

import net.minecraft.world.phys.Vec3;
import com.andye.warmod.warhead.WarheadVisualMath;

/** Immutable pressure pulse shared by authoritative fire and client visual advection. */
public record FireWindImpulse(Vec3 center, double radius, double strength,
    long startTick, int durationTicks, boolean nuclear) {
    public FireWindImpulse(Vec3 center, double radius, double strength,
        long startTick, int durationTicks) {
        this(center, radius, strength, startTick, durationTicks, false);
    }
    public FireWindImpulse {
        if (center == null || !center.isFinite() || !Double.isFinite(radius)
            || !Double.isFinite(strength) || radius <= 0.0 || strength <= 0.0
            || durationTicks <= 0) throw new IllegalArgumentException("Invalid fire wind impulse");
    }

    public boolean expired(final long now) {
        return now > startTick + effectiveDuration();
    }

    public long effectiveDuration() {
        double travelTicks = radius / shockSpeed();
        double pulseWidth = pulseWidth();
        if (!nuclear) return (long)Math.ceil(travelTicks + pulseWidth);
        double returnStart = Math.max(travelTicks + pulseWidth, durationTicks * 0.62);
        return (long) Math.ceil(Math.max(durationTicks,
            returnStart + travelTicks + pulseWidth * 1.18));
    }

    public Vec3 sample(final Vec3 position, final double now) {
        if (position == null || !position.isFinite()) return Vec3.ZERO;
        double factor = radialFactor(position.distanceToSqr(center), now);
        return factor == 0 ? Vec3.ZERO : position.subtract(center).scale(factor);
    }

    /** Signed multiplier for the offset from the centre. Allows accumulating
     * multiple fronts into one wind vector without allocating per impulse. */
    public double radialFactor(double distanceSquared, double now) {
        if (distanceSquared < 0.05 * 0.05 || distanceSquared >= radius * radius) return 0;
        double distance = Math.sqrt(distanceSquared);
        double elapsed = now - startTick;
        double shockSpeed = shockSpeed();
        double travelTicks = radius / shockSpeed;
        double pulseWidth = pulseWidth();
        double outwardAge = elapsed - distance / shockSpeed;
        double temporal = pulse(outwardAge, pulseWidth);
        double returnStart = Math.max(travelTicks + pulseWidth, durationTicks * 0.62);
        double returnAge = elapsed - returnStart - (radius - distance) / shockSpeed;
        if (nuclear) temporal -= pulse(returnAge, pulseWidth * 1.18) * 0.56;
        if (Math.abs(temporal) < 1.0E-5) return 0;
        double falloff = 0.35 + 0.65 * (1.0 - distance / radius);
        return strength * temporal * falloff / distance;
    }

    private double pulseWidth() {
        return nuclear ? Math.max(100.0, Math.min(180.0, durationTicks * 0.48))
            : Math.max(60.0, Math.min(120.0, durationTicks));
    }

    private double shockSpeed() {
        return WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK
            * (nuclear ? WarheadVisualMath.NUCLEAR_TIME_SCALE : 1.0);
    }

    private static double pulse(final double age, final double width) {
        if (age < 0.0 || age >= width) return 0.0;
        double normalized = age / width;
        return Math.sin(normalized * Math.PI) * (1.0 - normalized * 0.35);
    }
}
