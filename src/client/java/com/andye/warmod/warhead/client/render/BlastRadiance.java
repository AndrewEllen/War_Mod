package com.andye.warmod.warhead.client.render;

import net.minecraft.util.Mth;

/** A common cooling curve and palette for the fire, light scattered by the
 * surrounding smoke and the ground haze. No dynamic world light updates. */
final class BlastRadiance {
    private BlastRadiance() { }

    static float intensity(double age, boolean nuclear) {
        if (age < 0) return 0;
        float t = Mth.clamp((float)(nuclear ? (age - 76) / 244 : (age - 18) / 126), 0, 1);
        return 1 - t * t * (3 - 2 * t);
    }

    static float conventionalSky(double age, double distance, float scale) {
        if (age < 0 || age > 90) return 0;
        double reach = 75 + 280 * scale;
        double x = distance / reach;
        return (float)((0.22 * Math.exp(-age / 7.5) + 0.11 * Math.exp(-age / 26))
            * Math.min(1.2, scale) / (1 + x * x));
    }

    // The bright region contracts into the core while the soot rises.
    static float scatter(float intensity, float x, float y, float z, float radius, float density) {
        if (intensity <= 0) return 0;
        float reach = radius * (0.65F + 1.45F * intensity);
        return intensity * (0.52F + density * 0.48F)
            / (1 + (x * x + y * y + z * z) / (reach * reach));
    }

    // Correlated, rolling pockets in the local frame of the rising gas.
    // Positive folds cool first. The creases between them retain their heat.
    static float soot(float x, float y, float z, float phase) {
        float shear = Mth.sin(3.2F * z - 2.6F * y + phase);
        float lobe = Mth.sin(6.3F * x + 1.6F * shear + phase)
            + Mth.cos(7.4F * y - 2.8F * x + shear - phase * 1.3F)
            + 0.67F * Mth.sin(8.1F * z + 2.5F * x + 1.1F * shear)
            + 0.39F * Mth.cos(14.3F * x + 12.7F * y - 7.6F * z + phase);
        float t = Mth.clamp(0.41F + 0.51F * lobe, 0, 1);
        return t * t * (3 - 2 * t);
    }

    static int warm(int rgb, float light) {
        if (light <= 0) return rgb;
        int red = rgb >> 16 & 255, green = rgb >> 8 & 255, blue = rgb & 255;
        return Math.min(255, red + (int)(202 * light)) << 16
            | Math.min(255, green + (int)(149 * light * (0.57F + 0.43F * light))) << 8
            | Math.min(255, blue + (int)(65 * light * light));
    }

    static int light(int ambient, float energy) {
        int emission = (int)(240 * Math.min(1, energy * 1.85F));
        return (ambient & 0xFFFF0000) | Math.max(ambient & 255, emission);
    }

    // Retain some blue in every hot lobe. Very low green becomes pure red
    // after tonemapping and used to leave isolated red dots in cooling ash.
    static int fire(float heat) {
        if (heat < 0.38F) return mix(0x493F3C, 0xCA6925, heat / 0.38F);
        if (heat < 0.72F) return mix(0xCA6925, 0xFFB738, (heat - 0.38F) / 0.34F);
        return mix(0xFFB738, 0xFFF6BA, (heat - 0.72F) / 0.28F);
    }

    static int mix(int a, int b, float weight) {
        float t = Mth.clamp(weight, 0, 1);
        return Mth.lerpInt(t, a >> 16, b >> 16) << 16
            | Mth.lerpInt(t, a >> 8 & 255, b >> 8 & 255) << 8
            | Mth.lerpInt(t, a & 255, b & 255);
    }
}
