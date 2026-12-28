package com.andye.warmod.warhead.client.render;

import static com.andye.warmod.warhead.client.render.GroundDustFrontRenderer.mix;
import static com.andye.warmod.warhead.client.render.GroundDustFrontRenderer.smoothstep;
import static com.andye.warmod.warhead.client.render.GroundDustFrontRenderer.unit;

import com.andye.warmod.warhead.client.ClientDebrisBatchManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Sparse textured smoke puffs following real launched block trajectories. */
public final class DebrisTrailRendererV7 {
    private DebrisTrailRendererV7() { }

    public static void render(final PoseStack.Pose pose, final VertexConsumer buffer,
        final ClientDebrisBatchManager.RenderSample sample, final Vec3 wind,
        final Vec3 cameraPosition, final Quaternionf cameraOrientation) {
        if (sample.emissions().isEmpty()) return;
        Basis basis = Basis.from(cameraOrientation);
        long base = mix(sample.batchId().getMostSignificantBits()
            ^ sample.batchId().getLeastSignificantBits()
            ^ sample.pieceIndex() * 0x9E3779B97F4A7C15L);
        for (var emission : sample.emissions()) {
            // The emission tick stays stable when old samples drop out.
            float t = sample.age() - emission.tick();
            long seed = mix(base ^ emission.tick() * 0xD1B54A32D192ED03L);
            float grit = unit(seed, 0);
            float life = ClientDebrisBatchManager.TRAIL_TICKS * (0.68F + 0.32F * (1 - grit));
            float alpha = opacity(t, life);
            if (alpha < 0.013F) continue;
            float spread = 1 - (float)Math.exp(-0.095F * t);
            Vec3 center = advect(emission.position(), emission.velocity(), wind, t, grit)
                .subtract(cameraPosition).add(
                    signed(seed, 1) * spread, signed(seed, 2) * spread * 0.45,
                    signed(seed, 3) * spread);
            float radius = (0.27F + unit(seed, 4) * 0.31F) * sample.scale()
                * (0.62F + (1.15F - 0.54F * grit) * spread);
            int tone = (int)(101 + 90 * unit(seed, 5) - 28 * grit);
            billboard(pose, buffer, center, radius, unit(seed, 6) * Mth.TWO_PI
                + signed(seed, 7) * spread * 1.86F, tone, tone - 8, tone - 17,
                alpha * (0.48F + 0.24F * unit(seed, 8)), basis);
        }
    }

    static float opacity(float age, float life) {
        return smoothstep(age / 1.5F) * (1 - smoothstep((age / life - 0.09F) / 0.91F));
    }

    // Closed form of dv/dt = drag * (wind - v) - gravity. Dust shed
    // on descent inherits the downward velocity as well as lateral speed.
    static Vec3 advect(Vec3 origin, Vec3 velocity, Vec3 wind, double age, float grit) {
        double drag = 0.17 - 0.107 * grit;
        double carry = -Math.expm1(-drag * age) / drag;
        double slip = age - carry;
        double air = slip * (0.075 - 0.05 * grit);
        return origin.add(velocity.x * carry + wind.x * air,
            velocity.y * carry - (0.027 + 0.025 * grit) * slip / drag,
            velocity.z * carry + wind.z * air);
    }

    private static void billboard(final PoseStack.Pose pose,
        final VertexConsumer buffer, final Vec3 center, final float radius,
        final float rotation, final int red, final int green, final int blue,
        final float alpha, final Basis basis) {
        float cosine = Mth.cos(rotation);
        float sine = Mth.sin(rotation);
        vertex(pose, buffer, center, -radius, -radius, cosine, sine,
            0.0F, 1.0F, red, green, blue, alpha, basis);
        vertex(pose, buffer, center, radius, -radius, cosine, sine,
            1.0F, 1.0F, red, green, blue, alpha, basis);
        vertex(pose, buffer, center, radius, radius, cosine, sine,
            1.0F, 0.0F, red, green, blue, alpha, basis);
        vertex(pose, buffer, center, -radius, radius, cosine, sine,
            0.0F, 0.0F, red, green, blue, alpha, basis);
    }

    private static void vertex(final PoseStack.Pose pose,
        final VertexConsumer buffer, final Vec3 center, final float localX,
        final float localY, final float cosine, final float sine,
        final float u, final float v, final int red, final int green,
        final int blue, final float alpha, final Basis basis) {
        float rotatedX = localX * cosine - localY * sine;
        float rotatedY = localX * sine + localY * cosine;
        float offsetX = basis.right.x * rotatedX + basis.up.x * rotatedY;
        float offsetY = basis.right.y * rotatedX + basis.up.y * rotatedY;
        float offsetZ = basis.right.z * rotatedX + basis.up.z * rotatedY;
        buffer.addVertex(pose, (float) center.x + offsetX,
                (float) center.y + offsetY, (float) center.z + offsetZ)
            .setColor(red, green, blue,
                Mth.clamp((int) (alpha * 255.0F), 0, 255))
            .setUv(WarheadRenderPipelines.blastU(u, 3), v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xB000B0)
            .setNormal(pose, basis.normal.x, basis.normal.y, basis.normal.z);
    }

    private record Basis(Vector3f right, Vector3f up, Vector3f normal) {
        private static Basis from(final Quaternionf camera) {
            return new Basis(new Vector3f(1.0F, 0.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 1.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 0.0F, 1.0F).rotate(camera));
        }
    }

    private static float signed(final long value, final int lane) {
        return unit(value, lane) * 2.0F - 1.0F;
    }
}
