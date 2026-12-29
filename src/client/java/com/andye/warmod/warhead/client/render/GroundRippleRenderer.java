package com.andye.warmod.warhead.client.render;

import com.andye.warmod.WarMod;
import com.andye.warmod.warhead.NuclearCloudDynamics;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.Optional;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

/** Render once after the world (including Iris, if present) and before the hand.
 * Treat displacement as optical only. No block, collision or depth writes. */
public final class GroundRippleRenderer {
    static final int MAX_FRONTS = 4;
    record Wave(Vec3 source, float radius, float height, float width, float air, float score) {}

    /** Keep the strongest fronts for the current camera. Each contributes
     * both terrain motion and optical refraction in a single colour copy. */
    static void collect(Wave[] waves, Vec3 source, float radius, float reach,
            float scale, boolean nuclear, float shellFade) {
        if (!(radius > 0 && radius < reach)) return;
        float width = (nuclear ? 24 : 13) * Math.max(0.55F, scale);
        float height = (nuclear ? 2.25F : 1.13F) * scale
            * Math.min(1, radius / width) * Math.min(1, (reach - radius) / width)
            / (1 + 0.75F * radius / reach);
        float air = shellFade * Math.min(1, height * 1.8F);
        float score = height / (1 + (float)Math.abs(source.length() - radius) / width);
        for (int i = 0; i < waves.length; i++) {
            if (waves[i] != null && waves[i].score >= score) continue;
            System.arraycopy(waves, i, waves, i + 1, waves.length - i - 1);
            waves[i] = new Wave(source, radius, height, width, air, score);
            return;
        }
    }

    static final int MAX_HEAT = 2;
    record Heat(Vec3 center, float radius, float strength, float time, float score) {}

    static void blastHeat(Heat[] output, BlastView view, Vec3 offset, double age,
            boolean nuclear, float scale) {
        float intensity = BlastRadiance.intensity(age, nuclear);
        if (intensity < 0.01F) return;
        float radius = nuclear ? NuclearCloudDynamics.bodyRadius(age, scale)
            : (2 + 15 * scale) * (float)-Math.expm1(-age / 5);
        double lift = nuclear ? NuclearCloudDynamics.capHeight(age, scale) : radius * 0.58;
        collectHeat(output, view, offset.add(0, lift + radius * 0.92, 0),
            radius * 1.18F, intensity, (float)age * 0.052F);
    }

    static void collectHeat(Heat[] output, BlastView view, Vec3 center, float radius,
            float strength, float time) {
        if (!(radius > 0.15F && strength > 0) || !view.visible((float)center.x,
                (float)center.y, (float)center.z, radius)) return;
        // Fade out inside the source, where there's no backdrop to distort.
        float distance = (float)center.length();
        float size = radius / Math.max(0.01F, distance);
        strength *= Math.clamp((1 - size) * 3, 0, 1) * Math.clamp((size - 0.009F) * 36, 0, 1);
        if (strength < 0.01F) return;
        float score = strength * Math.min(size, 0.25F);
        for (int i = 0; i < output.length; i++) {
            if (output[i] != null && output[i].score >= score) continue;
            System.arraycopy(output, i, output, i + 1, output.length - i - 1);
            output[i] = new Heat(center, radius, strength, time, score);
            return;
        }
    }

    private record Front(Wave[] waves, BlastWaterSurface.Pulse water, BlastWaterSurface.Patch patch,
            Vector4f light, float haze, Heat[] heat) {}
    private static final int BYTES = 2 * 64 + (MAX_FRONTS * 2 + 5 + MAX_HEAT * 2) * 16;
    private static GpuTexture waterMap;
    private static GpuTextureView waterView;
    private static BlastWaterSurface.Patch uploaded;
    private static volatile Front front;
    private static RenderPipeline pipeline;
    private static TextureTarget scene;
    private static GpuBuffer parameters;
    private static boolean failed;

    private GroundRippleRenderer() {}

    static void clear() {
        front = null;
    }

    static boolean needsSceneLight() {
        return WarheadRenderPipelines.portable() && BlastSkyLight.snapshot().w > 0.001F;
    }

    static void setFront(Wave[] waves, BlastWaterSurface.Pulse water, BlastWaterSurface.Patch patch,
            float haze, Heat[] heat) {
        Vector4f light = needsSceneLight() ? BlastSkyLight.snapshot() : null;
        front = waves[0] == null && patch == null && light == null && haze <= 0 && heat[0] == null
            ? null : new Front(waves, water, patch, light, haze, heat);
    }

    public static void render(GameRenderer renderer) {
        Front wave = front;
        if (wave == null || failed) return;
        var main = renderer.mainRenderTarget();
        var depth = main.getDepthTextureView();
        var color = main.getColorTexture();
        if (color == null || depth == null || main.getColorTextureView() == null) return;
        var camera = renderer.gameRenderState().levelRenderState.cameraRenderState;
        // A shell can refract sky and distant terrain beyond depthFar.
        // An observer inside it can only see the terrain ripple.
        boolean visible = wave.heat[0] != null || wave.haze > 0 || wave.patch != null || wave.light != null;
        for (Wave w : wave.waves) {
            if (w == null) break;
            double range = w.source.length();
            if ((w.air > 0 && range > w.radius)
                    || Math.abs(range - w.radius) <= camera.depthFar + 3 * w.width) visible = true;
        }
        if (!visible) return;
        try {
            var device = RenderSystem.getDevice();
            if (pipeline == null) {
                var id = Identifier.fromNamespaceAndPath(WarMod.MOD_ID, "core/ground_ripple");
                var builder = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
                    .withLocation(id).withVertexShader(id).withFragmentShader(id)
                    .withBindGroupLayout(BindGroupLayout.builder()
                        .withSampler("WorldColor").withSampler("WorldDepth").withSampler("SurfaceHeight")
                        .withUniform("WaveInfo", UniformType.UNIFORM_BUFFER).build())
                    .withCull(false);
                if (device.getDeviceInfo().isZZeroToOne()) builder.withShaderDefine("ZERO_ONE_NDC");
                pipeline = builder.build();
                if (!device.precompilePipeline(pipeline).isValid()) {
                    throw new IllegalStateException("Ground ripple shader did not compile");
                }
                parameters = device.createBuffer(() -> "War Mod ripple parameters",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, BYTES);
            }
            if (scene == null || scene.width != main.width || scene.height != main.height
                    || scene.getColorTexture().getFormat() != color.getFormat()) {
                if (scene != null) scene.destroyBuffers();
                scene = new TextureTarget("War Mod ripple color", main.width, main.height, false, color.getFormat());
            }

            var commands = device.createCommandEncoder();
            final int size = BlastWaterSurface.SIZE;
            if (waterMap == null) {
                waterMap = device.createTexture(() -> "War Mod waterline",
                    GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
                    GpuFormat.R32_FLOAT, size, size, 1, 1);
                waterView = device.createTextureView(waterMap);
            }
            if (wave.patch != null && wave.patch != uploaded) {
                // Reuse the texture for all frames between terrain updates.
                try (var memory = MemoryStack.stackPush()) {
                    var data = memory.malloc(size * size * Float.BYTES);
                    data.asFloatBuffer().put(wave.patch.water());
                    commands.writeToTexture(waterMap, data, 0, 0, 0, 0, size, size);
                }
                uploaded = wave.patch;
            }
            try (var memory = MemoryStack.stackPush()) {
                var bytes = memory.malloc(BYTES);
                var clip = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix);
                clip.get(0, bytes);
                clip.invert().get(64, bytes);
                bytes.position(128);
                for (Wave w : wave.waves) {
                    if (w == null) {
                        for (int i = 0; i < 8; i++) bytes.putFloat(0);
                        continue;
                    }
                    boolean land = Math.abs(w.source.length() - w.radius) <= camera.depthFar + 3 * w.width;
                    bytes.putFloat((float)w.source.x).putFloat((float)w.source.y)
                        .putFloat((float)w.source.z).putFloat(w.radius);
                    bytes.putFloat(land ? w.height : 0).putFloat(w.width).putFloat(w.air).putFloat(0);
                }
                var water = wave.water;
                if (water != null && wave.patch != null) {
                    bytes.putFloat((float)water.source().x).putFloat((float)water.source().y)
                        .putFloat((float)water.source().z).putFloat(water.radius());
                } else {
                    bytes.putLong(0).putLong(0);
                }
                if (wave.patch != null) {
                    bytes.putFloat((float)(camera.pos.x - wave.patch.x())).putFloat((float)(camera.pos.z - wave.patch.z()))
                        .putFloat((float)camera.pos.y).putFloat((float)(wave.patch.plane() - camera.pos.y));
                } else {
                    bytes.putLong(0).putLong(0);
                }
                if (water != null && wave.patch != null) {
                    bytes.putFloat(water.speed()).putFloat(water.reach()).putFloat(water.strength())
                        .putFloat(BlastWaterSurface.DECAY_TICKS);
                } else {
                    bytes.putLong(0).putLong(0);
                }
                if (wave.light != null) {
                    bytes.putFloat(wave.light.x).putFloat(wave.light.y).putFloat(wave.light.z).putFloat(wave.light.w);
                } else {
                    bytes.putLong(0).putLong(0);
                }
                bytes.putFloat(wave.haze).putFloat(0).putLong(0);
                for (Heat heat : wave.heat) {
                    if (heat == null) {
                        bytes.putLong(0).putLong(0).putLong(0).putLong(0);
                        continue;
                    }
                    bytes.putFloat((float)heat.center.x).putFloat((float)heat.center.y)
                        .putFloat((float)heat.center.z).putFloat(heat.radius);
                    bytes.putFloat(heat.strength).putFloat(heat.time).putLong(0);
                }
                commands.writeToBuffer(parameters.slice(), bytes.flip());
            }
            commands.copyTextureToTexture(color, scene.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
            var samplers = RenderSystem.getSamplerCache();
            try (var pass = commands.createRenderPass(() -> "War Mod ground wave",
                    main.getColorTextureView(), Optional.empty())) {
                pass.setPipeline(pipeline);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("WaveInfo", parameters);
                pass.bindTexture("WorldColor", scene.getColorTextureView(), samplers.getClampToEdge(FilterMode.LINEAR));
                pass.bindTexture("WorldDepth", depth, samplers.getClampToEdge(FilterMode.NEAREST));
                pass.bindTexture("SurfaceHeight", waterView, samplers.getClampToEdge(FilterMode.NEAREST));
                pass.draw(3, 1, 0, 0);
            }
        } catch (RuntimeException problem) {
            failed = true;
            WarMod.LOGGER.warn("Ground ripple unavailable", problem);
        }
    }

    public static void close() {
        clear();
        BlastWaterSurface.clear();
        if (waterView != null) waterView.close();
        if (waterMap != null) waterMap.close();
        waterView = null;
        waterMap = null;
        uploaded = null;
        if (parameters != null) parameters.close();
        if (scene != null) scene.destroyBuffers();
        parameters = null;
        scene = null;
        pipeline = null;
        failed = false;
    }
}
