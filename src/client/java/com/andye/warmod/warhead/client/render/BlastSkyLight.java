package com.andye.warmod.warhead.client.render;

import com.andye.warmod.WarMod;
import java.util.function.Supplier;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4f;

/** One camera-relative light, chosen before frustum culling. Nothing changes world time or block light. */
public final class BlastSkyLight {
    private static final Vector4f DARK = new Vector4f(0, 0, 0, 0);
    private static volatile Vector4f light = DARK;
    private static boolean unavailable;

    private BlastSkyLight() { }

    static Vector4f snapshot() { return light; }

    static void clear() {
        light = DARK;
        GroundRippleRenderer.clear();
    }

    static void apply(LevelRenderState state, Vec3 source, float intensity) {
        if (source == null || intensity <= 0 || state.cameraRenderState.fogType != FogType.NONE) {
            clear();
            return;
        }
        light = new Vector4f((float) source.x, (float) source.y, (float) source.z, intensity);
        if (WarheadRenderPipelines.compatibilityRendererActive()) return;

        // Vanilla uses interpolation weights for sky, clouds and fog.
        intensity = Math.min(intensity, 1.0F);
        // Tint the extracted frame only. Preserve the cloud setting, natural
        // sun/moon positions and the alpha of each cloud.
        var sky = state.skyRenderState;
        sky.skyColor = ARGB.srgbLerp(0.68F * intensity, sky.skyColor, 0xffdf9eb4);
        sky.starBrightness *= 1.0F - intensity;
        int clouds = state.cloudColor;
        state.cloudColor = ARGB.srgbLerp(0.90F * intensity, clouds,
            ARGB.color(ARGB.alpha(clouds), 0xffffbe80));
        var fog = state.cameraRenderState.fogData;
        if (fog != null && fog.color != null) {
            fog.color = new Vector4f(fog.color).lerp(
                new Vector4f(1.0F, 0.56F, 0.27F, fog.color.w), intensity * 0.74F);
        }
    }

    /** Iris is optional. Only resolve the registration API while building a
     * shader pipeline. The per-frame supplier reads an immutable snapshot. */
    public static void registerUniform(Object holder) {
        if (unavailable) return;
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.gl.uniform.UniformHolder");
            Class<?> freq = Class.forName("net.irisshaders.iris.gl.uniform.UniformUpdateFrequency");
            api.getMethod("uniform4f", freq, String.class, Supplier.class).invoke(holder,
                freq.getField("PER_FRAME").get(null), "warModBlast",
                (Supplier<Vector4f>) () -> light);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError problem) {
            unavailable = true;
            WarMod.LOGGER.warn("Iris blast light uniform unavailable", problem);
        }
    }
}
