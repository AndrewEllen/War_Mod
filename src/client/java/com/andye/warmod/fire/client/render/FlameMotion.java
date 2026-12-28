package com.andye.warmod.fire.client.render;

/** A connected combustion layer, rising hot lobes and separately curling wisps. */
final class FlameMotion {
    private FlameMotion() { }

    record Puff(double x, double y, double z, float radius, float aspect,
        float alpha, float heat, double progress) { }

    /** Fuel keeps burning while parcels above it rise and recycle. */
    static Puff surface(double time, float rootRadius, float heat,
        double variation, double phase, double windX, double windZ) {
        return surface(time, rootRadius, heat, variation, phase, windX, windZ, 0.28F);
    }

    static Puff surface(double time, float rootRadius, float heat,
        double variation, double phase, double windX, double windZ, float maximumRadius) {
        float radius = Math.min(maximumRadius, rootRadius * (float)(2.15 + variation * 0.30));
        float aspect = (float)(0.82 + variation * 0.22);
        double roll = Math.sin(time * (0.15 + variation * 0.10) + phase * Math.PI * 2);
        double x = windX + roll * rootRadius * 0.10;
        double z = windZ - roll * rootRadius * 0.06;
        double lean = Math.hypot(x, z), maximum = Math.min(rootRadius * 0.18, radius * 0.20);
        if (lean > maximum) { x *= maximum / lean; z *= maximum / lean; }
        // The source card already sits just outside the fuel. Sink the lower
        // part of this small mask into that surface, rather than lifting the
        // whole fire off it. Its dimensions and height stay fixed; texture flow
        // and independent lateral rolls provide motion without body pulsing.
        return new Puff(x, radius * aspect * 0.38 - 0.035, z, radius, aspect,
            (float)(0.98 + roll * 0.02),
            (float)Math.max(0, Math.min(1, heat * (1.14 + roll * 0.025))), 0.05);
    }

    /** Each small parcel rises, rolls and cools; the fuel footprint never scales. */
    static Puff puff(double time, double period, float rootRadius, float envelope, float heat,
        double variation, double phase, double windX, double windZ) {
        double progress = time / period + phase;
        progress -= Math.floor(progress);
        // These sizes, rise speeds and cooling rates come from the earlier
        // distant particle renderer. No ground-heavy flame PNG or ribbon warp.
        double curl = Math.sin(time * (0.16 + variation * 0.13)
            + phase * Math.PI * 2) * (0.04 + progress * 0.16);
        double x = windX + curl;
        double z = windZ - curl * 0.48;
        double lean = Math.hypot(x, z), maximum = rootRadius * 0.85;
        if (lean > maximum) { x *= maximum / lean; z *= maximum / lean; }
        double fade = smooth(progress / 0.14) * smooth((1 - progress) / 0.16);
        return new Puff(x, 0.035 + Math.pow(progress, 1.35) * envelope * (0.72 + variation * 0.48), z,
            (float)(rootRadius * (0.94 + variation * 0.66) * (1 - progress * 0.44)),
            (float)(1.30 + variation * 0.76),
            (float)(Math.pow(1 - progress, 0.22) * fade),
            (float)Math.max(0.0, Math.min(1.0, heat * (1.16 - progress * 0.48))), progress);
    }

    /** Small tongues peel off, curl sideways and vanish before their next birth. */
    static Puff wisp(double time, double period, float rootRadius, float envelope, float heat,
        double variation, double phase, double windX, double windZ) {
        double progress = time / period + phase;
        progress -= Math.floor(progress);
        double curl = Math.sin(progress * 7.5 + phase * Math.PI * 2 + time * 0.04)
            * rootRadius * (0.08 + progress * 0.62);
        double fade = smooth(progress / 0.12) * smooth((1 - progress) / 0.22);
        return new Puff(windX + curl, 0.08 + progress * envelope * (0.58 + variation * 0.50),
            windZ - curl * 0.65, (float)(rootRadius * (0.32 + variation * 0.39) * (1 - progress * 0.50)),
            (float)(1.55 + variation * 1.06), (float)(fade * (1 - progress * 0.60)),
            (float)Math.max(0, Math.min(1, heat * (1.12 - progress * 0.35))), progress);
    }

    private static double smooth(double value) {
        double t = Math.max(0, Math.min(1, value)); return t * t * (3 - 2 * t);
    }

    static double smokeWindExposure(double progress) {
        double t = Math.max(0, Math.min(1, (progress - 0.04) / 0.54));
        return 0.025 + 0.325 * t * t * (3 - 2 * t);
    }

}
