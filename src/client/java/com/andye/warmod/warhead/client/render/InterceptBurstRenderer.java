package com.andye.warmod.warhead.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.SplittableRandom;

/** A small airborne conventional burst. No ground shock, nuclear glare or fallout. */
final class InterceptBurstRenderer {
    static final int LIFETIME = 67;

    private InterceptBurstRenderer() {}

    static void render(PoseStack.Pose pose, VertexConsumer buffer, double age, long seed, double distance) {
        if (age < 0 || age >= LIFETIME) return;
        var rng = new SplittableRandom(seed);
        // A minimum apparent width keeps the core visible above distant terrain.
        double scale = Math.clamp(distance / 1050.0, 1, 3.6);
        double radius = scale * (1.8 + 9.0 * -Math.expm1(-age / 6));
        double flash = Math.exp(-age / 3.25);
        double cooling = Math.exp(-age / 15.0);
        double tail = 1 - smooth(age / LIFETIME);
        double roll = 0.012 * age;
        for (int i = 0; i < 14; i++) {
            double angle = i * 2.4 + rng.nextDouble(-0.28, 0.28) + roll;
            double spread = radius * (0.28 + rng.nextDouble() * 0.79);
            double x = Math.cos(angle) * spread;
            double y = Math.sin(angle) * spread * 0.85 + age * scale * rng.nextDouble(0.03, 0.11);
            double size = radius * rng.nextDouble(0.42, 0.95);
            double heat = Math.min(1, cooling * rng.nextDouble(0.66, 1.45));
            disc(pose, buffer, x, y, size, 80 + 175 * Math.min(1, 3.6 * heat),
                38 + 169 * heat, 26 + 97 * heat * heat, 0.90 * tail, 13);
        }
        disc(pose, buffer, 0, 0, radius * (1.32 + 1.52 * flash),
            255, 111 + 141 * cooling, 26 + 206 * cooling, 1 - smooth(age / 31), 13);
        disc(pose, buffer, 0, 0, scale * (7 + 27 * flash),
            255, 246, 215, flash, 8);
        for (int i = 0; i < 25; i++) {
            double angle = rng.nextDouble(Math.PI * 2);
            double life = rng.nextDouble(15, 48);
            double travel = scale * rng.nextDouble(10, 35) * -Math.expm1(-age / 12.0);
            double size = scale * rng.nextDouble(0.55, 1.38);
            if (age >= life) continue;
            double glow = 1 - smooth(age / life);
            double x = Math.cos(angle) * travel;
            double fall = 0.009 * age * age * scale;
            double y = Math.sin(angle) * travel - fall;
            disc(pose, buffer, x, y, size, 255, 110 + 100 * glow, 46, glow, 13);
            disc(pose, buffer, x * 0.93, (y + fall) * 0.93 - 0.82 * fall,
                size * 0.76, 255, 108, 32, glow * 0.62, 13);
        }
    }

    private static double smooth(double t) {
        t = Math.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static void disc(PoseStack.Pose pose, VertexConsumer buffer, double x, double y,
            double r, double red, double green, double blue, double opacity, int material) {
        if (opacity < 0.004) return;
        int argb = (int)(opacity * 255) << 24 | (int)red << 16 | (int)green << 8 | (int)blue;
        float left = WarheadRenderPipelines.blastU(0, material);
        vertex(pose, buffer, x - r, y - r, left, 1, argb);
        vertex(pose, buffer, x + r, y - r, left + 1, 1, argb);
        vertex(pose, buffer, x + r, y + r, left + 1, 0, argb);
        vertex(pose, buffer, x - r, y + r, left, 0, argb);
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, double x, double y,
            float u, float v, int argb) {
        buffer.addVertex(pose, (float)x, (float)y, 0).setColor(argb).setUv(u, v)
            .setOverlay(0).setLight(0xF000F0).setNormal(pose, 0, 0, 1);
    }
}
