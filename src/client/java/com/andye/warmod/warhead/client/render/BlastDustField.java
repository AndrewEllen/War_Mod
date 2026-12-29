package com.andye.warmod.warhead.client.render;

import static com.andye.warmod.warhead.client.render.GroundDustFrontRenderer.mix;
import static com.andye.warmod.warhead.client.render.GroundDustFrontRenderer.smoothstep;
import static com.andye.warmod.warhead.client.render.GroundDustFrontRenderer.unit;

import com.andye.warmod.warhead.BlastEjectionProfile;
import com.andye.warmod.warhead.NuclearCloudDynamics;
import com.andye.warmod.warhead.WarheadVisualMath;
import com.andye.warmod.warhead.client.VoxyBlastBridge;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The moving dust front and its broad wake. Fixed angular coverage and
 * logarithmically spaced settling distances bound work at long range. */
final class BlastDustField {
    // Coarse dirt falls out in seconds. Fine airborne silt remains in loose
    // banks throughout the rise, with no additional emitters or tick work.
    private static final int SILT_TICKS = 1210;
    private static final float MIN_STOP_FRACTION = 0.79F;
    private static final float PICKUP_START = 0.26F;
    private static final float SPEED = (float)WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;

    private BlastDustField() { }

    // The companion shader has a lower discard threshold for fine vapour.
    // Keep the ordinary RGBA colour for vanilla and other Iris packs.
    enum Material {
        FRAGMENT(2), DIRT(3), BANK(3), BILLOW(3), SPRAY(6);
        final int tag;
        Material(int tag) { this.tag = tag; }
    }

    record Parcel(float x, float y, float z, float width, float height,
        int rgb, int light, float opacity, float bottom, Material material, float roll) { }

    static boolean active(double age, boolean nuclear, double reach) {
        return age >= 0 && age < reach / WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK
            + (nuclear ? SILT_TICKS : 312);
    }

    static float density(double elapsed, boolean nuclear, float patch) {
        float t = (float)elapsed;
        // The pressure front arrives first. Small eddies entrain soil
        // over several ticks before they reach their full optical depth.
        float rise = smoothstep((t - 2.8F * (1 - patch)) / (8 + 9 * patch));
        float life = nuclear ? 203 + 151 * patch : 92 + 80 * patch;
        float coarse = 1 - smoothstep((t / life - 0.26F) / 0.74F);
        if (!nuclear) {
            float fine = (0.32F + 0.26F * patch) * (1 - smoothstep((t - 77) / (115 + 120 * patch)));
            return rise * (coarse + (1 - coarse) * fine);
        }
        float siltLife = 672 + (SILT_TICKS - 672) * patch;
        float silt = (0.52F + 0.36F * patch) * (1 - smoothstep((t / siltLife - 0.42F) / 0.58F));
        return rise * (coarse + (1 - coarse) * silt);
    }

    // Every parcel leaves the centre with the moving front. Its preferred
    // stopping distance sets the drag. The derivative falls continuously
    // from the launch speed to zero, without a snap at the chosen radius.
    static float sweptRadius(float front, float stop, float patch) {
        float run = Math.max(0, front) * (0.81F + 0.16F * patch);
        float f = run / stop;
        return run / Mth.sqrt(Mth.sqrt(1 + f * f * f * f));
    }

    // Only a short part of the journey is shared with the leading edge.
    // Hide the distant layers while they would be stacked on the origin.
    static float pickup(float front, float stop, float patch) {
        return smoothstep((front / stop - PICKUP_START - 0.13F * patch) / 0.49F);
    }

    static float leadingRadius(float front, float patch, int row) {
        // The flecks roll off the lip at different rates, filling the
        // space behind it without drawing a second concentric ring.
        return front * (row == 0 ? 0.973F - 0.076F * patch : 0.96F - 0.32F * patch);
    }

    static float leadingWeight(float front, float reach, float body) {
        return smoothstep(front / (body * 0.72F)) * smoothstep((1 - front / reach) * 3.5F);
    }

    // One reusable sampler per extraction. Only read loaded terrain or cached LODs.
    private static final class Surface {
        private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        private boolean wet;
        private float floor;

        boolean sample(ClientLevel level, Vec3 source, float x, float z, float radius) {
            int bx = Mth.floor(source.x + x), bz = Mth.floor(source.z + z);
            var chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
            if (chunk == null) {
                int fallback = Mth.floor(Mth.lerp(Math.min(1, radius / 400.0), source.y, level.getSeaLevel()));
                int y = VoxyBlastBridge.surface(level.dimension(), bx, bz, fallback);
                wet = false;
                floor = (float)(y - source.y);
                return y > level.getMinY();
            }
            int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
            if (top < level.getMinY()) return false;
            wet = chunk.getFluidState(cursor.set(bx, top, bz)).is(FluidTags.WATER);
            floor = (float)(top + (wet ? 0.89 : 1) - source.y);
            return true;
        }
    }

    // A thin broken roll of dust traces the foot of the pressure shell.
    // Keep angles fixed for the life of the blast. The slower second row
    // opens out behind the first and merges with the decelerating wake.
    private static void crest(List<Parcel> out, ClientLevel level, Vec3 source, Vec3 eye, long seed,
        float front, float reach, float body, float energy, boolean nuclear, Surface ground, BlastOverlap.Slice slice) {
        float strength = leadingWeight(front, reach, body);
        if (strength < 0.01F) return;
        int count = nuclear ? 352 : 188;
        float step = Mth.TWO_PI / count;
        float phase = unit(seed, 17) * Mth.TWO_PI;
        for (int i = slice.first(); i < count; i += slice.stride()) {
            float a = phase + step * i;
            float wave = 0.5F + 0.26F * Mth.sin(11 * a) + 0.19F * Mth.cos(19 * a + phase);
            for (int row = 0; row < 2; row++) {
                long h = mix(seed ^ (i * 2L + row) * 0xD1B54A32D192ED03L);
                float patch = Mth.lerp(row == 0 ? 0.47F : 0.81F, wave, unit(h, 1));
                float distance = leadingRadius(front, patch, row);
                float theta = a + step * unit(h, 2);
                float x = Mth.cos(theta) * distance, z = Mth.sin(theta) * distance;
                float width = (0.38F + step * distance * (row == 0 ? 1.34F : 0.94F))
                    * (0.56F + 0.86F * unit(h, 3));
                double dx = source.x + x - eye.x, dz = source.z + z - eye.z;
                if (!ground.sample(level, source, x, z, distance)) continue;
                boolean wet = ground.wet;
                float floor = ground.floor;
                double dy = source.y + floor - eye.y;
                float nearby = smoothstep(((float)Math.sqrt(dx * dx + dy * dy + dz * dz) / width - 0.72F) / 2);
                if (nearby < 0.02F) continue;
                // Intersect the expanding sphere with the local ground,
                // keeping patches on a rise behind the actual air wave.
                float clearance = front * front - distance * distance - floor * floor;
                if (clearance <= 0) continue;
                float contact = smoothstep(clearance / (front * width));
                float height = Math.min(width * (0.57F + 0.62F * patch), body * (0.28F + 0.35F * patch));
                float alpha = strength * contact * nearby * (0.32F + 0.66F * wave) * (1 - 0.25F * row);
                float scatter = BlastRadiance.scatter(energy, x, floor, z, body * 3.5F, patch);
                int tone = 147 + (int)(56 * unit(h, 4));
                int rgb = BlastRadiance.warm(tone * 0x010101 + (wet ? 0x000C1B : -0x001124), scatter);
                float roll = row == 0 ? 0.33F : 0.86F * Mth.sin(patch * Mth.PI);
                out.add(new Parcel(x, floor + height * (roll + patch * 0.38F), z, width, height,
                    rgb, BlastRadiance.light(0xB000B0, scatter), alpha, floor, wet ? Material.SPRAY : Material.BANK, 0));
            }
        }
    }

    static List<Parcel> extract(ClientLevel level, Vec3 source, Vec3 eye, long seed,
        double age, boolean nuclear, float scale, float yield, double reach, Vec3 wind, Quaternionf camera,
        BlastOverlap.Slice slice, BlastView view) {
        Vector3f forward = new Vector3f(0, 0, -1).rotate(camera);
        if (wind == null || !wind.isFinite()) wind = Vec3.ZERO;
        double coupling = 0.025 / Math.max(1, wind.horizontalDistance());
        float body = nuclear ? NuclearCloudDynamics.craterRadius(scale) : 2 + 13.5F * scale;
        float energy = BlastRadiance.intensity(age, nuclear);
        float front = (float)(age * SPEED);
        int count = nuclear ? 142 : 114;
        var result = new ArrayList<Parcel>();
        var ground = new Surface();
        if (front > 0 && front < reach) {
            crest(result, level, source, eye, seed, front, (float)reach, body, energy, nuclear, ground, slice);
        }
        // Skip rings where even the nearest patch has yet to start moving.
        double lastRing = Math.min(reach, front / PICKUP_START) / MIN_STOP_FRACTION;
        for (float ring = body * 0.9F; ring < lastRing; ring *= 1.23F) {
            long belt = mix(seed ^ Float.floatToIntBits(ring));
            float phase = unit(belt, 0);
            for (int i = slice.first(); i < count; i += slice.stride()) {
                long h = mix(belt + 0x9E3779B97F4A7C15L * i);
                float patch = unit(h, 1);
                float stop = ring * (MIN_STOP_FRACTION + 0.42F * unit(h, 2));
                if (stop >= reach) continue;
                float gathered = pickup(front, stop, patch);
                if (gathered < 0.012F) continue;
                double elapsed = age - stop / SPEED;
                // Optical depth builds while the dirt is still moving quickly.
                float opacity = gathered * density(elapsed + 13 + 0.47F * stop / SPEED, nuclear, patch)
                    * smoothstep((float)(1 - stop / reach) * 5);
                if (opacity < 0.024F) continue;
                float radius = sweptRadius(front, stop, patch);
                float theta = (phase + (i + 0.9F * unit(h, 3)) / count) * Mth.TWO_PI;
                double returning = nuclear ? age - WarheadVisualMath.nuclearReturnWaveArrivalTicks(stop, yield) : 0;
                // Apply only the inward part here. The forward movement has
                // already been integrated by sweptRadius.
                if (returning > 0) radius += (GroundDustFrontRenderer.drift(elapsed, returning, patch)
                    - GroundDustFrontRenderer.drift(elapsed, 0, patch)) * Math.min(1, stop / 90);
                float x = radius * Mth.cos(theta), z = radius * Mth.sin(theta);
                float swept = smoothstep((front / stop - 0.22F) / 0.98F);
                float suspension = nuclear ? smoothstep(((float)elapsed - 72) / 184)
                    : 0.72F * smoothstep(((float)elapsed - 36) / 76);
                if (suspension > 0) {
                    double drift = suspension * elapsed * coupling * (0.65 + patch);
                    x += (float)(wind.x * drift);
                    z += (float)(wind.z * drift);
                }
                double dx = source.x + x - eye.x, dz = source.z + z - eye.z;
                if (!ground.sample(level, source, x, z, radius)) continue;
                boolean wet = ground.wet;
                float floor = ground.floor;
                // Allow for lifted billows beyond the parent parcel.
                if (!view.visible(x, floor, z, 8 + radius * 0.65F)) continue;
                float behind = front - Mth.sqrt(radius * radius + floor * floor);
                if (behind <= 0) continue;
                opacity *= smoothstep(behind / (2 + 0.07F * radius));
                double dy = source.y + floor - eye.y;
                float distance = (float)Math.sqrt(dx * dx + dy * dy + dz * dz);
                // The fine local spray takes over close to the observer. Do
                // not let a single horizon-scale quad fill the whole display.
                float width = (0.58F + radius * (nuclear ? 0.087F : 0.095F)) * (0.75F + 0.54F * unit(h, 4));
                width *= (0.59F + 0.41F * swept) * (1 + suspension * (0.19F + patch * 0.32F));
                // A grazing card can fill the view even when its centre is
                // several widths away. Fade by angular size, allowing the
                // local wake to take over within a few rows of the camera.
                double depth = dx * forward.x + dy * forward.y + dz * forward.z;
                if (depth < -width) continue;
                float clearance = (float)Math.min(distance, depth + width * 0.25);
                opacity *= smoothstep((clearance - width * 1.15F) / Math.max(8, width * 1.75F));
                if (opacity < 0.025F) continue;
                // Spray settles faster than suspended earth. Spread it thinly
                // over open water and leave shore dust to drift across it.
                float water = wet ? swept : 0;
                if (wet) {
                    opacity *= 0.34F * (1 - smoothstep(((float)elapsed - 12) / (40 + 45 * patch)));
                    if (opacity < 0.012F) continue;
                    width *= 1.15F + 0.34F * water;
                }
                float height = Math.min(width * 0.61F, body * (0.18F + patch * 0.50F))
                    * (0.66F + 0.4F * unit(h, 9)) * (0.49F + 0.51F * swept);
                // Keep the near shore readable. Let uneven banks catch on
                // ridges in the middle distance and show above the treeline.
                float banks = suspension * smoothstep((float)(1.25 - radius / (body * 13)));
                height += banks * body * (0.12F + 0.24F * unit(h, 7));
                opacity *= 1 - 0.47F * suspension * (1 - banks) * smoothstep(radius / (body * 14));
                float lift = height * (0.14F + 0.30F * patch + 0.085F * Mth.sin((float)age * 0.052F + 6 * patch));
                float scatter = BlastRadiance.scatter(energy, x, floor, z, body * (nuclear ? 2.1F : 2.6F), patch) * (1 - 0.32F * swept);
                float billow = smoothstep((patch - 0.35F) / 0.5F) * swept;
                int tone = (int)(95 + 54 * unit(h, 6) + 13 * banks);
                int tint = BlastRadiance.warm(tone * 0x010101 - 0x000914, scatter);
                if (wet) {
                    int spray = BlastRadiance.warm(tone * 0x010101 + 0x000D1C, 0.34F * scatter);
                    tint = BlastRadiance.mix(tint, spray, water);
                }
                // Broad low silt carries smaller, rolling, optically thicker knots.
                // Use the parent's sampled surface and swept position, never query
                // terrain for individual lobes or pre-seed them ahead of the front.
                float extent = smoothstep(1.45F - radius / (body * (nuclear ? 17 : 10)));
                float opacityHere = opacity * billow * (0.38F + extent * 0.62F);
                if (opacityHere > 0.047F && unit(h, 10) < (nuclear ? 0.49F : 0.80F)) {
                    billows(result, h, x, floor, z, width, height, body, (float)elapsed, opacityHere,
                        energy, wet, nuclear, patch);
                }
                // Ground dust scatters light but never burns. Switching
                // to the incandescent material turned individual banks
                // white, then snapped them dark as the flash decayed.
                result.add(new Parcel(x, floor + lift, z, width, height, tint,
                    BlastRadiance.light(0x900070, scatter), opacity * (0.23F + patch * 0.26F), floor,
                    wet ? Material.SPRAY : Material.BANK, 0));
            }
        }
        if (age > 0 && age < (nuclear ? 312 : 116)) {
            ejecta(result, seed, (float)age, body, energy, nuclear, wind,
                BlastEjectionProfile.create(seed, scale, nuclear), slice);
        }
        return result;
    }

    static void billows(List<Parcel> out, long hash, float x, float floor, float z, float width,
                        float height, float body, float age, float opacity, float energy,
                        boolean wet, boolean nuclear, float density) {
        float r = Math.max(0.01F, Mth.sqrt(x*x + z*z));
        float ux = x / r, uz = z / r;
        float rise = 1 - (float)Math.exp(-0.046F * Math.max(0, age + 5));
        float curl = (age + 5) * (0.014F + 0.018F * unit(hash, 11));
        float light = BlastRadiance.scatter(energy, x, floor, z, body * (nuclear ? 2.5F : 3.4F), density);
        float column = (wet ? 0.24F : 0.58F) * body * (0.26F + 0.74F * unit(hash, 12));
        float loft = Math.min(width * (nuclear ? 1.1F : 2.3F), height * 0.64F + column);
        int lobes = 3 + (int)(unit(hash, 13) * 3);
        for (int j = 0; j < lobes; j++) {
            long k = mix(hash + j * 0x7A56AE45L);
            float a = curl + j * 2.39996F;
            float across = width * (unit(k, 14) - 0.5F) * 1.45F;
            float outward = width * (0.31F * Mth.cos(a) + 0.34F * (unit(k, 15) - 0.5F));
            float y = loft * (0.24F + 0.86F * rise) * (0.46F + 0.38F * Mth.sin(a) + 0.39F * unit(k, 16));
            float size = (0.18F + 0.43F * unit(k, 17)) * (width + 0.32F * loft);
            float h = size * ((wet ? 0.29F : 0.44F) + (wet ? 0.38F : 0.70F) * unit(k, 18));
            // The upstream faces catch warm light. The cores stay gray and the
            // cooler, sunlit upper edges and spray keep their own colour.
            float facing = Math.clamp(0.53F - outward / width, 0F, 1F);
            float shade = Math.clamp(0.4F * y / Math.max(0.1F, loft) + 0.55F * unit(k, 19), 0F, 1F);
            float scatter = light * (0.04F + 1.12F * facing * facing) * (0.36F + 0.92F * shade);
            int tint = dustTint(wet, shade, scatter);
            float alpha = opacity * (wet ? 0.92F : 0.62F) * (0.60F + 0.40F * unit(k, 20));
            out.add(new Parcel(x + ux * outward - uz * across, floor + y, z + uz * outward + ux * across,
                size, h, tint, BlastRadiance.light(0xB00080, scatter), Math.min(0.84F, alpha),
                floor, Material.BILLOW, (k & 1) == 0 ? 1 : -1));
        }
    }

    static int dustTint(boolean wet, float shade, float light) {
        int color = wet ? BlastRadiance.mix(0x81939D, 0xF1F6F9, shade)
            : BlastRadiance.mix(0x3B3939, 0xF8F4E9, shade);
        return BlastRadiance.warm(color, (wet ? 0.35F : 1.02F) * light);
    }

    // Integrated exponential drag, normalised to the parcel's final
    // travel. The vertical component loses speed to the same drag, then
    // falls under gravity. Both are evaluated at the render fraction.
    static float travel(float t, float drag) {
        return (float)(Math.expm1(-drag * t) / Math.expm1(-drag));
    }

    static float arc(float t, float drag) {
        float mid = travel(0.5F, drag) - 0.5F;
        return Math.max(0, (travel(t, drag) - t) / mid);
    }

    // Each strand has a repeatable heading and elevation within the
    // fractured sector. Adjacent dust particles follow the same curve.
    record Jet(float angle, float range, float height, float duration,
        float drag, float bend, float thickness, float load) { }

    static Jet jet(long seed, int i, BlastEjectionProfile pattern) {
        long h = mix(seed + 7187L * i);
        float heading = pattern.headingAt(i, unit(h, 1));
        float elevation = (float)pattern.elevation(Mth.cos(heading), Mth.sin(heading));
        elevation = Mth.lerp(0.52F, elevation, unit(h, 3));
        float power = 0.72F + 0.43F * unit(h, 6);
        float reach = (4.75F - 2.98F * elevation + 2.23F * unit(h, 2)) * power;
        float rise = (0.47F + 3.96F * elevation) * power;
        float duration = Math.min(0.98F, 0.21F + 0.36F * Mth.sqrt(rise));
        // Lower strands consist of denser grit. Their tips carry on
        // horizontally as they lose height. Light jets turn up in the wind.
        return new Jet(heading, reach, rise, duration,
            0.69F + 1.34F * elevation + 0.83F * unit(h, 8),
            0.68F * elevation + 0.32F * unit(h, 12),
            0.54F + 0.75F * unit(h, 15), 0.62F + 0.38F * unit(h, 13));
    }

    static float jetLift(float speed, float bend) {
        float tip = speed * speed;
        // With a low bend, the furthest material is already falling
        // below the middle of the stream. Other tips stay aloft longer.
        return 0.08F + 0.92F * Mth.lerp(bend, speed * (2.38F - 1.83F * tip), tip);
    }

    // Resolve each strand of the distant dirt fan over its own flight.
    // Time of flight scales with lift. Short, low strands land first.
    static void ejecta(List<Parcel> out, long seed, float age, float body, float energy,
        boolean nuclear, Vec3 breeze, BlastEjectionProfile pattern) {
        ejecta(out, seed, age, body, energy, nuclear, breeze, pattern, BlastOverlap.Slice.FULL);
    }

    private static void ejecta(List<Parcel> out, long seed, float age, float body, float energy,
        boolean nuclear, Vec3 breeze, BlastEjectionProfile pattern, BlastOverlap.Slice slice) {
        float t = age / (nuclear ? 312 : 116);
        if (t <= 0 || t >= 1) return;
        int fans = pattern.count();
        for (int i = slice.first(); i < fans; i += slice.stride()) {
            long fan = mix(seed + 7187L * i);
            Jet jet = jet(seed, i, pattern);
            float angle = jet.angle;
            float spread = body * jet.range;
            float rise = body * jet.height;
            float launch = (nuclear ? 0.115F : 0.004F) + unit(fan, 5) * (nuclear ? 0.19F : 0.082F);
            float a = (t - launch) / (1 - launch);
            if (a <= 0) continue;
            float wind = unit(fan, 7) - 0.5F;
            float blast = jet.drag;
            float phase = Mth.TWO_PI * unit(fan, 9);
            // Each jet shares a flight path. At any given instant the
            // fast tip is followed by progressively slower, denser grit.
            // Varying every parcel's heading and lifetime independently
            // broke these into isolated dots as soon as they left the core.
            int samples = nuclear ? 52 : 48;
            float fanDuration = jet.duration;
            for (int j = 0; j < samples; j++) {
                long h = mix(fan ^ (j * 5711L));
                float speed = (j + 0.28F * unit(h, 6)) / samples;
                float tail = 1 - speed;
                float delay = tail * (0.09F + tail * 0.06F);
                float lift = jetLift(speed, jet.bend);
                float flight = Math.min(1 - delay, fanDuration * Mth.sqrt(lift));
                float u = (a - delay) / flight;
                if (u <= 0 || u >= 1) continue;
                float drag = blast * (0.76F + 0.46F * tail);
                float swept = travel(u, drag);
                float roll = smoothstep(u / 0.58F);
                float curl = phase + speed * 6 + u * 3;
                float reach = (0.13F + 0.87F * speed) * swept;
                float r = body * 0.57F + reach * spread + body * roll * Mth.cos(curl) * 0.085F;
                float theta = angle + wind * speed * speed * 0.28F
                    + roll * 0.06F * Mth.sin(curl) + (unit(h, 4) - 0.5F) * (0.023F + 0.075F * roll);
                float y = rise * lift * arc(u, drag) * (0.99F + 0.02F * unit(h, 8));
                float drift = (u + (float)Math.expm1(-drag * u) / drag)
                    * flight * (nuclear ? 14 : 5);
                float x = Mth.cos(theta) * r + (float)breeze.x * drift;
                float z = Mth.sin(theta) * r + (float)breeze.z * drift;
                float alpha = smoothstep(u / 0.058F) * (1 - 0.24F * swept)
                    * smoothstep((1 - u) / 0.28F);
                float size = body * jet.thickness * (0.066F + 0.22F * swept)
                    * (0.52F + 0.79F * tail) * (0.88F + 0.36F * unit(h, 7));
                float light = BlastRadiance.scatter(energy, x, y, z, body * 1.8F, unit(h, 2));
                int tone = (int)(83 + 40 * unit(h, 9) + 52 * unit(fan, 11) + 24 * speed);
                int rgb = BlastRadiance.warm(tone * 0x010101 - 0x000E22, light * 0.77F);
                if (alpha > 0.018F) out.add(new Parcel(x, y, z, size, Math.min(size, y + 0.25F * size), rgb,
                    BlastRadiance.light(0xB00090, light), alpha * jet.load, 0, Material.DIRT, 0));
            }

            // Chunk silhouettes outrun the dust and fall through it. Their
            // rotation and projected area change independently of the plume.
            for (int j = 0; j < (nuclear ? 24 : 12); j++) {
                long h = mix(fan + j * 12917L);
                float start = unit(h, 0) * 0.13F;
                float duration = Math.min(1 - start, fanDuration * (0.48F + 0.51F * unit(h, 4)));
                float time = (a - start) / duration;
                if (time <= 0 || time >= 1) continue;
                float mass = unit(h, 8);
                float drag = 0.73F + (1 - mass) * 2.35F;
                float speed = 0.59F + unit(h, 3) * 0.91F;
                float r = 0.76F * body + travel(time, drag) * spread * speed;
                float theta = angle + (unit(h, 1) - 0.5F) * 0.78F
                    + wind * time * time * (1 - mass) * 0.23F;
                float y = arc(time, drag) * rise * (0.42F + unit(h, 2) * 0.86F);
                float spin = unit(h, 6) * Mth.TWO_PI + (unit(h, 7) - 0.5F)
                    * (float)(25 * -Math.expm1(-2.8F * time) + 12 * time);
                float size = body * (0.022F + 0.045F * mass);
                float alpha = smoothstep(time / 0.05F) * smoothstep((1 - time) / 0.065F);
                boolean ember = unit(h, 9) < 0.10F;
                int tint = ember ? BlastRadiance.fire(0.48F + energy * 0.39F) : 0x342923;
                out.add(new Parcel(Mth.cos(theta) * r, y, Mth.sin(theta) * r, size,
                    size * (0.36F + 0.50F * Math.abs(Mth.sin(spin))), tint,
                    ember ? 0xF000F0 : 0x700040, alpha, 0, Material.FRAGMENT, spin));
            }
        }
    }

    // Project an ellipsoid elongated along the tangent of the wave. Keep one
    // edge horizontal so we can fit the whole soft mask above the terrain.
    // Looking straight down reveals short arcs instead of circular billboards.
    static void projectBank(Parcel p, Vector3f horizontal, Vector3f sky, Vector3f normal,
        Vector3f across, Vector3f vertical) {
        float r = Math.max(0.001F, Mth.sqrt(p.x * p.x + p.z * p.z));
        float tx = (p.x * horizontal.z - p.z * horizontal.x) / r;
        float ty = (p.x * sky.z - p.z * sky.x) / r;
        float radial = p.material == Material.BILLOW ? 0.84F : p.material == Material.SPRAY ? 0.54F : 0.43F;
        float radial2 = radial * radial;
        float excess = 1 - radial2;
        float rise = sky.y * p.height / p.width;
        float sy = Mth.sqrt(Math.max(0.0001F, radial2 * normal.y * normal.y + excess * ty * ty + rise * rise));
        float shear = excess * tx * ty / sy;
        float sx = Mth.sqrt(Math.max(0.0001F, radial2 + excess * tx * tx - shear * shear));
        across.set(horizontal).mul(sx);
        vertical.set(sky).mul(sy).fma(shear, horizontal);
    }

    static void render(PoseStack.Pose pose, VertexConsumer buffer, List<Parcel> parcels, Quaternionf camera, BlastView view) {
        Vector3f right = new Vector3f(1, 0, 0).rotate(camera);
        Vector3f up = new Vector3f(0, 1, 0).rotate(camera);
        Vector3f normal = new Vector3f(0, 0, 1).rotate(camera);
        Vector3f axis = new Vector3f(), side = new Vector3f();
        Vector3f horizontal = new Vector3f(normal.z, 0, -normal.x);
        if (horizontal.lengthSquared() < 1e-6F) horizontal.set(right.x, 0, right.z);
        horizontal.normalize();
        Vector3f sky = normal.cross(horizontal, new Vector3f());
        for (Parcel p : parcels) {
            if (!view.visible(p.x, p.y, p.z, 1.5F * Math.max(p.width, p.height))) continue;
            float height = Mth.lerp(Math.abs(normal.y), p.height, p.width);
            Vector3f across = right, vertical = up;
            if (p.material == Material.BANK || p.material == Material.SPRAY || p.material == Material.BILLOW) {
                projectBank(p, horizontal, sky, normal, axis, side);
                height = p.width;
                across = axis;
                vertical = side;
            } else if (p.roll != 0) {
                axis.set(right).mul(Mth.cos(p.roll)).fma(Mth.sin(p.roll), up);
                side.set(up).mul(Mth.cos(p.roll)).fma(-Mth.sin(p.roll), right);
                across = axis;
                vertical = side;
            }
            // Refit the full soft mask above the surface. Cropping the UV
            // cut through its opaque core and left straight lines on water.
            float low = Math.max(-height, (p.bottom - p.y) / Math.max(0.001F, vertical.y));
            vertex(pose, buffer, p, across, vertical, normal, -p.width, low, 0, 1);
            vertex(pose, buffer, p, across, vertical, normal,  p.width, low, 1, 1);
            vertex(pose, buffer, p, across, vertical, normal,  p.width, height, 1, 0);
            vertex(pose, buffer, p, across, vertical, normal, -p.width, height, 0, 0);
        }
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, Parcel p,
        Vector3f right, Vector3f up, Vector3f normal, float dx, float dy, float u, float v) {
        if (p.material == Material.BILLOW && p.roll < 0) u = 1 - u;
        buffer.addVertex(pose, p.x + right.x * dx + up.x * dy, p.y + right.y * dx + up.y * dy,
                p.z + right.z * dx + up.z * dy)
            .setColor(p.rgb >> 16, p.rgb >> 8 & 255, p.rgb & 255, (int)(p.opacity * 255))
            .setUv(WarheadRenderPipelines.blastU(u, p.material.tag), v)
            .setOverlay(0x000A0000).setLight(p.light).setNormal(pose, normal.x, normal.y, normal.z);
    }
}
