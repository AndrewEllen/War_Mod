package com.andye.warmod.warhead.client.render;

import com.andye.warmod.warhead.client.TerrainShockfrontNode;
import com.andye.warmod.warhead.client.TerrainShockfrontSpoke;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Ground smoke anchored to sampled terrain rather than an impact-height disc. */
public final class TerrainSettledSmokeRenderer {
    private TerrainSettledSmokeRenderer() { }

    public static void render(final PoseStack.Pose pose, final VertexConsumer buffer,
        final List<TerrainShockfrontSpoke> spokes, final Vec3 impactPosition,
        final double age, final float visualScale, final long visualSeed,
        final WarheadMesh.Lod lod, final boolean nuclear,
        final Quaternionf cameraOrientation, BlastOverlap.Slice slice, BlastView view) {
        if (age < 1.0) return;
        Basis basis = Basis.from(cameraOrientation, slice, view);
        if (nuclear && age >= 12.0) renderImmediateGroundShroud(pose, buffer, spokes, impactPosition,
            age, visualScale, visualSeed, lod, basis);
        if (spokes == null || spokes.isEmpty() || (nuclear && age < 12.0)) return;
        /* Conventional settled smoke is a late, sparse aftermath layer. The
           airborne shroud owns the first several seconds around the hot body. */
        if (!nuclear && age < 160.0) return;
        double lifetime = nuclear ? 3_400.0 : 900.0 + visualScale * 80.0;
        if (age >= lifetime) return;

        float budgetScale = Mth.clamp(
            (float) Math.sqrt(WarheadRenderSettings.qualityScale()), 0.50F, 2.0F);
        if (nuclear) budgetScale = Math.max(1.0F, budgetScale);
        int spokeStride = lod == WarheadMesh.Lod.NEAR ? 1
            : lod == WarheadMesh.Lod.MEDIUM ? 2 : 4;
        double craterRadius = nuclear
            ? 13.0 + visualScale * 13.2
            : 2.5 + visualScale * 13.5;
        double innerRadius = nuclear ? craterRadius * 0.30 : craterRadius * 0.12;
        double outerRadius = nuclear
            ? craterRadius * 1.22 + Math.min(34.0, age * 0.038)
            : craterRadius + 11.0;
        float settleProgress = smoothstep(Mth.clamp((float) ((age
            - (nuclear ? 0.0 : 120.0)) / (nuclear ? 155.0 : 180.0)), 0.0F, 1.0F));
        renderSettledBase(pose, buffer, spokes, impactPosition,
            age, lifetime, visualScale, visualSeed, lod, nuclear, budgetScale,
            spokeStride, innerRadius, outerRadius, settleProgress, basis);
    }

    /** Dense, short-lived ground bank that survives independently of the moving front. */
    private static void renderImmediateGroundShroud(final PoseStack.Pose pose,
        final VertexConsumer buffer, final List<TerrainShockfrontSpoke> spokes,
        final Vec3 impactPosition, final double age, final float visualScale,
        final long visualSeed, final WarheadMesh.Lod lod, final Basis basis) {
        final double lifetime = 420.0;
        if (age >= lifetime) return;
        float appear = smoothstep(Mth.clamp((float) (age - 12.0) / 30.0F, 0.0F, 1.0F));
        float fade = age < 180.0 ? 1.0F : smoothstep(Mth.clamp(
            (float) ((lifetime - age) / (lifetime - 180.0)), 0.0F, 1.0F));
        float alphaScale = appear * fade;
        double craterRadius = 13.0 + visualScale * 13.2;
        double outerRadius = craterRadius * (1.08 + Math.min(0.52, age / lifetime * 0.52));
        int limit = lod == WarheadMesh.Lod.NEAR ? 3_600
            : lod == WarheadMesh.Lod.MEDIUM ? 2_400 : 1_200;
        int rendered = 0;

        if (spokes != null && !spokes.isEmpty()) {
            int stride = lod == WarheadMesh.Lod.FAR ? 2 : 1;
            int selectedSpokes = Math.max(1,
                (spokes.size() + stride - 1) / stride);
            int perSpoke = Math.max(1,
                (limit + selectedSpokes - 1) / selectedSpokes);
            int start = Math.floorMod((int) mix(visualSeed ^ 0x5348524F55445354L),
                spokes.size());
            boolean[] covered = new boolean[spokes.size()];
            for (int ordinal = basis.slice.first(); ordinal < selectedSpokes && rendered < limit;
                ordinal += basis.slice.stride()) {
                int spokeIndex = (start
                    + (int) ((long) ordinal * spokes.size() / selectedSpokes))
                    % spokes.size();
                List<TerrainShockfrontNode> nodes = spokes.get(spokeIndex).snapshotNodes();
                int spokeRendered = 0;
                int nodeStart = nodes.isEmpty() ? 0 : Math.floorMod(
                    (int) mix(visualSeed ^ spokeIndex * 0x9E3779B97F4A7C15L),
                    nodes.size());
                for (int nodeOrdinal = 0; nodeOrdinal < nodes.size()
                    && rendered < limit && spokeRendered < perSpoke; nodeOrdinal++) {
                    TerrainShockfrontNode node = nodes.get((nodeStart + nodeOrdinal)
                        % nodes.size());
                    if (!node.valid() || !node.visibleFromImpact()
                        || node.directDistance() > outerRadius) continue;
                    covered[spokeIndex] = true;
                    long seed = mix(visualSeed ^ node.surfaceBlock().asLong()
                        ^ 0x47524F554E445348L);
                    Vec3 base = node.position().subtract(impactPosition);
                    int layers = 2 + Math.floorMod((int) seed, 4);
                    for (int layer = 0; layer < layers && rendered < limit
                        && spokeRendered < perSpoke; layer++) {
                        long particleSeed = mix(seed + layer * 0x9E3779B97F4A7C15L);
                        float radius = (1.15F + unit(particleSeed, 0) * 2.75F)
                            * (0.88F + visualScale * 0.075F);
                        float px = (float) base.x + signed(particleSeed, 1) * 1.8F;
                        float py = (float) base.y + 0.12F + layer * 0.34F
                            + unit(particleSeed, 2) * 1.15F;
                        float pz = (float) base.z + signed(particleSeed, 3) * 1.8F;
                        int tone = 36 + Math.floorMod((int) (particleSeed >>> 20), 66);
                        float alpha = alphaScale * (0.66F + unit(particleSeed, 4) * 0.28F);
                        billboard(pose, buffer, px, py, pz, radius,
                            unit(particleSeed, 5) * Mth.TWO_PI,
                            tone, tone + 2, tone + 5, alpha, 0x900090, basis);
                        rendered++;
                        spokeRendered++;
                    }
                }
            }
            /* Fill only angular sectors whose terrain nodes are not ready yet.
               This bridges incremental field construction without drawing the
               old clockwise wedge or replacing ready terrain with a flat disc. */
            for (int spokeIndex = basis.slice.first(); spokeIndex < covered.length && rendered < limit;
                spokeIndex += basis.slice.stride()) {
                if (covered[spokeIndex]) continue;
                int fallbackCount = Math.max(1, perSpoke / 2);
                for (int layer = 0; layer < fallbackCount && rendered < limit; layer++) {
                    long seed = mix(visualSeed ^ spokeIndex * 0xD1B54A32D192ED03L
                        ^ layer * 0x9E3779B97F4A7C15L);
                    double sector = (spokeIndex + unit(seed, 0)) / covered.length;
                    double angle = sector * Mth.TWO_PI;
                    double radiusFromCenter = Math.sqrt(unit(seed, 1)) * outerRadius;
                    float radius = (1.25F + unit(seed, 2) * 2.65F)
                        * (0.88F + visualScale * 0.075F);
                    int tone = 38 + Math.floorMod((int) (seed >>> 18), 62);
                    billboard(pose, buffer,
                        (float) (Math.cos(angle) * radiusFromCenter),
                        0.15F + unit(seed, 3) * 1.45F,
                        (float) (Math.sin(angle) * radiusFromCenter), radius,
                        unit(seed, 4) * Mth.TWO_PI, tone, tone + 2, tone + 5,
                        alphaScale * (0.62F + unit(seed, 5) * 0.30F),
                        0x900090, basis);
                    rendered++;
                }
            }
            return;
        }

        /* No prepared field yet: retain a complete deterministic ground blanket. */
        int fallback = lod == WarheadMesh.Lod.NEAR ? 720
            : lod == WarheadMesh.Lod.MEDIUM ? 480 : 260;
        for (int index = basis.slice.first(); index < fallback; index += basis.slice.stride()) {
            long seed = mix(visualSeed ^ index * 0xD1B54A32D192ED03L);
            double radiusFromCenter = Math.sqrt(unit(seed, 0)) * outerRadius;
            double angle = unit(seed, 1) * Mth.TWO_PI;
            float radius = (1.25F + unit(seed, 2) * 2.65F)
                * (0.88F + visualScale * 0.075F);
            int tone = 38 + Math.floorMod((int) (seed >>> 18), 62);
            billboard(pose, buffer,
                (float) (Math.cos(angle) * radiusFromCenter),
                0.15F + unit(seed, 3) * 1.45F,
                (float) (Math.sin(angle) * radiusFromCenter), radius,
                unit(seed, 4) * Mth.TWO_PI, tone, tone + 2, tone + 5,
                alphaScale * (0.62F + unit(seed, 5) * 0.30F),
                0x900090, basis);
        }
    }

    private static int renderSettledBase(final PoseStack.Pose pose,
        final VertexConsumer buffer, final List<TerrainShockfrontSpoke> spokes,
        final Vec3 impactPosition, final double age, final double lifetime,
        final float visualScale, final long visualSeed, final WarheadMesh.Lod lod,
        final boolean nuclear, final float budgetScale, final int spokeStride,
        final double innerRadius, final double outerRadius,
        final float settleProgress, final Basis basis) {
        int rendered = 0;
        int limit = nuclear
            ? Math.max(96, Math.round((lod == WarheadMesh.Lod.NEAR ? 2_400
                : lod == WarheadMesh.Lod.MEDIUM ? 1_100 : 400) * budgetScale))
            : Math.round((lod == WarheadMesh.Lod.NEAR ? 192
                : lod == WarheadMesh.Lod.MEDIUM ? 96 : 48)
                * Math.min(1.0F, budgetScale));

        int selectedSpokes = Math.max(1,
            (spokes.size() + spokeStride - 1) / spokeStride);
        int perSpoke = Math.max(1,
            (limit + selectedSpokes - 1) / selectedSpokes);
        int start = Math.floorMod((int) mix(visualSeed
            ^ (nuclear ? 0x4E554B4553504B53L : 0x434F4E5653504B53L)),
            spokes.size());
        for (int ordinal = basis.slice.first(); ordinal < selectedSpokes && rendered < limit;
            ordinal += basis.slice.stride()) {
            int spokeIndex = (start
                + (int) ((long) ordinal * spokes.size() / selectedSpokes))
                % spokes.size();
            List<TerrainShockfrontNode> nodes = spokes.get(spokeIndex).snapshotNodes();
            int spokeRendered = 0;
            int nodeStart = nodes.isEmpty() ? 0 : Math.floorMod(
                (int) mix(visualSeed ^ spokeIndex * 0xD1B54A32D192ED03L),
                nodes.size());
            for (int nodeOrdinal = 0; nodeOrdinal < nodes.size()
                && rendered < limit && spokeRendered < perSpoke; nodeOrdinal++) {
                TerrainShockfrontNode node = nodes.get((nodeStart + nodeOrdinal)
                    % nodes.size());
                if (!node.valid() || !node.visibleFromImpact()) continue;
                double radius = node.directDistance();
                if (radius < innerRadius || radius > outerRadius) continue;
                if (!nuclear && !GroundDustFrontRenderer.claimSettledSmokeNode(
                    node.surfaceBlock().asLong())) continue;
                long seed = mix(visualSeed ^ node.surfaceBlock().asLong()
                    ^ (nuclear ? 0x4E554B455F424153L : 0x434F4E565F424153L));
                int stacks = nuclear ? 3 + Math.floorMod((int) seed, 6) : 1;
                stacks = Math.max(1,
                    Math.round(stacks * Math.min(2.8F, budgetScale)));
                Vec3 base = node.position().subtract(impactPosition);
                for (int stack = 0; stack < stacks && rendered < limit
                    && spokeRendered < perSpoke; stack++) {
                    long particleSeed = mix(seed + stack * 0x9E3779B97F4A7C15L);
                    double particleLife = lifetime * (nuclear
                        ? 0.88 + unit(particleSeed, 8) * 0.12
                        : 0.70 + unit(particleSeed, 8) * 0.30);
                    if (age >= particleLife) continue;
                    float lifeProgress = Mth.clamp((float) (age / particleLife),
                        0.0F, 1.0F);
                    float initialHeight = nuclear
                        ? 3.0F + unit(particleSeed, 0) * 9.0F
                        : 1.7F + unit(particleSeed, 0) * 5.2F;
                    float groundedHeight = 0.10F
                        + stack * (nuclear ? 0.50F : 0.30F);
                    float localSettle = smoothstep(Mth.clamp(
                        settleProgress + signed(particleSeed, 9) * 0.12F,
                        0.0F, 1.0F));
                    float vertical = Mth.lerp(localSettle,
                        initialHeight, groundedHeight);
                    float swirl = (1.0F - localSettle)
                        * (nuclear ? 1.6F : 0.78F);
                    double phase = age * (nuclear ? 0.006 : 0.011)
                        + unit(particleSeed, 1) * Mth.TWO_PI;
                    float px = (float) base.x + Mth.cos((float) phase) * swirl
                        + signed(particleSeed, 2) * 0.58F;
                    float py = (float) base.y + vertical;
                    float pz = (float) base.z + Mth.sin((float) phase) * swirl
                        + signed(particleSeed, 3) * 0.58F;
                    float particleRadius = (nuclear
                        ? 1.30F + unit(particleSeed, 4) * 3.15F
                        : 0.95F + unit(particleSeed, 4) * 2.05F)
                        * (0.88F + visualScale * (nuclear ? 0.08F : 0.15F));
                    int toneBase = nuclear ? 38 : 70;
                    int tone = Mth.clamp(toneBase
                        + Math.floorMod((int) (particleSeed >>> 18),
                            nuclear ? 66 : 92),
                        nuclear ? 27 : 54, nuclear ? 120 : 172);
                    float fadeStart = nuclear ? 0.64F + unit(particleSeed, 10) * 0.14F
                        : 0.50F + unit(particleSeed, 10) * 0.18F;
                    float individualFade = lifeProgress < fadeStart ? 1.0F
                        : smoothstep(Mth.clamp((1.0F - lifeProgress)
                            / Math.max(0.025F, 1.0F - fadeStart), 0.0F, 1.0F));
                    float systemFade = !nuclear || age < 2_300.0 ? 1.0F
                        : smoothstep(Mth.clamp((float) ((3_400.0 - age) / 1_100.0),
                            0.0F, 1.0F));
                    float pickup = smoothstep((float)(age - (nuclear ? 12 : 160))
                        / (25 + unit(particleSeed, 11) * 26));
                    float alpha = (nuclear ? 0.90F : 0.42F)
                        * pickup * individualFade
                        * systemFade
                        * (0.78F + unit(particleSeed, 5) * 0.20F);
                    billboard(pose, buffer, px, py, pz, particleRadius,
                        unit(particleSeed, 6) * Mth.TWO_PI
                            + (float) age * signed(particleSeed, 7) * 0.0028F,
                        tone, tone, tone, alpha,
                        nuclear ? 0x880088 : 0xA000A0, basis);
                    rendered++;
                    spokeRendered++;
                }
            }
        }
        return rendered;
    }

    private record Basis(Vector3f right, Vector3f up, Vector3f normal, BlastOverlap.Slice slice, BlastView view) {
        private static Basis from(final Quaternionf camera, BlastOverlap.Slice slice, BlastView view) {
            return new Basis(new Vector3f(1.0F, 0.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 1.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 0.0F, 1.0F).rotate(camera), slice, view);
        }
    }

    private static void billboard(final PoseStack.Pose pose,
        final VertexConsumer buffer, final float centerX, final float centerY,
        final float centerZ, final float radius, final float rotation,
        final int red, final int green, final int blue, final float alpha,
        final int light, final Basis basis) {
        if (alpha < 1 / 255F || !basis.view.visible(centerX, centerY, centerZ, 1.42F * radius)) return;
        float cosine = Mth.cos(rotation);
        float sine = Mth.sin(rotation);
        vertex(pose, buffer, centerX, centerY, centerZ, -radius, -radius,
            cosine, sine, 0.0F, 1.0F, red, green, blue, alpha, light, basis);
        vertex(pose, buffer, centerX, centerY, centerZ, radius, -radius,
            cosine, sine, 1.0F, 1.0F, red, green, blue, alpha, light, basis);
        vertex(pose, buffer, centerX, centerY, centerZ, radius, radius,
            cosine, sine, 1.0F, 0.0F, red, green, blue, alpha, light, basis);
        vertex(pose, buffer, centerX, centerY, centerZ, -radius, radius,
            cosine, sine, 0.0F, 0.0F, red, green, blue, alpha, light, basis);
    }

    private static void vertex(final PoseStack.Pose pose,
        final VertexConsumer buffer, final float centerX, final float centerY,
        final float centerZ, final float localX, final float localY,
        final float cosine, final float sine, final float u, final float v,
        final int red, final int green, final int blue, final float alpha,
        final int light, final Basis basis) {
        float rotatedX = localX * cosine - localY * sine;
        float rotatedY = localX * sine + localY * cosine;
        float offsetX = basis.right.x * rotatedX + basis.up.x * rotatedY;
        float offsetY = basis.right.y * rotatedX + basis.up.y * rotatedY;
        float offsetZ = basis.right.z * rotatedX + basis.up.z * rotatedY;
        buffer.addVertex(pose, centerX + offsetX, centerY + offsetY,
                centerZ + offsetZ)
            .setColor(red, green, blue,
                Mth.clamp((int) (alpha * 255.0F), 0, 255))
            .setUv(WarheadRenderPipelines.blastU(u, 3), v).setOverlay(0x000A0000).setLight(light)
            .setNormal(pose, basis.normal.x, basis.normal.y, basis.normal.z);
    }

    private static float smoothstep(final float value) {
        float t = Mth.clamp(value, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    private static long mix(long value) {
        value ^= value >>> 30;
        value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27;
        value *= 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }

    private static float unit(final long value, final int lane) {
        long mixed = mix(value + lane * 0x9E3779B97F4A7C15L);
        return (float) ((mixed >>> 40) * 0x1.0p-24);
    }

    private static float signed(final long value, final int lane) {
        return unit(value, lane) * 2.0F - 1.0F;
    }
}
