package com.andye.warmod.warhead.client.render;

import com.andye.warmod.warhead.WarheadVisualMath;
import com.andye.warmod.warhead.client.TerrainShockfrontNode;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Compact terrain-node ground detail with a bounded CPU fallback. */
public final class GroundDustFrontRenderer {
    private static final long DUST_CHANNEL = 0x445553545F4E4F44L;
    private static final long SETTLED_SMOKE_CHANNEL = 0x534554544C45444CL;
    private static final Set<Long> CLAIMED_NODES = new HashSet<>();

    private GroundDustFrontRenderer() { }

    /**
     * Keeps overlapping conventional shock fronts from submitting the same
     * terrain-node card more than once in a render frame. The node
     * position is shared by the existing terrain sampler, so this is both
     * deterministic and substantially cheaper than per-billboard collision.
     */
    static void beginFrame() {
        CLAIMED_NODES.clear();
    }

    static boolean claimSettledSmokeNode(final long packedNode) {
        return CLAIMED_NODES.add(mix(packedNode ^ SETTLED_SMOKE_CHANNEL));
    }

    public static void render(final PoseStack.Pose pose, final VertexConsumer buffer,
        final List<TerrainShockfrontNode> nodes, final Vec3 impactPosition, final long gameTime,
        final WarheadMesh.Lod lod, final float densityScale, final boolean nuclear,
        final Quaternionf cameraOrientation) {
        if (nodes == null || nodes.isEmpty()) return;
        int maximum = switch (lod) {
            case NEAR -> 256;
            case MEDIUM -> 128;
            case FAR -> 64;
        };
        float detailScale = Mth.clamp((float) Math.sqrt(
            WarheadRenderSettings.qualityScale()), 0.25F, 1.0F)
            * Mth.clamp(densityScale, 0.25F, 1.0F);
        int limit = Math.max(16, Math.min(maximum, Math.round(maximum * detailScale)));
        int count = Math.min(limit, nodes.size());
        Basis basis = Basis.from(cameraOrientation);
        for (int selected = 0; selected < count; selected++) {
            TerrainShockfrontNode node = nodes.get(
                (int) ((long) selected * nodes.size() / count));
            long seed = mix(node.surfaceBlock().asLong());
            long start = node.emittedGameTime() == Long.MIN_VALUE
                ? node.readyGameTime() : node.emittedGameTime();
            double age = Math.max(0.0, gameTime - start);
            boolean hotFleck = unit(seed, 11) < 0.30F;
            double lifetime = hotFleck
                ? 18.0 + ((seed >>> 9) & 17L)
                : 68.0 + ((seed >>> 8) & 51L);
            if (age > lifetime) continue;
            if (!CLAIMED_NODES.add(mix(node.surfaceBlock().asLong() ^ DUST_CHANNEL))) continue;
            double progress = age / lifetime;
            double dx = node.position().x - impactPosition.x;
            double dz = node.position().z - impactPosition.z;
            double length = Math.sqrt(dx * dx + dz * dz);
            if (length < 1.0E-4) continue;

            double impulse = (1 - Math.exp(-age / 4.5)) * (0.85 + unit(seed, 17) * 2.25);
            double outward = impulse + (0.24 + ((seed >>> 18) & 31L) / 36.0) * progress;
            double rise = (0.18 + ((seed >>> 27) & 31L) / 25.0)
                * Math.sin(progress * Math.PI * 0.88);
            Vec3 base = node.position().subtract(impactPosition)
                .add(dx / length * outward, 0.06 + rise, dz / length * outward);
            float fade = (float) Math.pow(Math.max(0.0, 1.0 - progress),
                hotFleck ? 0.58 : 0.82);
            float born = smoothstep((float)age / (hotFleck ? 2 : 5 + unit(seed, 10) * 5));
            float alpha = (hotFleck ? 0.90F : 0.54F + unit(seed, 8) * 0.20F) * fade * born;
            float outwardFraction = Mth.clamp((float) (node.directDistance() / 72.0),
                0.0F, 1.0F);
            int tint = node.tintColor();
            int red = hotFleck ? 255 : (tint >> 16) & 255;
            int green = hotFleck ? 205 + Math.floorMod((int) (seed >>> 21), 44)
                : (tint >> 8) & 255;
            int blue = hotFleck ? 128 + Math.floorMod((int) (seed >>> 34), 80)
                : tint & 255;
            float radius = (hotFleck ? 0.28F + unit(seed, 5) * 0.58F
                : 0.42F + unit(seed, 0) * 0.72F)
                * (0.31F + 0.65F * born + (float) progress * 0.38F)
                * (1.0F + outwardFraction * 0.22F);
            Vec3 center = base.add(signed(seed, 2) * radius * 0.65,
                unit(seed, 3) * radius * 0.42,
                signed(seed, 4) * radius * 0.65);
            addBillboard(pose, buffer, center, radius, unit(seed, 1) * Mth.TWO_PI,
                red, Math.min(255, green), Math.min(235, blue), alpha, basis);
        }
    }

    record Crest(Vec3 center, float radius, float spin, float opacity, int tone, boolean spray, float surfaceY) { }

    static boolean nearWake(double distance, double age, double scale) {
        return distance <= WarheadVisualMath.nuclearReturnWaveMaximumRadius(scale) + 176
            && age * WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK >= distance - 176
            && age < WarheadVisualMath.nuclearReturnWaveArrivalTicks(0, scale) + 76;
    }

    static List<Crest> cloud(ClientLevel level, Vec3 origin, Vec3 listener,
        long seed, float scale, double age, float radiusScale, BlastOverlap.Slice slice) {
        var result = new ArrayList<Crest>();
        double distance = origin.distanceTo(listener);
        if (nearWake(distance, age, radiusScale))
            wake(result, level, origin, listener, age, seed, radiusScale, slice);
        // Sample the actual excavated floor. Early terrain spokes describe the
        // pre-impact ground and otherwise leave a clear void below the rim.
        if (distance < 310 && age > 24 && age < 1980)
            bowl(result, level, origin, age, seed, scale, slice);
        return result;
    }

    static float drift(double elapsed, double returning, float eddy) {
        float out = smoothstep((float)(elapsed / 22));
        float in = smoothstep((float)((returning - 11 * eddy) / (26 + 18 * eddy)));
        return (4 + 6 * eddy) * out - (13 + 11 * eddy) * in;
    }

    // World-anchored puffs stay behind when the crest passes. The rarefaction
    // tugs the existing dust partway back. No reverse wall or second explosion.
    private static void wake(List<Crest> result, ClientLevel level, Vec3 origin, Vec3 eye,
        double age, long seed, float scale, BlastOverlap.Slice slice) {
        int cx = Math.floorDiv(Mth.floor(eye.x), 13), cz = Math.floorDiv(Mth.floor(eye.z), 13);
        double reach = WarheadVisualMath.nuclearReturnWaveMaximumRadius(scale);
        double front = age * WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
        var cursor = new BlockPos.MutableBlockPos();
        for (int i = cx - 11; i <= cx + 11; i++) {
            // Use absolute grid coordinates so walking never reshuffles the wake.
            int offset = Math.floorMod(slice.first() - i * 7 - (cz - 11), slice.stride());
            for (int j = cz - 11 + offset; j <= cz + 11; j += slice.stride()) {
                long hash = mix(seed ^ i * 0xA24BAED4963EE407L ^ j * 0x9FB21C651E98DF25L);
                double x = 13 * (i + unit(hash, 1)), z = 13 * (j + unit(hash, 2));
                double near = Math.hypot(x - eye.x, z - eye.z);
                if (near > 137) continue;
                double dx = x - origin.x, dz = z - origin.z;
                double r = Math.hypot(dx, dz);
                if (r < 18 || r > reach) continue;
                double elapsed = age - r / WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
                if (elapsed < 1) continue;
                double returning = age - WarheadVisualMath.nuclearReturnWaveArrivalTicks(r, scale);
                float eddy = unit(hash, 0);
                float fade = smoothstep((float)(elapsed / 12))
                    * (1 - smoothstep((float)((returning - 19) / (36 + 21 * eddy))))
                    * smoothstep((float)((137 - near) / 35));
                if (fade < 0.02F) continue;
                int bx = Mth.floor(x), bz = Mth.floor(z);
                var chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
                if (chunk == null) continue;
                int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
                if (top < level.getMinY()) continue;
                boolean wet = chunk.getFluidState(cursor.set(bx, top, bz)).is(FluidTags.WATER);
                double bottom = top + (wet ? 0.89 : 1) - origin.y;
                // Join the local haze to the trailing edge of the radial
                // sweep. The dust carries momentum into the observer's patch.
                double lag = Math.min(r * 0.26, 26 + 14 * eddy);
                double shift = drift(elapsed, returning, eddy)
                    - lag * (1 - smoothstep((float)((front - r) / (lag * 5))));
                double cross = 2.8 * Math.sin(age * 0.027 + eddy * 7);
                double px = x + (dx * shift - dz * cross) / r;
                double pz = z + (dz * shift + dx * cross) / r;
                float size = (6 + unit(hash, 3) * 7) * (wet ? 0.86F : 1)
                    * (0.38F + 0.62F * smoothstep((float)(elapsed / 14)));
                float close = smoothstep((float)(Math.hypot(px - eye.x, pz - eye.z) / size - 0.8));
                float alpha = (0.16F + 0.16F * unit(hash, 4)) * fade * close;
                if (wet) alpha *= 0.44F * (1 - smoothstep((float)(elapsed / 89)));
                if (alpha < 0.01F) continue;
                double y = bottom + size * (0.15 + 0.5 * unit(hash, 5)) * fade;
                result.add(new Crest(new Vec3(px - origin.x, y, pz - origin.z), size,
                    (float)(eddy * 6 + age * 0.008), alpha, 133 + (int)(eddy * 50), wet, (float)bottom));
            }
        }
    }

    private static void bowl(List<Crest> result, ClientLevel level, Vec3 origin, double age,
        long seed, float scale, BlastOverlap.Slice slice) {
        float fade = smoothstep((float)((age - 24) / 72)) * smoothstep((float)((1980 - age) / 650));
        var cursor = new BlockPos.MutableBlockPos();
        for (int i = slice.first(); i < 155; i += slice.stride()) {
            long hash = mix(seed + 0x632BE59BD9B4E019L * i);
            double r = (13 + scale * 13.2) * Math.sqrt(unit(hash, 1));
            double a = unit(hash, 2) * Mth.TWO_PI;
            double x = Math.cos(a) * r, z = Math.sin(a) * r;
            int bx = Mth.floor(origin.x + x), bz = Mth.floor(origin.z + z);
            var chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
            if (chunk == null) continue;
            int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
            if (top < level.getMinY() || !chunk.getFluidState(cursor.set(bx, top, bz)).isEmpty()) continue;
            double y = top + 1 - origin.y;
            if (y > -1) continue;
            double phase = age / (122 + 84 * unit(hash, 3)) + unit(hash, 4);
            double t = phase - Math.floor(phase);
            float size = (float)((3.5 + 5.5 * unit(hash, 5)) * (0.74 + t));
            float opacity = (float)(Math.sin(Math.PI * t) * 0.43 * fade);
            result.add(new Crest(new Vec3(x + 4 * t, y + 1.8 + t * (9 + scale * 3),
                z + 2.5 * Math.sin(phase * 6.28)), size, (float)phase,
                opacity, 76 + (int)(48 * unit(hash, 6)), false, (float)y));
        }
    }

    static void renderCrest(PoseStack.Pose pose, VertexConsumer buffer,
        List<Crest> cloud, Quaternionf camera) {
        Basis basis = Basis.from(camera);
        // A rotated sprite can extend many blocks into a lake. Its lower
        // half then depth-tests against kelp and lights up the lake bed.
        // Keep the spray vertical, cropping the UV at the fluid surface.
        Vector3f right = new Vector3f(basis.right.x, 0, basis.right.z);
        if (right.lengthSquared() < 1e-5F) right.set(1, 0, 0);
        else right.normalize();
        Basis upright = new Basis(right, new Vector3f(0, 1, 0), new Vector3f(-right.z, 0, right.x));
        for (Crest puff : cloud) {
            int tone = puff.tone();
            if (puff.spray()) {
                addSpray(pose, buffer, puff, upright);
            } else {
                addBillboard(pose, buffer, puff.center(), puff.radius(), puff.spin(),
                    tone, tone - 19, tone - 42, puff.opacity(), basis);
            }
        }
    }

    private static void addSpray(PoseStack.Pose pose, VertexConsumer buffer, Crest puff, Basis basis) {
        float radius = puff.radius();
        Vec3 center = puff.center();
        float bottom = Math.max(-radius, (float)(puff.surfaceY() - center.y));
        float v = 0.5F - 0.5F * bottom / radius;
        float lean = radius * 0.19F * Mth.sin(puff.spin());
        int r = puff.tone() + 24, g = puff.tone() + 39, b = puff.tone() + 48;
        int a = Mth.clamp((int)(puff.opacity() * 255), 0, 255);
        vertex(pose, buffer, center, -radius, bottom, 0, v, r, g, b, a, basis);
        vertex(pose, buffer, center,  radius, bottom, 1, v, r, g, b, a, basis);
        vertex(pose, buffer, center,  radius + lean, radius, 1, 0, r, g, b, a, basis);
        vertex(pose, buffer, center, -radius + lean, radius, 0, 0, r, g, b, a, basis);
    }

    private static void addBillboard(final PoseStack.Pose pose, final VertexConsumer buffer,
        final Vec3 center, final float radius, final float rotation, final int red, final int green,
        final int blue, final float alpha, final Basis basis) {
        float cosine = Mth.cos(rotation), sine = Mth.sin(rotation);
        float ux = cosine * radius, uy = sine * radius;
        float vx = -sine * radius, vy = cosine * radius;
        int a = Mth.clamp((int) (alpha * 255.0F), 0, 255);
        vertex(pose, buffer, center, -ux - vx, -uy - vy, 0.0F, 1.0F,
            red, green, blue, a, basis);
        vertex(pose, buffer, center, ux - vx, uy - vy, 1.0F, 1.0F,
            red, green, blue, a, basis);
        vertex(pose, buffer, center, ux + vx, uy + vy, 1.0F, 0.0F,
            red, green, blue, a, basis);
        vertex(pose, buffer, center, -ux + vx, -uy + vy, 0.0F, 0.0F,
            red, green, blue, a, basis);
    }

    private static void vertex(final PoseStack.Pose pose, final VertexConsumer buffer,
        final Vec3 center, final float x, final float y, final float u, final float v,
        final int red, final int green, final int blue, final int alpha, final Basis basis) {
        float ox = basis.right.x * x + basis.up.x * y;
        float oy = basis.right.y * x + basis.up.y * y;
        float oz = basis.right.z * x + basis.up.z * y;
        buffer.addVertex(pose, (float) center.x + ox, (float) center.y + oy,
                (float) center.z + oz)
            .setColor(red, green, blue, alpha).setUv(WarheadRenderPipelines.blastU(u, 3), v).setOverlay(0x000A0000)
            .setLight(0xB000B0)
            .setNormal(pose, basis.normal.x, basis.normal.y, basis.normal.z);
    }

    private record Basis(Vector3f right, Vector3f up, Vector3f normal) {
        private static Basis from(final Quaternionf camera) {
            return new Basis(new Vector3f(1.0F, 0.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 1.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 0.0F, 1.0F).rotate(camera));
        }
    }

    static float smoothstep(final float value) {
        float t = Mth.clamp(value, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    static long mix(long value) {
        value ^= value >>> 30;
        value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27;
        value *= 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }

    static float unit(final long value, final int lane) {
        long mixed = mix(value + lane * 0x9E3779B97F4A7C15L);
        return (float) ((mixed >>> 40) * 0x1.0p-24);
    }

    private static float signed(final long value, final int lane) {
        return unit(value, lane) * 2.0F - 1.0F;
    }
}
