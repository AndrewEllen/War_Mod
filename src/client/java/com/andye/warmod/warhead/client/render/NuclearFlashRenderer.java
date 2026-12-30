package com.andye.warmod.warhead.client.render;

import com.andye.warmod.warhead.WarheadVisualMath;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Initial nuclear flash that expands, contracts and fades without popping. */
public final class NuclearFlashRenderer {
    private NuclearFlashRenderer() { }

    public static void render(final PoseStack.Pose pose, final VertexConsumer buffer,
        final double age, final double distance, final float scale, final Quaternionf camera) {
        if (age < 0.0 || age >= WarheadVisualMath.FLASH_TICKS) return;
        float reach = (float) WarheadVisualMath.flashRadius(age, distance, scale);
        double fade = 1 - smoothstep(age / WarheadVisualMath.FLASH_TICKS);
        double peak = 1 - smoothstep((age - 19) / 60);
        double pulse = WarheadVisualMath.flashPeak(age, scale);
        // Broaden the bright core inside the existing haze, preserving the
        // original angular limit at close range and the outer culling bounds.
        float radius = (float) Math.min(distance * 0.54, reach * (0.42 + 0.58 * peak + 0.32 * pulse));
        Vec3 center = new Vec3(0, Math.min(distance * 0.06, 5.0 * scale), 0);
        // The white centre recedes before the surrounding golden haze.
        billboard(pose, buffer, center, reach * 1.45F, (0.54 + 0.26 * pulse) * fade, camera);
        billboard(pose, buffer, center, radius, 0.88 * peak + 0.12 * fade, camera);
        billboard(pose, buffer, center, radius * (float)(0.62 + 0.11 * pulse), peak, camera);
    }

    private static void billboard(final PoseStack.Pose pose,
        final VertexConsumer buffer, final Vec3 center, final float radius,
        final double alpha, final Quaternionf camera) {
        int packedAlpha = Mth.clamp((int) (alpha * 255.0), 0, 255);
        if (packedAlpha == 0) return;
        vertex(pose, buffer, center, -radius, -radius, 0.0F, 1.0F,
            packedAlpha, camera);
        vertex(pose, buffer, center, radius, -radius, 1.0F, 1.0F,
            packedAlpha, camera);
        vertex(pose, buffer, center, radius, radius, 1.0F, 0.0F,
            packedAlpha, camera);
        vertex(pose, buffer, center, -radius, radius, 0.0F, 0.0F,
            packedAlpha, camera);
    }

    private static void vertex(final PoseStack.Pose pose,
        final VertexConsumer buffer, final Vec3 center, final float x,
        final float y, final float u, final float v, final int alpha,
        final Quaternionf camera) {
        Vector3f offset = new Vector3f(x, y, 0.0F).rotate(camera);
        Vector3f normal = new Vector3f(0.0F, 0.0F, 1.0F).rotate(camera);
        buffer.addVertex(pose, (float) center.x + offset.x,
                (float) center.y + offset.y, (float) center.z + offset.z)
            .setColor(255, 248, 218, alpha).setUv(WarheadRenderPipelines.blastU(u, 4), v).setOverlay(0x000A0000)
            .setLight(0xF000F0).setNormal(pose, normal.x, normal.y, normal.z);
    }

    private static double smoothstep(final double value) {
        double t = WarheadVisualMath.clamp(value, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
