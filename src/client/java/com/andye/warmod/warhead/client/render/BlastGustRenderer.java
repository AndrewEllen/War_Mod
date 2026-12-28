package com.andye.warmod.warhead.client.render;

import static com.andye.warmod.warhead.client.render.ConventionalBlastVisualV5.billboard;
import static com.andye.warmod.warhead.client.render.ConventionalBlastVisualV5.signed;
import static com.andye.warmod.warhead.client.render.ConventionalBlastVisualV5.unit;

import com.andye.warmod.warhead.client.BlastGust;
import com.andye.warmod.warhead.client.FalloutDrift;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** One bounded field for the local pressure gust, batched with world smoke.
 * Broad dusty eddies lag the low mass, fast moving grit and cooling sparks. */
final class BlastGustRenderer {
    private BlastGustRenderer() {}

    // Repeat a world-space field at its invisible perimeter. Walking through it
    // changes which flakes pass the camera, without emitting persistent particles.
    private static float wrap(double x, int width) {
        return (float)(x - width * Math.floor(x / width + 0.5));
    }

    static void drift(PoseStack.Pose pose, VertexConsumer buffer, FalloutDrift.Frame f,
                      Vec3 camera, Quaternionf orientation) {
        var basis = ConventionalBlastVisualV5.Basis.from(orientation);
        float age = (float)f.age();
        for (int i = 0; i < 490; i++) {
            long seed = f.seed() + 0x59B2CCE9L * i;
            float kind = unit(seed, 0);
            boolean smoke = kind < 0.18F;
            boolean spark = kind > 0.955F;
            float t = age * (0.021F + 0.019F * unit(seed, 1)) + i * 3.9F;
            float drag = 0.56F + unit(seed, 2) * 0.94F;
            float x = wrap(f.source().x - camera.x + f.offset().x * drag
                + 36 * unit(seed, 3) + 0.92F * Mth.sin(t), 36);
            float z = wrap(f.source().z - camera.z + f.offset().z * drag
                + 36 * unit(seed, 4) + 0.96F * Mth.cos(t * 0.74F), 36);
            float y = wrap(f.source().y - camera.y + 9 * unit(seed, 5)
                + 0.73F * Mth.sin(t * 1.2F) - age * (smoke ? 0.003 : 0.009) * drag, 9);
            float d2 = x*x + z*z + y*y;
            if (d2 < 0.18F || d2 >= 289 || Math.abs(y) > 4.4F) continue;
            float fade = f.gain() * Math.min(1, (289 - d2) / 86) * Math.min(1, 4.4F - Math.abs(y))
                * Math.min(1, (d2 - 0.18F) / (smoke ? 17 : 2)) * (0.77F + 0.23F * Mth.cos(t));
            float size = (0.49F + unit(seed, 6)) * (smoke ? 1.55F + 0.31F * Mth.sin(t) : 0.046F);
            float heat = spark ? Math.clamp((490 - age) / 280, 0F, 1F) : 0;
            int base = smoke ? BlastRadiance.mix(0x787573, 0xD1D1CD, unit(seed, 7))
                : BlastRadiance.mix(0x514F4D, 0xE0DDD6, unit(seed, 7));
            int rgb = BlastRadiance.mix(base, 0xFF9B43, heat);
            billboard(pose, buffer, x, y, z, size, t, rgb >> 16, rgb >> 8 & 255, rgb & 255,
                fade * (smoke ? 0.18F : 0.93F), BlastRadiance.light(0xB00070, heat), basis,
                spark ? 2 : 3);
        }
    }

    static void render(PoseStack.Pose pose, VertexConsumer buffer, BlastGust.Frame frame,
                       Vec3 camera, Quaternionf orientation) {
        BlastGust gust = frame.gust();
        Vec3 origin = gust.eye().subtract(camera);
        if (origin.lengthSqr() > 48 * 48) return;
        var basis = ConventionalBlastVisualV5.Basis.from(orientation);
        float dx = (float)gust.direction().x, dz = (float)gust.direction().z;
        float duration = gust.duration();
        float age = (float)frame.age();
        int count = (int)((gust.nuclear() ? 460 : 260) * Math.sqrt(gust.gain()));
        for (int i = 0; i < count; i++) {
            long seed = gust.seed() + i * 0x456A7135L;
            float k = unit(seed, 0);
            boolean smoke = k < 0.21F;
            boolean ember = k > (gust.inward() ? 0.89F : 0.83F);
            float wave = unit(seed, 1);
            float t = age - wave * wave * duration * (smoke ? 0.34F : 0.66F);
            if (t < 0) continue;
            float life = (smoke ? 53 : 21) * (0.64F + unit(seed, 2));
            if (t >= life) continue;
            float u = t / life;
            float drift = (float)-Math.expm1(-2.6F * u);
            float from = (gust.inward() ? -6 : -16) * (0.26F + unit(seed, 3));
            float travel = (gust.inward() ? 26 : 31) * (0.53F + unit(seed, 4));
            float along = from + travel * drift * (smoke ? 0.60F : 1);
            float eddy = i + u * 5.3F;
            float cross = signed(seed, 5) * (smoke ? 13 : 8) + Mth.sin(eddy) * 0.81F;
            float x = (float)origin.x + dx * along - dz * cross;
            float z = (float)origin.z + dz * along + dx * cross;
            float y = (float)origin.y - 1.46F + unit(seed, 6) * (smoke ? 2.6F : 4.6F)
                + (1.7F + signed(seed, 7)) * drift + 0.35F * Mth.cos(eddy) - u * u * 4.4F;
            float d2 = x*x + y*y + z*z;
            if (d2 < 0.20F) continue;
            float fade = Math.min(1, t / 3) * Math.min(1, (1 - u) * 4)
                * Math.min(1, (duration - age) / 16) * (1 - wave * 0.58F)
                * Math.min(1, (d2 - 0.2F) / (smoke ? 9 : 1));
            float size = (0.5F + unit(seed, 8)) * (smoke ? 1.42F + 1.6F * u : ember ? 0.046F : 0.069F);
            int rgb = ember ? BlastRadiance.mix(0xFFCD77, 0xAD4420, u)
                : smoke ? 0xB7B0AB : BlastRadiance.mix(0x493F39, 0xB8AFA6, unit(seed, 9));
            int steps = ember ? 4 : 1;
            for (int j = 0; j < steps; j++) {
                float behind = j * (1 - drift) * 0.092F;
                billboard(pose, buffer, x - dx * behind, y, z - dz * behind,
                    size * (1 - j * 0.16F), eddy, rgb >> 16, rgb >> 8 & 255, rgb & 255,
                    fade * gust.gain() * (smoke ? 0.21F : 0.96F) * (1 - j * 0.24F),
                    ember ? 0xF000F0 : 0xA00090, basis, ember ? 2 : 3);
            }
        }
    }
}
