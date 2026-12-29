package com.andye.warmod.warhead.client.render;

import com.andye.warmod.warhead.NuclearCloudDynamics;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Stable analytical crater fire, ground skirt and full-height nuclear feed column. */
public final class NuclearCentralColumnRenderer {
    private static final ColumnFlow COLUMN_FLOW = new ColumnFlow();
    private NuclearCentralColumnRenderer() { }

    public static void renderFire(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float visualScale,
        final long seed, final WarheadMesh.Lod lod, final boolean hotPass,
        final Quaternionf camera, BlastView view) {
        if (age < 0.0 || age >= 430) return;
        float scale = Mth.clamp(visualScale, 1.4F, 4.2F);
        float budget = densityMultiplier() * (WarheadRenderPipelines.compatibilityRendererActive() ? 0.73F : 1);
        int baseCount = switch (lod) {
            case NEAR -> 1_550;
            case MEDIUM -> 760;
            case FAR -> 300;
        };
        int count = Math.max(256, Math.round(baseCount * budget));
        float craterRadius = 12.0F + 13.0F * scale;
        float craterFloor = -Math.max(7.0F, craterRadius * 0.30F);
        float columnHeight = columnHeight(age, scale);
        float capUnderside = packedCapCenterY(age, scale) - packedCapDepth(age, scale) * 0.42F;
        float coverageScale = columnCoverage(1_550.0F * budget, count, columnHeight);
        float columnRadius = (4.0F + 2.25F * scale) * 2.62F;
        COLUMN_FLOW.update(age, scale, seed);
        Basis basis = Basis.from(camera, view);

        for (int index = 0; index < count; index++) {
            long random = mix(seed ^ 0x4E55434C45415246L
                ^ index * 0x9E3779B97F4A7C15L);
            boolean craterBase = unit(random, 0) < 0.38F;
            /* This is a supplemental analytic layer. Keep its burst near the real
               detonation rather than continuously seeding late, detached mini-domes;
               the packed field owns the persistent cloud afterwards. */
            float spawn = unit(random, 1) * (craterBase ? 70.0F : 105.0F);
            float localAge = (float) age - spawn;
            if (localAge < 0.0F) continue;
            float life = craterBase
                ? 3_600.0F + unit(random, 2) * 1_550.0F
                : 5_150.0F + unit(random, 2) * 700.0F;
            if (localAge >= life) continue;
            float progress = localAge / life;
            /* This analytical helper is only the continuous feed. Letting every
               helper particle flare at the end of its independent lifetime made a
               second, late little dome above the packed mushroom. */
            float coolingStart = craterBase ? 95.0F : 54.0F;
            float coolingSpan = craterBase ? 350.0F : 215.0F;
            float lateCooling = Mth.clamp(((float) age - coolingStart) / coolingSpan,
                0.0F, craterBase ? 1.05F : 1.25F);
            float heat = Mth.clamp(1.02F - progress * 0.30F - lateCooling * 0.78F
                + signed(random, 3) * 0.10F, 0.0F, 1.0F);
            float thermalWeight = hotPass ? NuclearCloudDynamics.hotWeight(heat)
                : NuclearCloudDynamics.coolingWeight(heat);
            if (thermalWeight <= 0.001F) continue;

            float px;
            float py;
            float pz;
            float particleRadius;
            if (craterBase) {
                float angle = unit(random, 4) * Mth.TWO_PI
                    + localAge * signed(random, 5) * 0.0028F;
                float radialFraction = Mth.sqrt(unit(random, 6));
                float radial = radialFraction * craterRadius * 0.96F;
                px = Mth.cos(angle) * radial;
                pz = Mth.sin(angle) * radial;
                py = Mth.lerp(unit(random, 7), craterFloor + 0.18F, 3.4F)
                    + Mth.sin(localAge * 0.041F
                        + unit(random, 8) * Mth.TWO_PI) * 0.70F;
                particleRadius = Mth.lerp(radialFraction,
                    3.8F + 0.50F * scale, 1.35F + 0.24F * scale)
                    * (0.94F + unit(random, 9) * 0.42F);
            } else {
                float angle = unit(random, 4) * Mth.TWO_PI
                    + localAge * signed(random, 5) * 0.0072F;
                float radialFraction = Mth.sqrt(unit(random, 6));
                float flow = unit(random, 13) + localAge
                    * (0.00026F + unit(random, 14) * 0.00013F);
                flow -= Mth.floor(flow);
                float riseProgress = smoothstep(flow);
                float radial = radialFraction * columnRadius * Mth.lerp(riseProgress, 0.72F, 0.47F);
                radial *= COLUMN_FLOW.sample(COLUMN_FLOW.billow, riseProgress);
                float rise = Math.min(riseProgress * columnHeight,
                    Math.max(0.0F, capUnderside - craterFloor));
                float wobble = Mth.sin(localAge * 0.049F
                    + unit(random, 8) * Mth.TWO_PI) * columnRadius * 0.16F;
                px = Mth.cos(angle) * radial
                    + Mth.cos(angle + Mth.HALF_PI) * wobble
                    + COLUMN_FLOW.sample(COLUMN_FLOW.x, riseProgress);
                pz = Mth.sin(angle) * radial
                    + Mth.sin(angle + Mth.HALF_PI) * wobble
                    + COLUMN_FLOW.sample(COLUMN_FLOW.z, riseProgress);
                py = craterFloor + 0.18F + rise;
                particleRadius = Mth.lerp(radialFraction,
                    4.8F + 0.62F * scale, 1.85F + 0.30F * scale)
                    * (1.16F + unit(random, 10) * 0.54F);
            }
            float globalFade = 1 - smoothstep(((float)age - 210) / 220);
            float alpha = (hotPass ? 0.99F : 0.90F) * thermalWeight
                * smoothstep(Mth.clamp(localAge / 6.0F, 0.0F, 1.0F))
                * globalFade * smoothstep(heat / 0.45F);
            Colour colour = fireColour(heat, random);
            billboard(pose, buffer, px, py, pz, particleRadius * (craterBase ? 1.0F : coverageScale),
                unit(random, 11) * Mth.TWO_PI
                    + localAge * signed(random, 12) * 0.006F,
                colour.red, colour.green, colour.blue, alpha, heatLight(heat), basis);
        }

    }

    // A single population rolls from the fireball into the underside and
    // crown. Position, coverage and optical density are independent of heat.
    // The packed simulation supplies the smaller eddies around this volume.
    private static void renderBody(PoseStack.Pose pose, VertexConsumer buffer, double age,
        float scale, long seed, Basis basis, float fade) {
        if (age <= 0 || fade <= 0) return;
        float radius = NuclearCloudDynamics.bodyRadius(age, scale);
        float rise = smoothstep(((float)age - 80) / 290);
        float centre = Mth.lerp(rise, radius * 0.39F, packedCapCenterY(age, scale));
        float depth = radius * (0.68F - 0.08F * rise);
        float energy = BlastRadiance.intensity(age, true);
        float opacity = smoothstep((float)age / 15) * fade;
        float turnover = smoothstep(((float)age - 58) / 76);
        float phase = (seed & 255) * 0.02454F + (float)age * 0.010F;
        float time = (float)age;
        float mature = crownWeight(age, scale);
        // Persistent lobes, not a succession of short-lived spherical shells.
        for (int lobe = 0; lobe < 30; lobe++) {
            long flow = mix(seed ^ 0x4341505F52454854L ^ lobe * 5713L);
            float azimuth = lobe * 2.3999632F + time * 0.00092F;
            float bias = NuclearCloudDynamics.billow(azimuth, age, seed);
            float radial = (0.23F + unit(flow, 3) * 0.52F) * (1 + bias * 0.23F);
            float roll = time * (0.005F + 0.004F * unit(flow, 2)) + 6.28F * unit(flow, 1);
            float arc = Mth.sin(roll);
            float level = bias * 0.33F + (0.18F + 0.14F * rise) * Mth.cos(roll);
            for (int j = 0; j < 14; j++) {
                long puff = mix(flow + j * 2413L);
                float a = azimuth + signed(puff, 3) * 0.49F;
                float r = radial + 0.087F * arc + signed(puff, 2) * 0.19F;
                float x = r * Mth.cos(a), z = r * Mth.sin(a);
                float y = level + signed(puff, 1) * 0.43F;
                float shade = 0.5F + 0.28F * bias + 0.20F * signed(puff, 8);
                float heat = energy * (1.16F - 0.26F * r + 0.18F * shade - 0.19F * Math.abs(y)
                    + 0.11F * signed(puff, 7));
                float soot = turnover * BlastRadiance.soot(x, y * depth / radius, z, phase);
                heat *= 1.0F - 0.86F * soot;
                int tone = Mth.clamp((int)(79 + 41 * shade + 29 * y - 23 * x - 63 * soot), 19, 180);
                int hot = BlastRadiance.fire(heat);
                float fire = smoothstep((heat - 0.12F) / 0.43F);
                tone = Mth.lerpInt(mature, tone, 38 + (int)(0.44F * tone - 19 * soot));
                float size = radius * (0.156F + 0.12F * unit(puff, 5) + 0.024F * arc)
                    * (1 + 0.17F * mature);
                billboard(pose, buffer, x * radius, centre + y * depth, z * radius, size,
                    6.28F * unit(puff, 10) + time * 0.002F * signed(puff, 9),
                    Mth.lerpInt(fire, tone, hot >> 16), Mth.lerpInt(fire, tone, hot >> 8 & 255),
                    Mth.lerpInt(fire, tone, hot & 255), opacity * (0.64F + 0.18F * shade),
                    BlastRadiance.light(0xB00090, heat), basis);
            }
        }
        if (mature > 0) renderCrown(pose, buffer, age, seed, basis, radius, centre,
            depth, mature, opacity * mature);
    }

    static float crownWeight(double age, float scale) {
        return NuclearCloudDynamics.canopyRelease(age, scale)
            * smoothstep(((float)age - 166) / 196);
    }

    // A cell of rising soot rolls outward over the rim and folds down.
    // Large eddies tilt neighbouring cells together. Local phase and speed
    // keep them from cresting together or tracing a regular torus.
    static final int CROWN_CELLS = 29;
    record Billow(float azimuth, float distance, float height, float radius, float roll) { }

    static Billow billow(long seed, int i, double age) {
        long flow = mix(seed ^ 0x4341504255525354L ^ i * 5713L);
        float t = (float)age;
        boolean inner = i < 9;
        float a = i * 2.3999632F + unit(flow, 0) * 0.43F + t * 0.00036F;
        float roll = t * (0.0036F + 0.0056F * unit(flow, 2)) + Mth.TWO_PI * unit(flow, 1);
        float swell = NuclearCloudDynamics.billow(a, age, seed);
        float radial = (inner ? 0.24F : 0.78F) + 0.12F * signed(flow, 4)
            + 0.14F * Mth.sin(roll) + 0.10F * swell;
        float size = 0.224F + 0.163F * unit(flow, 3) + 0.044F * Mth.cos(roll - 0.8F);
        float y = (inner ? 0.65F : 0.26F) + 0.54F * swell
            + (inner ? 0.24F : 0.46F) * Mth.cos(roll) + 0.19F * signed(flow, 5);
        return new Billow(a, radial, y, size, roll);
    }

    private static void renderCrown(PoseStack.Pose pose, VertexConsumer buffer, double age,
        long seed, Basis basis, float radius, float centre, float depth, float mature, float opacity) {
        // A dense heart connects each rolling head to the body. Smaller
        // curls share its motion and peel over it, darkening in its lee.
        for (int i = 0; i < CROWN_CELLS; i++) {
            Billow cell = billow(seed, i, age);
            float dx = Mth.cos(cell.azimuth), dz = Mth.sin(cell.azimuth);
            float size = radius * cell.radius * (0.65F + mature * 0.35F);
            float reach = radius * cell.distance * (0.78F + mature * 0.22F);
            float top = centre + depth * cell.height * mature;
            long flow = mix(seed ^ 0x4153485F54555242L ^ i * 3359L);
            float key = (dz - dx) * 0.28F + cell.height * 0.20F;
            float phase = (seed & 255) * 0.02454F + (float)age * 0.010F;
            for (int j = 0; j < 27; j++) {
                long h = mix(flow + 7351L * j);
                boolean heart = j < 4;
                float angle = unit(h, 1) * Mth.TWO_PI + cell.roll * (0.57F + unit(h, 2) * 0.53F);
                float cross = signed(h, 3);
                float orbit = Mth.sqrt(1 - cross * cross) * (0.60F + unit(h, 4) * 0.37F);
                float outward = Mth.sin(angle) * orbit, lift = Mth.cos(angle) * orbit;
                float length = size * (heart ? 0.39F : 0.93F);
                float r = reach + outward * length;
                float x = dx * r - dz * cross * length;
                float z = dz * r + dx * cross * length;
                float y = top + lift * length - (heart ? size * 0.28F : 0);
                float sun = smoothstep(0.32F + key + 0.52F * lift + 0.14F * cross - 0.13F * outward);
                float crease = BlastRadiance.soot(x / radius, (y - centre) / radius, z / radius, phase);
                int tone = heart ? 43 : (int)(44 + sun * 91 - 24 * crease + 9 * signed(h, 7));
                float width = size * (heart ? 1.07F : 0.28F + 0.36F * unit(h, 6));
                billboard(pose, buffer, x, y, z, width, angle + cross * 3,
                    tone, tone, tone + 4, opacity * (heart ? 0.94F : 0.74F + 0.16F * sun),
                    0xB00040, basis);
                // Fine folds ride the surface of the lit curl. Offset them
                // along its own normal so they cannot detach into a halo.
                if (!heart && (j & 1) == 0) {
                    float ripple = Mth.sin(angle * 2.3F + phase + 5 * cross);
                    float lip = width * (0.57F + 0.15F * ripple);
                    int edge = Mth.clamp(tone + (int)(24 * sun - 6 + 14 * ripple), 22, 165);
                    billboard(pose, buffer, x + lip * (dx * outward - dz * cross),
                        y + lip * lift, z + lip * (dz * outward + dx * cross),
                        width * (0.31F + 0.19F * unit(h, 9)), angle - cross,
                        edge, edge, edge + 4, opacity * (0.42F + 0.32F * sun), 0xB00040, basis);
                }
            }
        }
    }

    public static void renderSmoke(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float visualScale,
        final long seed, final WarheadMesh.Lod lod,
        final Quaternionf camera, BlastView view) {
        if (age < 0.0 || age >= 5_200.0) return;
        float scale = Mth.clamp(visualScale, 1.4F, 4.2F);
        float budget = densityMultiplier() * (WarheadRenderPipelines.compatibilityRendererActive() ? 0.73F : 1);
        int baseCount = switch (lod) {
            case NEAR -> 2_050;
            case MEDIUM -> 1_380;
            case FAR -> 1_020;
        };
        int count = Math.max(320, Math.round(baseCount * budget));
        float craterRadius = 12.0F + 13.0F * scale;
        float craterFloor = -Math.max(7.0F, craterRadius * 0.30F);
        float columnHeight = columnHeight(age, scale);
        float capUnderside = packedCapCenterY(age, scale) - packedCapDepth(age, scale) * 0.42F;
        float columnRadius = NuclearCloudDynamics.columnRadius(age, scale);
        float coverageScale = columnCoverage(2_050.0F * budget, count, columnHeight)
            * Mth.sqrt(columnRadius / (craterRadius * 0.87F));
        COLUMN_FLOW.update(age, scale, seed);
        float energy = BlastRadiance.intensity(age, true);
        float systemFade = age < 2_600.0 ? 1.0F
            : smoothstep(Mth.clamp((float) ((5_200.0 - age) / 2_600.0),
                0.0F, 1.0F));
        Basis basis = Basis.from(camera, view);

        for (int index = 0; index < count; index++) {
            long random = mix(seed ^ 0x4E55434C534D4B36L
                ^ index * 0xD1B54A32D192ED03L);
            boolean baseCloud = unit(random, 0) < 0.42F;
            // Packed and analytical ground skirts used to overlap into an opaque
            // disk. This is its sole owner; keep a sparse, dissipating collection
            // of uneven billows without inflating their radii to fill every gap.
            if (baseCloud && unit(random, 21) > 0.22F) continue;
            float spawn = unit(random, 1) * (baseCloud ? 100.0F : 145.0F);
            float localAge = (float) age - spawn;
            if (localAge < 0.0F) continue;
            float life = baseCloud
                ? 1_080.0F + unit(random, 2) * 1_160.0F
                : 5_300.0F + unit(random, 2) * 650.0F;
            if (localAge >= life) continue;
            float progress = localAge / life;
            /* This renderer is the sole stalk owner in both backends. Recycle its
               smoke through one continuous flow and fade the whole column as a
               unit; independently expiring particles caused the late skinny stalk. */
            float angle = unit(random, 3) * Mth.TWO_PI
                + localAge * signed(random, 4)
                    * (baseCloud ? 0.0030F : 0.0060F);
            float radialFraction = Mth.sqrt(unit(random, 5));
            float px;
            float py;
            float pz;
            float particleRadius;
            if (baseCloud) {
                float targetRadius = craterRadius * (0.24F + unit(random, 6) * 0.96F);
                float radial = targetRadius
                    + Mth.sin(progress * Mth.TWO_PI
                        + unit(random, 7) * Mth.TWO_PI) * craterRadius * 0.075F;
                px = Mth.cos(angle) * radial;
                pz = Mth.sin(angle) * radial;
                float initialHeight = 2.2F + unit(random, 8) * 9.5F;
                float settle = smoothstep(Mth.clamp(localAge / 190.0F,
                    0.0F, 1.0F));
                float groundHeight = Mth.lerp(unit(random, 9),
                    craterFloor + 0.15F, 1.4F);
                py = Mth.lerp(settle, initialHeight, groundHeight);
                particleRadius = 2.2F + unit(random, 10) * 3.9F;
            } else {
                float flow = unit(random, 12) + localAge
                    * (0.00020F + unit(random, 13) * 0.00012F);
                flow -= Mth.floor(flow);
                // Smoothstep alone packed the two ends with smoke and
                // starved the middle just as the column reached full height.
                float riseProgress = Mth.lerp(0.26F, flow, smoothstep(flow));
                float radial = radialFraction * columnRadius * NuclearCloudDynamics.columnProfile(riseProgress)
                    * Mth.lerp(0.55F, 1, COLUMN_FLOW.sample(COLUMN_FLOW.billow, riseProgress));
                float rise = riseProgress * (capUnderside - craterFloor);
                float curl = Mth.sin(localAge * 0.043F
                    + unit(random, 7) * Mth.TWO_PI) * columnRadius * 0.11F;
                px = Mth.cos(angle) * radial
                    + Mth.cos(angle + Mth.HALF_PI) * curl
                    + COLUMN_FLOW.sample(COLUMN_FLOW.x, riseProgress);
                pz = Mth.sin(angle) * radial
                    + Mth.sin(angle + Mth.HALF_PI) * curl
                    + COLUMN_FLOW.sample(COLUMN_FLOW.z, riseProgress);
                py = craterFloor + 0.18F + rise;
                particleRadius = Mth.lerp(radialFraction,
                    7.1F + 0.88F * scale, 4.80F + 0.50F * scale)
                    * (0.96F + unit(random, 9) * 0.44F);
            }
            int tone = smokeTone(random, baseCloud, progress);
            if (!baseCloud) {
                // Shade the column as a whole so individual bright cards
                // do not read as detached illuminated spheres.
                float across = Mth.clamp((pz - px) / columnRadius, -1, 1);
                tone = (int)(76 + 0.48F * (tone - 76) + 16 * across + 14 * py / columnHeight);
            }
            float light = BlastRadiance.scatter(energy, px, py - craterRadius * 0.64F,
                pz, craterRadius, unit(random, 15));
            int rgb = BlastRadiance.warm(tone * 0x010101, light);
            float tail = progress < 0.90F ? 1.0F
                : smoothstep(Mth.clamp((1.0F - progress) / 0.10F,
                    0.0F, 1.0F));
            float alpha = (baseCloud ? 0.40F * NuclearCloudDynamics.baseSmokeWeight(age) : 0.95F)
                * (0.22F + 0.78F * smoothstep((float) age / 260.0F))
                * smoothstep(Mth.clamp(localAge / 7.0F, 0.0F, 1.0F))
                * (baseCloud ? tail : 1.0F) * systemFade;
            billboard(pose, buffer, px, py, pz, particleRadius * (baseCloud ? 1.0F : coverageScale * 1.46F),
                unit(random, 10) * Mth.TWO_PI
                    + localAge * signed(random, 11) * 0.0038F,
                rgb >> 16, rgb >> 8 & 255, rgb & 255, alpha,
                BlastRadiance.light(baseCloud ? 0x880088 : 0x900090, light), basis);
        }
        renderBody(pose, buffer, age, scale, seed, basis, systemFade);
        renderCondensationRing(pose, buffer, age, scale, seed, lod, basis);
    }

    /**
     * A small, persistent ring of pale condensation follows the growing cap. It is
     * rendered through the existing batched smoke pass, so it costs a bounded number
     * of billboards and never competes with Minecraft's vanilla particle budget.
     */
    private static void renderVapourSkirt(PoseStack.Pose pose, VertexConsumer buffer, double age,
        float scale, long seed, Basis basis, float capY, float capRadius, float capDepth) {
        float t = (float)(age - NuclearCloudDynamics.collapseTick(scale) - 214);
        if (t <= 0 || t >= 440) return;
        // Sloping layers of vapour detach at the rim. Project the thin layer
        // more broadly from above, preserving a shallow lip at the horizon.
        float fade = smoothstep(t / 52) * (1 - smoothstep((t - 160) / 280));
        float open = 1 - (float)Math.exp(-t / 76);
        float width = (capRadius * 1.43F + scale * 12) * open;
        float aspect = 0.29F + 0.66F * Math.abs(basis.normal.y);
        Basis flat = new Basis(basis.right, new Vector3f(basis.up).mul(aspect), basis.normal, basis.view);
        for (int i = 0; i < 96; i++) {
            float angle = i * Mth.TWO_PI / 96;
            float lobe = NuclearCloudDynamics.billow(angle, age, seed);
            float dx = Mth.cos(angle), dz = Mth.sin(angle);
            for (int band = 0; band < 5; band++) {
                long random = mix(seed ^ i * 3877L ^ band * 173L);
                float f = Mth.clamp((band + signed(random, 4) * 0.58F) / 4.0F, 0, 1);
                float r = width * (0.47F + f * 0.53F + lobe * 0.055F + signed(random, 1) * 0.013F);
                float h = capY + capDepth * 0.32F + width * (0.115F - f * 0.10F + 0.031F * lobe + 0.009F * signed(random, 6));
                // Break the thinning edge into drifting arcs where rising
                // soot punches through the cooler layer.
                float openings = smoothstep(0.74F - lobe * 0.93F
                    + 0.22F * Mth.sin(7 * angle + (float)age * 0.008F));
                float opacity = fade * (band == 4 ? 0.19F : 0.095F) * openings;
                billboard(pose, buffer, dx * r, h, dz * r, width * (0.10F + unit(random, 3) * 0.075F),
                    0, 221, 230, 237, opacity, 0xE000A0, flat);
            }
        }
    }

    private static void renderCondensationRing(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float scale,
        final long seed, final WarheadMesh.Lod lod, final Basis basis) {
        if (age < NuclearCloudDynamics.collapseTick(scale) + 176 || age >= 1_050.0) return;
        int count = switch (lod) {
            case NEAR -> 144;
            case MEDIUM -> 128;
            case FAR -> 112;
        };
        float capRadius = packedCapRadius(age, scale);
        float capDepth = packedCapDepth(age, scale);
        float capY = packedCapCenterY(age, scale);
        renderVapourSkirt(pose, buffer, age, scale, seed, basis, capY, capRadius, capDepth);
        Basis flat = new Basis(basis.right, new Vector3f(basis.up).mul(
            0.40F + 0.60F * Math.abs(basis.normal.y)), basis.normal, basis.view);
        // Condensation rides the lifted crown, after the dense vertical
        // column has cleared the ground. The initial pressure front owns the sky.
        for (int ring = 0; ring < 2; ring++) {
            boolean high = ring == 1;
            double start = NuclearCloudDynamics.collapseTick(scale) + (high ? 255 : 176);
            double end = high ? 890 : 810;
            if (age < start || age >= end) continue;
            float fadeIn = smoothstep((float)((age - start) / 110));
            float fadeOut = smoothstep((float)((end - age) / 320));
            for (int index = 0; index < count; index++) {
                long random = mix(seed ^ 0x434F4E44454E534CL
                    ^ index * 0x9E3779B97F4A7C15L ^ ring * 0xD1B54A32D192ED03L);
                float angle = index * Mth.TWO_PI / count + signed(random, 0) * 0.012F
                    + (float) age * 0.0005F;
                float lobe = NuclearCloudDynamics.billow(angle, age, seed);
                float radius = capRadius * ((high ? 0.94F : 0.89F)
                    + 0.36F * smoothstep((float)((age - start) / 430.0)) + lobe * 0.07F);
                float px = Mth.cos(angle) * radius;
                float pz = Mth.sin(angle) * radius;
                float py = capY + capDepth * ((high ? 0.31F : -0.58F) + lobe * 0.05F)
                    + Mth.sin((float) age * 0.026F + unit(random, 5) * Mth.TWO_PI)
                        * (0.6F + scale * 0.22F);
                float particleRadius = Math.max(3.2F, radius * Mth.PI / count * 3.28F)
                    * (0.8F + unit(random, 6) * 0.45F);
                int tone = 202 + Math.floorMod((int) (random >>> 20), 44);
                float alpha = 0.083F * smoothstep(0.77F - lobe) * fadeIn * fadeOut;
                billboard(pose, buffer, px, py, pz, particleRadius,
                    unit(random, 8) * Mth.TWO_PI + (float) age * signed(random, 9) * 0.003F,
                    tone, tone, Mth.clamp(tone + 5, 0, 255), alpha, 0xC000C0, flat);
            }
        }
    }

    private static float columnHeight(final double age, final float scale) {
        float craterFloor = -Math.max(7.0F, NuclearCloudDynamics.craterRadius(scale) * 0.30F);
        return packedCapCenterY(age, scale) - packedCapDepth(age, scale) * 0.34F - craterFloor;
    }

    private static float columnCoverage(final float fullCount, final int count,
        final float height) {
        // Stretching the original population through a taller stalk reduced its
        // optical coverage. Preserve that coverage without adding more cards.
        return (float) Math.sqrt(fullCount / count * Math.max(1.0F, height / 180.0F));
    }

    private static float packedCapCenterY(final double age, final float scale) {
        return NuclearCloudDynamics.capHeight(age, scale);
    }

    private static float packedCapRadius(final double age, final float scale) {
        return NuclearCloudDynamics.capRadius(age, scale);
    }

    private static float packedCapDepth(final double age, final float scale) {
        return NuclearCloudDynamics.capDepth(age, scale);
    }

    private static float densityMultiplier() {
        return Mth.clamp((float) Math.sqrt(
            WarheadRenderSettings.qualityScale()), 0.50F, 2.0F);
    }

    private static int smokeTone(final long random, final boolean baseCloud,
        final float progress) {
        int variation = Math.floorMod((int) (random >>> 19), 58);
        int base = baseCloud ? 38 : 37;
        if (!baseCloud && Math.floorMod((int) (random >>> 11), 10) <= 1) base += 48;
        return Mth.clamp(base + variation - (int) (progress * 20.0F), 24, 188);
    }

    private static Colour fireColour(final float heat, final long random) {
        int rgb = BlastRadiance.fire(heat + signed(random, 17) * 0.09F);
        return new Colour(rgb >> 16, rgb >> 8 & 255, rgb & 255);
    }

    private static int heatLight(final float heat) {
        if (heat >= 0.58F) return 0xF000F0;
        if (heat >= 0.42F) return 0xD000D0;
        return 0xB000B0;
    }

    /** Shared sampled flow avoids several transcendental calls per stalk card. */
    private static final class ColumnFlow {
        final float[] x = new float[65], z = new float[65], billow = new float[65];
        private double age = Double.NaN;
        private float scale;
        private long seed;

        void update(final double age, final float scale, final long seed) {
            if (this.age == age && this.scale == scale && this.seed == seed) return;
            this.age = age; this.scale = scale; this.seed = seed;
            for (int index = 0; index <= 64; index++) {
                double fraction = index / 64.0;
                x[index] = NuclearCloudDynamics.columnOffset(fraction, age, scale, seed, false);
                z[index] = NuclearCloudDynamics.columnOffset(fraction, age, scale, seed, true);
                billow[index] = NuclearCloudDynamics.columnBillow(fraction, age, seed);
            }
        }

        float sample(final float[] values, final float fraction) {
            float position = Mth.clamp(fraction * 64, 0, 64);
            int index = Math.min(63, (int) position);
            return Mth.lerp(position - index, values[index], values[index + 1]);
        }
    }

    private record Colour(int red, int green, int blue) { }

    private record Basis(Vector3f right, Vector3f up, Vector3f normal, BlastView view) {
        private static Basis from(final Quaternionf camera, BlastView view) {
            return new Basis(new Vector3f(1.0F, 0.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 1.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 0.0F, 1.0F).rotate(camera), view);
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
            .setUv(WarheadRenderPipelines.blastU(u, 2), v).setOverlay(0x000A0000).setLight(light)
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
