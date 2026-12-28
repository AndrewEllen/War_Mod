package com.andye.warmod.icbm.client;

import com.andye.warmod.icbm.IcbmConstants;
import net.minecraft.world.phys.Vec3;

/** Composition and density belong to the emission point, including after staging. */
public record IcbmTrailSample(Vec3 position, double ageTicks, float size, Vec3 drift,
    float rotation, float exhaust, float density) {

    public IcbmTrailSample(Vec3 position, double ageTicks, float size, Vec3 drift, float rotation) {
        this(position, ageTicks, size, drift, rotation, 0, 1);
    }

    public IcbmTrailSample aged(double ticks) {
        return new IcbmTrailSample(position, ticks, size, drift, rotation, exhaust, density);
    }

    /** Let the jet feed into smoke quickly, but give a thin vapor filament a
     * much longer feather. Evaluate from continuous age, not the LOD stride. */
    private double envelope() {
        double t = Math.clamp(ageTicks / (21 - 14 * exhaust), 0, 1);
        return density * t * t * (3 - 2 * t);
    }

    public double radius(double distance) {
        // Separate angular minima keep the two wakes distinct even at the far plane.
        double vapor = Math.max(distance * .0022, size * (.46 + .003 * ageTicks));
        double smoke = Math.max(distance * .0068, size * (1.5 + .013 * Math.min(450, ageTicks)));
        return (vapor + exhaust * (smoke - vapor)) * Math.sqrt(envelope());
    }

    public float opacity() {
        double vapor = .52 * Math.max(0, 1 - ageTicks / 960);
        double smoke = .89 * Math.pow(Math.max(0, 1 - ageTicks / IcbmConstants.TRAIL_LIFETIME_TICKS), .72);
        return (float) (envelope() * (vapor + exhaust * (smoke - vapor)));
    }
}
