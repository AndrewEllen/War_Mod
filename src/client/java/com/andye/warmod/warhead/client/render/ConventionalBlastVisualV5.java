package com.andye.warmod.warhead.client.render;

import net.minecraft.client.renderer.texture.OverlayTexture;
import com.andye.warmod.warhead.NuclearCloudDynamics;
import com.andye.warmod.warhead.client.WarheadClientVisualProfile;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Deterministic conventional blast made from a broad crater fire, a narrower
 * rising internal core and irregular smoke lobes. Debris owns its wake.
 * Every non-nuclear smoke particle settles to ground and receives its own fade
 * window so no whole section of the effect disappears in one frame.
 */
public final class ConventionalBlastVisualV5 {
    private static final int MAX_CACHED_FIRE_FRAMES = 24;
    private static final float BILLOW_RETENTION = 0.52F;
    private static final float BILLOW_COVERAGE = (float) (1.0 / Math.sqrt(BILLOW_RETENTION));
    private static final Map<Long, FireFrame> FIRE_FRAMES =
        new LinkedHashMap<>(32, 0.75F, true);
    private static volatile int lastActive;
    private static volatile int lastCulled;

    private ConventionalBlastVisualV5() { }

    // The whole volume expands together. A late particle is born on
    // the current envelope instead of restarting at the impact position.
    static float expansion(float age, float scale) {
        return 0.11F + 0.89F * (float)-Math.expm1(-Math.max(0, age) / (3.7F + 3.2F * scale));
    }

    /** Draw each cooling fireball card once, in the same sorted batch as its ash. */
    public static void renderThermal(final PoseStack.Pose pose, final VertexConsumer buffer,
        final double age, final float scale, final long seed,
        final WarheadMesh.Lod lod, final Quaternionf camera) {
        if (age < 0.0 || age >= 400.0) return;
        FireFrame frame = fireFrame(age, scale, seed, lod);
        Basis basis = Basis.from(camera);
        // A small, short incandescent kernel bridges the first few
        // frames while the independently seeded hot pockets ignite.
        if (age < 24) {
            float r = (2 + 13.5F * scale) * expansion((float)age + 1.7F, scale);
            float fade = 1 - smoothstep((float)age / 24);
            billboard(pose, buffer, 0, r * 0.48F, 0, r * 1.24F, 0, 255, 237, 157,
                0.93F * fade, 0xF000F0, basis);
        }
        float coverage = 1.35F * (float) Math.sqrt(3_850.0F / switch (lod) {
            case NEAR -> 3_850.0F;
            case MEDIUM -> 1_850.0F;
            case FAR -> 690.0F;
        });
        for (int index = 0; index < frame.size; index++) {
            billboard(pose, buffer, frame.x[index], frame.y[index], frame.z[index],
                frame.radius[index] * coverage, frame.rotation[index], frame.red[index],
                frame.green[index], frame.blue[index], 0.94F * frame.alphaFactor[index],
                BlastRadiance.light(0xA00080, frame.temperature[index]), basis);
        }
    }

    public static void renderFireCore(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float visualScale,
        final WarheadClientVisualProfile profile, final long seed,
        final WarheadMesh.Lod lod, final Quaternionf camera) {
        renderFire(pose, buffer, age, visualScale, seed, lod, camera, FirePass.CORE);
    }

    public static void renderHot(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float visualScale,
        final WarheadClientVisualProfile profile, final long seed,
        final WarheadMesh.Lod lod, final Quaternionf camera) {
        renderFire(pose, buffer, age, visualScale, seed, lod, camera, FirePass.HOT);
    }

    public static void renderCooling(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float visualScale,
        final WarheadClientVisualProfile profile, final long seed,
        final WarheadMesh.Lod lod, final Quaternionf camera) {
        renderFire(pose, buffer, age, visualScale, seed, lod, camera, FirePass.COOLING);
    }

    public static void renderSmokeCore(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float visualScale,
        final WarheadClientVisualProfile profile, final long seed,
        final WarheadMesh.Lod lod, final Quaternionf camera) {
        renderSmoke(pose, buffer, age, visualScale, seed, lod, camera, true);
    }

    public static void renderSmoke(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float visualScale,
        final WarheadClientVisualProfile profile, final long seed,
        final WarheadMesh.Lod lod, final Quaternionf camera) {
        renderSmoke(pose, buffer, age, visualScale, seed, lod, camera, false);
    }

    /**
     * Proven CPU coverage around the cooling body. This remains active even
     * when the GPU semantic shroud is healthy until runtime parity is measured.
     */
    public static void renderSmokeShroud(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double age, final float visualScale,
        final long seed, final WarheadMesh.Lod lod, final Quaternionf camera) {
        renderSmokeSkirt(pose, buffer, (float)age, visualScale, seed, lod, camera);
        renderTurbulentShroud(pose, buffer, age, visualScale, seed, lod, camera);
    }

    // Tightly grouped pockets roll away from the hot base, then curl back up.
    // The centre stays porous. Outlying lobes ride above the forest canopy.
    static float skirtRadius(float age, float scale) {
        return (2 + 13.5F * scale) * (float)-Math.expm1(-Math.max(0, age) / (4.4F + scale * 3));
    }

    private static void renderSmokeSkirt(PoseStack.Pose pose, VertexConsumer buffer,
            float age, float scale, long seed, WarheadMesh.Lod lod, Quaternionf camera) {
        if (age <= 0 || age >= 204) return;
        Basis basis = Basis.from(camera);
        int lobes = 12 + (int)(unit(seed, 80) * 7);
        int samples = switch (lod) { case NEAR -> 36; case MEDIUM -> 22; case FAR -> 13; };
        float coverage = (float)Math.sqrt(28.0 / samples);
        float heat = BlastRadiance.intensity(age, false);
        for (int i = 0; i < lobes; i++) {
            long key = mix(seed + 0x39AF7F4EL * (i + 1));
            float angle = (i + signed(key, 0) * 0.37F) * Mth.TWO_PI / lobes;
            float t = age - 0.7F - unit(key, 1) * 6;
            if (t <= 0) continue;
            boolean low = unit(key, 2) < 0.46F;
            float radius = skirtRadius(t, scale);
            float curl = t * (0.027F + 0.022F * unit(key, 3));
            float swell = 1 - (float)Math.exp(-0.048 * t);
            float reach = (low ? 1.36F : 0.95F) + 0.54F * unit(key, 4);
            float height = (low ? 0.32F : 0.49F) + 0.42F * unit(key, 5);
            float up = (low ? 0.24F : 0.94F) * swell * (0.7F + 0.8F * unit(key, 6));
            float spin = 0.9F * signed(key, 7);
            for (int j = 0; j < samples; j++) {
                long cell = mix(key + 393241L * j);
                float ageHere = t - unit(cell, 0) * 5;
                if (ageHere <= 0) continue;
                float alpha = smoothstep(ageHere / 5) * (1 - smoothstep((ageHere - 38 - unit(cell, 1) * 68) / 90));
                if (alpha < 0.01F) continue;
                float roll = curl + j * 2.39996F;
                float track = reach + 0.27F * Mth.cos(roll) + signed(cell, 2) * 0.19F
                    + swell * (low ? 0.71F : -0.16F);
                float a = angle + signed(cell, 3) * 0.26F + spin * swell * 0.28F;
                float y = height + up + Mth.sin(roll) * 0.22F + signed(cell, 4) * 0.25F;
                float size = radius * (0.13F + 0.22F * unit(cell, 5)) * (1 + 0.42F * swell) * coverage;
                float light = heat * (low ? 0.34F : 0.44F) * (1 - 0.63F * unit(cell, 6))
                    * (1 - 0.58F * smoothstep((track - 0.8F) / 0.9F));
                int tone = (int)((low ? 82 : 36) + unit(cell, 7) * 45 + 14 * Mth.sin(roll));
                int rgb = BlastRadiance.warm(tone * 0x010101, light);
                billboard(pose, buffer, radius * track * Mth.cos(a), radius * y, radius * track * Mth.sin(a),
                    size, spin * curl + j, rgb >> 16, rgb >> 8 & 255, rgb & 255,
                    alpha * (low ? 0.38F : 0.59F), BlastRadiance.light(0x980080, light), basis);
            }
        }
    }

    public static DebugSnapshot debugSnapshot() {
        return new DebugSnapshot(lastActive, 0, lastCulled, 0);
    }

    static synchronized void clear() {
        FIRE_FRAMES.clear();
        lastActive = 0;
        lastCulled = 0;
    }

    private static void renderFire(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double rawAge, final float rawScale,
        final long seed, final WarheadMesh.Lod lod, final Quaternionf camera,
        final FirePass requestedPass) {
        if (rawAge < 0.0 || rawAge >= 900.0) return;
        FireFrame frame = fireFrame(rawAge, rawScale, seed, lod);
        Basis basis = Basis.from(camera);
        for (int index = 0; index < frame.size; index++) {
            float heat = frame.temperature[index];
            float glowing = smoothstep(Mth.clamp((heat - (frame.inner[index] ? 0.46F : 0.62F))
                / (frame.inner[index] ? 0.22F : 0.18F), 0.0F, 1.0F));
            float materialWeight = switch (requestedPass) {
                case CORE -> frame.inner[index] ? 0.0F : glowing;
                case HOT -> frame.inner[index] ? glowing : 0.0F;
                case COOLING -> 1.0F - glowing;
            };
            if (materialWeight <= 0.001F) continue;
            float alpha = switch (requestedPass) {
                case CORE -> 0.99F;
                case HOT -> 0.96F;
                case COOLING -> 0.89F;
            } * frame.alphaFactor[index] * materialWeight;
            billboard(pose, buffer, frame.x[index], frame.y[index], frame.z[index],
                frame.radius[index], frame.rotation[index], frame.red[index],
                frame.green[index], frame.blue[index], alpha,
                0xF000F0, basis);
        }
    }

    /**
     * The three fire layers use distinct render types, but their particle
     * distribution is identical. Building it once per submitted frame avoids
     * re-running the expensive deterministic volume math for every layer.
     */
    private static synchronized FireFrame fireFrame(final double rawAge,
        final float rawScale, final long seed, final WarheadMesh.Lod lod) {
        FireFrame existing = FIRE_FRAMES.get(seed);
        if (existing != null && existing.matches(rawAge, rawScale, lod)) return existing;
        FireFrame frame = buildFireFrame(rawAge, rawScale, lod, seed, existing);
        FIRE_FRAMES.put(seed, frame);
        while (FIRE_FRAMES.size() > MAX_CACHED_FIRE_FRAMES) {
            Iterator<Long> iterator = FIRE_FRAMES.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
        return frame;
    }

    private static FireFrame buildFireFrame(final double rawAge, final float rawScale,
        final WarheadMesh.Lod lod, final long seed, final FireFrame reusable) {
        float age = (float) rawAge;
        float scale = Mth.clamp(rawScale, 0.28F, 1.75F);
        float craterRadius = 2.0F + 13.5F * scale;
        float smallYieldBoost = 1.0F + Mth.clamp((0.72F - scale) / 0.72F,
            0.0F, 1.0F) * 0.34F;
        float bodyRadius = craterRadius
            * (1.01F + unit(seed, 0) * 0.16F) * smallYieldBoost;
        float craterFloor = -Math.max(1.1F, craterRadius * 0.22F);
        float budget = densityMultiplier();
        int base = switch (lod) {
            case NEAR -> 3_850;
            case MEDIUM -> 1_850;
            case FAR -> 690;
        };
        int count = Math.max(128, Math.round(base * budget));
        int maximumCount = Math.max(count, Math.round(3_850 * budget));
        FireFrame frame = reusable != null && reusable.capacity() >= maximumCount
            ? reusable : new FireFrame(maximumCount);
        frame.reset(rawAge, rawScale, lod);
        float growth = expansion(age, scale);
        float turnover = smoothstep((age - 8) / 42);
        float rollTime = (float)-Math.expm1(-age / 78) * 2.75F + age * 0.005F;
        float phase = unit(seed, 7) * Mth.TWO_PI + rollTime;
        float cool = smoothstep((age - 61) / 124);
        int active = 0;
        int culled = 0;

        for (int index = 0; index < count; index++) {
            long random = mix(seed ^ 0x464952455F563737L
                ^ index * 0x9E3779B97F4A7C15L);
            // Retain stable, larger billows to connect the body and reduce the
            // granular appearance and rendering cost of thousands of tiny dots.
            if (unit(random, 22) > BILLOW_RETENTION) { culled++; continue; }
            boolean inner = unit(random, 0) < 0.39F;
            float onset = inner ? unit(random, 1) * 8.0F
                : unit(random, 1) * 11.0F;
            float localAge = age - onset;
            if (localAge < 0.0F) {
                culled++;
                continue;
            }

            float coolingTime = inner
                ? 260.0F + unit(random, 2) * 63.0F
                : 143.0F + unit(random, 2) * 91.0F;
            // A cold fold is still opaque soot. Retire by particle age,
            // independently of its colour, and hand off to the rising smoke.
            float spent = smoothstep((localAge / coolingTime - 0.61F) / 0.41F);
            if (spent >= 1) {
                culled++;
                continue;
            }

            float volumeRadius = bodyRadius * growth * (inner ? 0.74F : 1.0F);
            float lift = smoothstep(localAge / (inner ? 172 : 151));
            float centerY = growth * (craterFloor + bodyRadius * (inner ? 0.72F : 0.62F))
                + bodyRadius * lift * (inner ? 0.72F : 0.58F);

            float angle = unit(random, 4) * Mth.TWO_PI
                + rollTime * signed(random, 5) * (inner ? 0.23F : 0.14F);
            float radialFraction = Mth.sqrt(unit(random, 6));
            float shellY = signed(random, 7);
            if (buriedFire(random, radialFraction, shellY, inner, lod)) {
                culled++;
                continue;
            }
            float dome = Mth.sqrt(Math.max(0.0F,
                1.0F - radialFraction * radialFraction));
            float horizontal = radialFraction * volumeRadius
                * (0.78F + unit(random, 8) * 0.39F);
            float billow = NuclearCloudDynamics.billow(angle, localAge * 2.5, seed);
            float eddy = Mth.sin(6 * angle + 3 * shellY + phase);
            horizontal *= 1.08F + billow * 0.21F + 0.058F * eddy;
            float verticalRadius = volumeRadius * (inner ? 1.31F : 1.02F)
                * (0.86F + unit(random, 9) * 0.30F + billow * 0.16F);
            float clusterNoise = Mth.sin(unit(random, 10) * Mth.TWO_PI
                + localAge * 0.033F) * volumeRadius * 0.12F;
            float px = Mth.cos(angle) * horizontal
                + Mth.cos(angle + Mth.HALF_PI) * clusterNoise
                + signed(random, 11) * volumeRadius * 0.11F;
            float pz = Mth.sin(angle) * horizontal
                + Mth.sin(angle + Mth.HALF_PI) * clusterNoise
                + signed(random, 12) * volumeRadius * 0.11F;
            float py = centerY + shellY * verticalRadius * dome;
            if (inner) py += Mth.abs(shellY) * bodyRadius * 0.14F * growth;
            if (py < -craterRadius * 0.34F) {
                culled++;
                continue;
            }

            float particleSize = Mth.lerp(radialFraction,
                1.82F + scale * 0.82F, 0.40F + scale * 0.24F)
                * (0.48F + unit(random, 13) * 0.94F);
            if (inner) particleSize *= 0.91F;
            particleSize = Math.max(0.82F + scale * 0.30F, particleSize) * BILLOW_COVERAGE;
            float inverse = 1 / (bodyRadius * growth);
            float soot = BlastRadiance.soot(px * inverse, (py - centerY) * inverse, pz * inverse, phase);
            float edge = inner ? 0.24F : 0.61F + 0.39F * radialFraction;
            float charred = smoothstep((soot + unit(random, 17) * 0.15F - 0.31F) / 0.57F)
                * turnover * edge;
            float heat = Mth.clamp(1.02F + signed(random, 3) * 0.09F
                - turnover * (0.12F + 0.15F * soot) - cool * (inner ? 0.61F : 0.84F)
                - charred * 0.70F, 0, 1);
            float ash = smoothstep((0.48F - heat) / 0.34F);
            int tone = (int)(15 + unit(random, 18) * 26 + 19 * (1 - soot));
            int colour = BlastRadiance.mix(BlastRadiance.fire(heat), tone * 0x010101, ash);
            float alphaFactor = smoothstep(localAge / 5) * (1 - spent);
            frame.add(px, py, pz, particleSize * growth * (0.92F + 0.26F * charred),
                unit(random, 14) * Mth.TWO_PI
                    + rollTime * signed(random, 15) * 0.49F,
                colour >> 16, colour >> 8 & 255, colour & 255, alphaFactor, heat, inner);
            active++;
        }
        lastActive = active;
        lastCulled = culled;
        return frame;
    }

    private static void renderSmoke(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double rawAge, final float rawScale,
        final long seed, final WarheadMesh.Lod lod, final Quaternionf camera,
        final boolean corePass) {
        if (rawAge < 6.0 || rawAge >= 1_220.0) return;
        float age = (float) rawAge;
        float scale = Mth.clamp(rawScale, 0.28F, 1.75F);
        float craterRadius = 2.0F + 13.5F * scale;
        float smallYieldBoost = 1.0F + Mth.clamp((0.72F - scale) / 0.72F,
            0.0F, 1.0F) * 0.28F;
        float bodyRadius = craterRadius
            * (0.96F + unit(seed, 0) * 0.16F) * smallYieldBoost;
        float craterFloor = -Math.max(1.1F, craterRadius * 0.22F);
        float budget = densityMultiplier();
        int base = switch (lod) {
            case NEAR -> corePass ? 2_850 : 3_450;
            case MEDIUM -> corePass ? 1_360 : 1_620;
            case FAR -> corePass ? 500 : 610;
        };
        int count = Math.max(128, Math.round(base * budget));
        Basis basis = Basis.from(camera);

        for (int index = 0; index < count; index++) {
            long random = mix(seed ^ (corePass
                ? 0x534D4F4B455F4337L : 0x534D4F4B455F5337L)
                ^ index * 0xD1B54A32D192ED03L);
            if (unit(random, 22) > BILLOW_RETENTION) continue;
            boolean fromInnerFire = unit(random, 0) < 0.37F;
            /* Smoke must overlap the still-burning body instead of arriving only
               after the outer fire has contracted. Staggering is retained so the
               layer grows in rather than appearing as one opaque shell. */
            float onset = fromInnerFire
                ? 16.0F + unit(random, 1) * 114.0F
                : 6.0F + unit(random, 1) * 91.0F;
            float localAge = age - onset;
            if (localAge < 0.0F) continue;
            float life = 650.0F + unit(random, 2) * 410.0F;
            if (localAge >= life) continue;
            float progress = localAge / life;

            float radialFraction = Mth.sqrt(unit(random, 3));
            boolean central = radialFraction < (corePass ? 0.69F : 0.35F);
            if (central != corePass) continue;
            if (buriedSmoke(random, radialFraction, corePass, lod)) continue;
            float clusterAngle = unit(random, 4) * Mth.TWO_PI;
            float clusterDistance = bodyRadius * unit(random, 5)
                * (corePass ? 0.27F : 0.72F);
            float clusterX = Mth.cos(clusterAngle) * clusterDistance;
            float clusterZ = Mth.sin(clusterAngle) * clusterDistance;
            float localAngle = unit(random, 6) * Mth.TWO_PI
                + localAge * signed(random, 7) * 0.0025F;
            float lobeRadius = bodyRadius * (fromInnerFire ? 0.60F : 0.88F)
                * (0.68F + unit(random, 8) * 0.44F);
            float radial = radialFraction * lobeRadius;

            float earlyRise = fromInnerFire
                ? 5.0F + unit(random, 9) * 6.8F
                : 2.2F + unit(random, 9) * 5.2F;
            float airborneY = craterFloor + bodyRadius
                * (fromInnerFire ? 0.82F : 0.50F) + earlyRise
                + signed(random, 13) * bodyRadius
                    * (fromInnerFire ? 0.49F : 0.38F);
            /* Keep the turbulent body airborne through most of its useful life.
               Ground settling is a late transition, not the main motion. */
            float settleStart = 0.38F + unit(random, 10) * 0.20F;
            float settleEnd = 0.82F + unit(random, 11) * 0.13F;
            float settle = smoothstep(Mth.clamp((progress - settleStart)
                / Math.max(0.10F, settleEnd - settleStart), 0.0F, 1.0F));
            float groundY = 0.08F + unit(random, 12) * (corePass ? 0.55F : 0.36F);
            float px = clusterX + Mth.cos(localAngle) * radial
                + signed(random, 14) * bodyRadius * 0.11F;
            float pz = clusterZ + Mth.sin(localAngle) * radial
                + signed(random, 15) * bodyRadius * 0.11F;
            float roll = smoothstep(localAge / (100 + 95 * unit(random, 21)));
            float eddy = Mth.sin(clusterAngle * 4 + localAge * 0.027F);
            float py = Mth.lerp(settle, airborneY + roll * bodyRadius
                * ((fromInnerFire ? 0.86F : 0.32F) + 0.22F * eddy), groundY);
            px += roll * bodyRadius * 0.16F * Mth.sin(clusterAngle + age * 0.017F);
            pz += roll * bodyRadius * 0.16F * Mth.cos(clusterAngle + age * 0.017F);

            float particleSize = Mth.lerp(radialFraction,
                2.05F + scale * 0.84F, 0.30F + scale * 0.22F)
                * (0.60F + unit(random, 16) * 0.78F)
                * (1.0F + progress * 0.50F);
            particleSize = Math.max(0.68F + scale * 0.24F, particleSize) * BILLOW_COVERAGE;
            float fadeStart = 0.78F + unit(random, 17) * 0.17F;
            float finalFade = progress < fadeStart ? 1.0F
                : smoothstep(Mth.clamp((1.0F - progress)
                    / Math.max(0.035F, 1.0F - fadeStart), 0.0F, 1.0F));
            float alpha = (corePass ? 0.96F : 0.88F)
                * smoothstep(Mth.clamp(localAge / 9.0F, 0.0F, 1.0F))
                * finalFade;
            float scattered = BlastRadiance.scatter(BlastRadiance.intensity(age, false),
                px, py - bodyRadius * 0.38F, pz, bodyRadius, unit(random, 25));
            float soot = BlastRadiance.soot(px / bodyRadius, py / bodyRadius, pz / bodyRadius,
                unit(seed, 7) * Mth.TWO_PI + age * 0.016F);
            scattered *= (0.71F + 0.24F * eddy) * (1 - 0.90F * soot);
            alpha *= 1 - 0.54F * (1 - soot) * (1 - smoothstep((age - 81) / 80));
            int tone = smokeTone(random, corePass, progress);
            tone = Mth.clamp((int) (tone * Mth.clamp(0.82F + py / (bodyRadius * 2.0F) * 0.22F
                + (px - pz) / bodyRadius * 0.08F, 0.62F, 1.14F)), 20, 220);
            tone = (int)(tone * (1 - 0.54F * soot));
            int colour = BlastRadiance.warm(tone * 0x010101, scattered);
            billboard(pose, buffer, px, py, pz, particleSize,
                unit(random, 18) * Mth.TWO_PI
                    + localAge * signed(random, 19) * 0.0030F,
                colour >> 16, colour >> 8 & 255, colour & 255, alpha,
                BlastRadiance.light(corePass ? 0x900090 : 0xA000A0, scattered), basis);
        }
    }

    /**
     * Irregular wall around the fireball. It begins at the same temperature as
     * the core, then cools into varied grey lobes with deliberately uneven
     * elevations and gaps rather than a uniform circling cylinder.
     */
    private static void renderTurbulentShroud(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double rawAge, final float rawScale,
        final long seed, final WarheadMesh.Lod lod, final Quaternionf camera) {
        if (!ConventionalSmokeShroudPolicy.active(rawAge)) return;
        float age = (float) rawAge;
        float scale = Mth.clamp(rawScale, 0.28F, 1.75F);
        float craterRadius = 2.0F + 13.5F * scale;
        float bodyRadius = craterRadius * (1.02F + unit(seed, 20) * 0.12F);
        int base = switch (lod) {
            case NEAR -> 1_750;
            case MEDIUM -> 820;
            case FAR -> 300;
        };
        int count = Math.max(72, Math.round(base * densityMultiplier()));
        Basis basis = Basis.from(camera);

        for (int index = 0; index < count; index++) {
            long random = mix(seed ^ 0x5348524F55445F37L
                ^ index * 0x94D049BB133111EBL);
            if (unit(random, 22) > BILLOW_RETENTION) continue;
            float onset = unit(random, 0) * 37.0F;
            float localAge = age - onset;
            if (localAge < 0.0F) continue;
            float life = ConventionalSmokeShroudPolicy.individualLifetime(unit(random, 1));
            if (localAge >= life) continue;
            float progress = localAge / life;
            float angle = unit(random, 2) * Mth.TWO_PI
                + localAge * signed(random, 3) * 0.0044F;
            float sectorWave = 0.5F + 0.32F * Mth.sin(angle * 5.0F + age * 0.045F)
                + 0.18F * Mth.sin(angle * 11.0F + 0.065F * age + unit(random, 4));
            float radial = skirtRadius(localAge, scale) * (0.80F + unit(random, 5) * 0.46F)
                * (1.0F - progress * 0.22F);
            float heightBand = skirtRadius(localAge, scale) * (0.31F + sectorWave * 1.04F)
                + signed(random, 6) * bodyRadius * 0.20F;
            float settleStart = ConventionalSmokeShroudPolicy.settlingStart(unit(random, 7));
            float settle = smoothstep(Mth.clamp((age - settleStart)
                / (80.0F + unit(random, 8) * 60.0F), 0.0F, 1.0F));
            float py = Mth.lerp(settle,
                -Math.max(1.1F, craterRadius * 0.22F) + heightBand,
                0.08F + unit(random, 8) * 0.42F);
            float px = Mth.cos(angle) * radial
                + signed(random, 9) * bodyRadius * 0.13F;
            float pz = Mth.sin(angle) * radial
                + signed(random, 10) * bodyRadius * 0.13F;
            // Soot outside the fireball scatters the same light as the
            // interior. A separate long-lived flame here left a glowing box.
            float scatter = BlastRadiance.scatter(BlastRadiance.intensity(age, false), px,
                py - bodyRadius * 0.36F, pz, bodyRadius, unit(random, 11));
            scatter *= 0.76F * (1 - sectorWave);
            int sootTone = (int)(smokeTone(random, false, progress) * (1 - 0.58F * sectorWave));
            int rgb = BlastRadiance.warm(sootTone * 0x010101, scatter);
            int light = BlastRadiance.light(0xA000A0, scatter);
            float particleSize = (0.34F + unit(random, 13) * 1.80F)
                * (0.88F + scale * 0.24F) * (1.0F + progress * 0.36F);
            particleSize = Math.max(0.76F + scale * 0.26F, particleSize) * BILLOW_COVERAGE;
            float fadeStart = 0.76F + unit(random, 14) * 0.20F;
            float fade = progress < fadeStart ? 1.0F
                : smoothstep(Mth.clamp((1.0F - progress)
                    / Math.max(0.025F, 1.0F - fadeStart), 0.0F, 1.0F));
            float alpha = (0.56F + unit(random, 15) * 0.29F) * fade
                * smoothstep(Mth.clamp(localAge / 10, 0, 1))
                * ConventionalSmokeShroudPolicy.coverage(rawAge)
                * ConventionalSmokeShroudPolicy.systemFade(rawAge);
            billboard(pose, buffer, px, py, pz, particleSize,
                unit(random, 16) * Mth.TWO_PI
                    + localAge * signed(random, 17) * 0.004F,
                rgb >> 16, rgb >> 8 & 255, rgb & 255, alpha, light, basis);
        }
    }

    /**
     * Preserve the visible shell while deterministically thinning billboards
     * buried in the hot volume. Stable seed-based retention avoids temporal
     * sparkle and attacks translucent overdraw without changing simulation or
     * colour calculations.
     */
    private static boolean buriedFire(final long random, final float radial,
        final float vertical, final boolean inner, final WarheadMesh.Lod lod) {
        float radialLimit = inner ? 0.48F : 0.56F;
        if (radial >= radialLimit || Math.abs(vertical) >= 0.62F) return false;
        int keepModulo = switch (lod) {
            case NEAR -> 3;
            case MEDIUM -> 4;
            case FAR -> 6;
        };
        return Math.floorMod((int) (random >>> 32), keepModulo) != 0;
    }

    /** Layer-aware interior rejection for the two smoke volumes. */
    private static boolean buriedSmoke(final long random, final float radial,
        final boolean core, final WarheadMesh.Lod lod) {
        float radialLimit = core ? 0.43F : 0.61F;
        if (radial >= radialLimit) return false;
        int keepModulo = switch (lod) {
            case NEAR -> core ? 3 : 4;
            case MEDIUM -> core ? 4 : 5;
            case FAR -> core ? 6 : 7;
        };
        return Math.floorMod((int) (random >>> 24), keepModulo) != 0;
    }

    private static int smokeTone(final long random, final boolean core,
        final float progress) {
        float region = 0.5F + 0.5F * Mth.sin(
            (random & 0xFFFFL) * 0.00061F + progress * 9.0F);
        int base = core ? 25 : 37;
        int variation = Math.floorMod((int) (random >>> 21), core ? 30 : 40);
        // Sparse silver ash around the dark body catches the skylight.
        if (!core && unit(random, 24) > 0.82F) base += 74;
        return Mth.clamp(base + variation + (int) (region * 17.0F), 20, 182);
    }

    private static float densityMultiplier() {
        return Mth.clamp((float) Math.sqrt(
            WarheadRenderSettings.qualityScale()), 0.50F, 2.0F);
    }

    public record DebugSnapshot(int activeParticles, int spawnedParticlesPerTick,
        int culledParticles, int activeFields) { }

    private enum FirePass { CORE, HOT, COOLING }

    private static final class FireFrame {
        private long ageBits;
        private int scaleBits;
        private WarheadMesh.Lod lod;
        private final float[] x;
        private final float[] y;
        private final float[] z;
        private final float[] radius;
        private final float[] rotation;
        private final float[] alphaFactor;
        private final float[] temperature;
        private final boolean[] inner;
        private final int[] red;
        private final int[] green;
        private final int[] blue;
        private int size;

        private FireFrame(final int capacity) {
            this.x = new float[capacity];
            this.y = new float[capacity];
            this.z = new float[capacity];
            this.radius = new float[capacity];
            this.rotation = new float[capacity];
            this.alphaFactor = new float[capacity];
            this.temperature = new float[capacity];
            this.inner = new boolean[capacity];
            this.red = new int[capacity];
            this.green = new int[capacity];
            this.blue = new int[capacity];
        }

        private int capacity() {
            return x.length;
        }

        private void reset(final double age, final float scale,
            final WarheadMesh.Lod candidateLod) {
            ageBits = Double.doubleToLongBits(age);
            scaleBits = Float.floatToIntBits(scale);
            lod = candidateLod;
            size = 0;
        }

        private boolean matches(final double age, final float scale,
            final WarheadMesh.Lod candidateLod) {
            return ageBits == Double.doubleToLongBits(age)
                && scaleBits == Float.floatToIntBits(scale) && lod == candidateLod;
        }

        private void add(final float px, final float py, final float pz,
            final float particleRadius, final float particleRotation,
            final int particleRed, final int particleGreen, final int particleBlue,
            final float particleAlphaFactor, final float particleTemperature,
            final boolean particleInner) {
            int index = size++;
            x[index] = px;
            y[index] = py;
            z[index] = pz;
            radius[index] = particleRadius;
            rotation[index] = particleRotation;
            alphaFactor[index] = particleAlphaFactor;
            temperature[index] = particleTemperature;
            inner[index] = particleInner;
            red[index] = particleRed;
            green[index] = particleGreen;
            blue[index] = particleBlue;
        }
    }


    record Basis(Vector3f right, Vector3f up, Vector3f normal) {
        static Basis from(final Quaternionf camera) {
            return new Basis(new Vector3f(1.0F, 0.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 1.0F, 0.0F).rotate(camera),
                new Vector3f(0.0F, 0.0F, 1.0F).rotate(camera));
        }
    }

    static void billboard(final PoseStack.Pose pose,
        final VertexConsumer buffer, final float centerX, final float centerY,
        final float centerZ, final float radius, final float rotation,
        final int red, final int green, final int blue, final float alpha,
        final int light, final Basis basis) {
        billboard(pose, buffer, centerX, centerY, centerZ, radius, rotation,
            red, green, blue, alpha, light, basis, 2);
    }

    static void billboard(final PoseStack.Pose pose,
        final VertexConsumer buffer, final float centerX, final float centerY,
        final float centerZ, final float radius, final float rotation,
        final int red, final int green, final int blue, final float alpha,
        final int light, final Basis basis, final int material) {
        float cosine = Mth.cos(rotation);
        float sine = Mth.sin(rotation);
        vertex(pose, buffer, centerX, centerY, centerZ, -radius, -radius,
            cosine, sine, 0.0F, 1.0F, red, green, blue, alpha, light, basis, material);
        vertex(pose, buffer, centerX, centerY, centerZ, radius, -radius,
            cosine, sine, 1.0F, 1.0F, red, green, blue, alpha, light, basis, material);
        vertex(pose, buffer, centerX, centerY, centerZ, radius, radius,
            cosine, sine, 1.0F, 0.0F, red, green, blue, alpha, light, basis, material);
        vertex(pose, buffer, centerX, centerY, centerZ, -radius, radius,
            cosine, sine, 0.0F, 0.0F, red, green, blue, alpha, light, basis, material);
    }

    private static void vertex(final PoseStack.Pose pose,
        final VertexConsumer buffer, final float centerX, final float centerY,
        final float centerZ, final float localX, final float localY,
        final float cosine, final float sine, final float u, final float v,
        final int red, final int green, final int blue, final float alpha,
        final int light, final Basis basis, final int material) {
        float rotatedX = localX * cosine - localY * sine;
        float rotatedY = localX * sine + localY * cosine;
        float offsetX = basis.right.x * rotatedX + basis.up.x * rotatedY;
        float offsetY = basis.right.y * rotatedX + basis.up.y * rotatedY;
        float offsetZ = basis.right.z * rotatedX + basis.up.z * rotatedY;
        buffer.addVertex(pose, centerX + offsetX, centerY + offsetY,
                centerZ + offsetZ)
            .setColor(red, green, blue,
                Mth.clamp((int) (alpha * 255.0F), 0, 255))
            .setUv(WarheadRenderPipelines.blastU(u, material), v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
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

    static float unit(final long value, final int lane) {
        long mixed = mix(value + lane * 0x9E3779B97F4A7C15L);
        return (float) ((mixed >>> 40) * 0x1.0p-24);
    }

    static float signed(final long value, final int lane) {
        return unit(value, lane) * 2.0F - 1.0F;
    }
}
