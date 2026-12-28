package com.andye.warmod.fire.client;

import com.andye.warmod.fire.FirePhase;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Stable, coarse emitters: terrain lighting never follows individual particles. */
public final class FireLightClusters {
    public static final int MAX_SOURCES = 16;
    public static final int GROUP_SIZE = 8;
    public static final double MAX_DISTANCE = 64;
    public record Candidate(BlockPos position, int emission) { }
    public record Source(long group, BlockPos position, int emission) { }

    private FireLightClusters() { }

    public static int emission(float heat, float intensity, float weight, FirePhase phase) {
        if (!Float.isFinite(heat + intensity + weight) || heat < 0.12F
            || intensity < 0.06F || weight < 0.2F || phase == FirePhase.SMOLDERING) return 0;
        // Quantized combustion strength avoids chasing per-particle flicker with
        // terrain mesh rebuilds, while both heat and intensity affect brightness.
        float strength = Math.min(1, heat) * (0.4F + 0.6F * Math.min(1, intensity));
        int light = strength < 0.18F ? 6 : strength < 0.32F ? 9
            : strength < 0.52F ? 12 : strength < 0.72F ? 14 : 15;
        return phase == FirePhase.DECAYING ? Math.min(10, light)
            : phase == FirePhase.IGNITION ? Math.min(12, light) : light;
    }

    public static long group(BlockPos position) {
        return BlockPos.asLong(Math.floorDiv(position.getX(), GROUP_SIZE),
            Math.floorDiv(position.getY(), GROUP_SIZE), Math.floorDiv(position.getZ(), GROUP_SIZE));
    }

    public static List<Source> select(List<Candidate> candidates, List<Source> previous, Vec3 camera) {
        Map<Long, Candidate> groups = new HashMap<>();
        Map<Long, Source> existing = new HashMap<>();
        for (Source source : previous) existing.put(source.group(), source);
        for (Candidate candidate : candidates) {
            if (candidate.emission() <= 0 || distance(candidate.position(), camera) > MAX_DISTANCE * MAX_DISTANCE) continue;
            long key = group(candidate.position());
            Candidate old = groups.get(key);
            if (old == null || candidate.emission() > old.emission()
                || candidate.emission() == old.emission()
                    && candidate.position().asLong() < old.position().asLong()) groups.put(key, candidate);
        }
        ArrayList<Source> result = new ArrayList<>(groups.size());
        groups.forEach((key, candidate) -> {
            Source old = existing.get(key);
            result.add(new Source(key, old == null ? candidate.position() : old.position(), candidate.emission()));
        });
        // Hysteresis keeps equally close groups from trading places as the player moves.
        result.sort(Comparator.comparingDouble((Source source) -> distance(source.position(), camera)
            * (existing.containsKey(source.group()) ? 0.72 : 1.0)).thenComparingLong(Source::group));
        return List.copyOf(result.subList(0, Math.min(MAX_SOURCES, result.size())));
    }

    private static double distance(BlockPos position, Vec3 camera) {
        double x = position.getX() + 0.5 - camera.x, y = position.getY() + 0.5 - camera.y,
            z = position.getZ() + 0.5 - camera.z;
        return x * x + y * y + z * z;
    }

    public static float glow(Source source, double x, double y, double z) {
        double distance = Math.abs(x - source.position().getX() - 0.5)
            + Math.abs(y - source.position().getY() - 0.5)
            + Math.abs(z - source.position().getZ() - 0.5);
        float falloff = (float)Math.max(0, 1 - distance / source.emission());
        return falloff * falloff;
    }
}
