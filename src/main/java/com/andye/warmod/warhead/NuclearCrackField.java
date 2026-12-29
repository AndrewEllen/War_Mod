package com.andye.warmod.warhead;

import net.minecraft.util.Mth;

/** Seeded radial cracks. Geometry is independent of the sampled position. */
final class NuclearCrackField {
    private static final long FIELD_SALT = 0x4E55434C45415243L;
    private static final long GOLDEN_GAMMA = 0x9E3779B97F4A7C15L;

    private NuclearCrackField() { }

    static boolean contains(final long visualSeed, final double centerX,
        final double centerZ, final double sampleX, final double sampleZ,
        final double maximumRadius) {
        if (!(maximumRadius > 0.0) || !Double.isFinite(maximumRadius)) return false;
        double dx = sampleX - centerX;
        double dz = sampleZ - centerZ;
        double radial = Math.hypot(dx, dz);
        if (radial > maximumRadius) return false;
        /* Every arm shares this small core, so rasterisation cannot leave the
           visually conspicuous empty ring that the old polar predicate made. */
        if (radial <= 1.75) return true;

        return CACHE.get().get(visualSeed, maximumRadius).contains(dx, dz);
    }

    // Each compiler worker normally alternates between the shell and custom
    // fire radii. Bound retention independently of flight and world lifetime.
    private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);

    private static final class Cache {
        private final Field[] recent = new Field[4];
        private int next;

        Field get(long seed, double radius) {
            for (Field field : recent)
                if (field != null && field.seed == seed && field.radius == radius) return field;
            Field field = new Field(seed, radius);
            recent[next] = field;
            next = (next + 1) % recent.length;
            return field;
        }
    }

    private static final class Field {
        final long seed;
        final double radius;
        final Branch[] branches;

        Field(long seed, double radius) {
            this.seed = seed;
            this.radius = radius;
            long fieldSeed = mix(seed ^ FIELD_SALT);
            int count = 5 + (int) Math.floor(unit(fieldSeed) * 4.0);
            double rotation = unit(fieldSeed ^ 0x524F544154494F4EL) * Mth.TWO_PI;
            double spacing = Mth.TWO_PI / count; // Keep the original float division.
            double step = Mth.clamp(radius / 11.0, 4.0, 9.0);
            branches = new Branch[count];
            for (int i = 0; i < count; i++) {
                long arm = mix(fieldSeed + i * GOLDEN_GAMMA);
                double angle = rotation + i * spacing
                    + signed(arm ^ 0x414E474C455F4A47L) * spacing * 0.19;
                branches[i] = new Branch(arm, angle, radius, step, (i & 1) == 0);
            }
        }

        boolean contains(double dx, double dz) {
            for (var branch : branches) {
                double forward = dx * branch.cos + dz * branch.sin;
                if (forward < -0.75 || forward > radius + 0.75) continue;
                double sideways = -dx * branch.sin + dz * branch.cos;
                if (branch.contains(forward, sideways)) return true;
            }
            return false;
        }
    }

    private static final class Branch {
        final long seed;
        final double cos, sin, forkStart, atFork, forkSign;
        final Curve main, fork;

        Branch(long seed, double angle, double radius, double step, boolean split) {
            this.seed = seed;
            cos = Math.cos(angle);
            sin = Math.sin(angle);
            main = new Curve(seed, radius, step);
            forkStart = radius * (0.38 + unit(seed ^ 0x464F524B5F41544CL) * 0.14);
            forkSign = unit(seed ^ 0x464F524B5F534947L) < 0.5 ? -1.0 : 1.0;
            fork = split ? new Curve(seed ^ 0x464F524B5F4A4147L,
                Math.max(step, radius - forkStart), step) : null;
            atFork = split ? main.at(forkStart) : 0;
        }

        boolean contains(double forward, double sideways) {
            double width = 0.62 + unit(seed ^ ((long) Math.floor(
                Math.max(0.0, forward) / main.step) * GOLDEN_GAMMA)) * 0.32;
            if (Math.abs(sideways - main.at(forward)) <= width) return true;
            if (fork == null || forward < forkStart) return false;
            double distance = forward - forkStart;
            // Node zero always starts at the parent.
            double expected = atFork + forkSign * distance * 0.20 + fork.at(distance) * 0.62;
            return Math.abs(sideways - expected) <= width * 0.82;
        }
    }

    private static final class Curve {
        final long seed;
        final double radius, step;
        final double[] offsets;

        Curve(long seed, double radius, double step) {
            this.seed = seed;
            this.radius = radius;
            this.step = step;
            offsets = new double[2 + (int) Math.min(64, radius / step)];
            for (int i = 1; i < offsets.length; i++)
                offsets[i] = controlOffset(seed, i, step, radius);
        }

        double at(double forward) {
            double node = Mth.clamp(forward, 0.0, radius) / step;
            int i = (int) Math.floor(node);
            if (i >= offsets.length - 1) // Nonstandard radii cannot expand the cache unboundedly.
                return Mth.lerp(node - i, controlOffset(seed, i, step, radius),
                    controlOffset(seed, i + 1, step, radius));
            return Mth.lerp(node - i, offsets[i], offsets[i + 1]);
        }
    }

    private static double controlOffset(final long seed, final int node,
        final double nodeStep, final double maximumRadius) {
        if (node <= 0) return 0.0;
        double progress = Mth.clamp(node * nodeStep / maximumRadius, 0.0, 1.0);
        double amplitude = 0.85 + progress * Math.min(4.8, maximumRadius * 0.075);
        return signed(seed + node * GOLDEN_GAMMA) * amplitude;
    }

    private static double signed(final long value) { return unit(value) * 2.0 - 1.0; }
    private static double unit(final long value) { return (mix(value) >>> 11) * 0x1.0p-53; }

    private static long mix(long value) {
        value ^= value >>> 30;
        value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27;
        value *= 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }
}
