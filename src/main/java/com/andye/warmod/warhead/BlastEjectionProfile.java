package com.andye.warmod.warhead;

import net.minecraft.util.Mth;

/** A reproducible fracture pattern shared by actual blocks and client dust.
 * Sparse blasts still displace soil even when no distinct jet clears the rim. */
public record BlastEjectionProfile(int count, float heading, float sweep, float elevationBias, float power) {
    public static BlastEjectionProfile create(long seed, float scale, boolean nuclear) {
        float size = Mth.clamp((scale - 0.34F) / 1.04F, 0, 1);
        float quiet = nuclear ? 0.035F : 0.43F - 0.35F * size;
        int limit = nuclear ? 15 : 4 + Math.round(5 * size);
        int count = sample(seed, 0) < quiet ? 0
            : 1 + (int)(limit * Math.pow(sample(seed, 1), nuclear ? 0.54 : 0.87));
        float sweep = sample(seed, 2) < 0.45F ? 0.77F + 2.14F * sample(seed, 3) : Mth.TWO_PI;
        return new BlastEjectionProfile(count, Mth.TWO_PI * sample(seed, 4), sweep,
            sample(seed, 5), (0.97F + 0.23F * sample(seed, 6)) * (1 + Math.min(3.55F, scale) * 0.16F));
    }

    public float headingAt(int i, float jitter) {
        return heading + sweep * ((i + 0.08F + 0.84F * jitter) / Math.max(1, count) - 0.5F);
    }

    public double drive(double x, double z) {
        if (count == 0) return 0.74 * power;
        if (sweep >= Mth.TWO_PI) return power;
        double along = x * Mth.cos(heading) + z * Mth.sin(heading);
        return power * (0.48 + 0.85 * Mth.clamp((along - Math.cos(0.5 * sweep) + 0.5) / 0.61, 0, 1));
    }

    public double elevation(double x, double z) {
        double across = z * Mth.cos(heading) - x * Mth.sin(heading);
        return Mth.clamp(elevationBias + 0.38 * Math.sin(across * 5.2), 0, 1);
    }

    private static float sample(long seed, int index) {
        long bits = seed + 0x9E3779B97F4A7C15L * (index + 1);
        bits = (bits ^ (bits >>> 30)) * 0xBF58476D1CE4E5B9L;
        bits = (bits ^ (bits >>> 27)) * 0x94D049BB133111EBL;
        return ((bits ^ (bits >>> 31)) >>> 40) * 0x1.0p-24F;
    }
}
