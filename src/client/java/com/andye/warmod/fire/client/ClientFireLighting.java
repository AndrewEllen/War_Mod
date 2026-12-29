package com.andye.warmod.fire.client;

import com.andye.warmod.fire.client.FireLightClusters.Candidate;
import com.andye.warmod.fire.client.FireLightClusters.Source;
import com.andye.warmod.particle.SortedParticleQuads;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

/** Client-only vanilla block light, capped and updated only when coarse sources change. */
public final class ClientFireLighting {
    public static final int MAX_CHANGES_PER_TICK = 4;
    private static final int SELECTION_INTERVAL = 10;
    private static ClientLevel activeLevel;
    private static volatile List<Source> sources = List.of();
    private static Long2IntOpenHashMap emissions = new Long2IntOpenHashMap();
    private static final Map<Long, Integer> pending = new LinkedHashMap<>();
    private static boolean enabled = true;
    private static int ticks, candidateCount, changes;
    private static long totalChanges;
    private static double selectionMillis;

    private ClientFireLighting() { }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(ClientFireLighting::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> clear());
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear());
    }

    public static void enabled(boolean value) { enabled = value; ticks = 0; }
    public static boolean enabled() { return enabled; }

    private static void clear() {
        activeLevel = null; sources = List.of(); emissions = new Long2IntOpenHashMap();
        pending.clear(); ticks = candidateCount = changes = 0;
        totalChanges = 0; selectionMillis = 0;
    }

    private static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null) { if (activeLevel != null) clear(); return; }
        if (activeLevel != level) { clear(); activeLevel = level; }
        if (ticks++ % SELECTION_INTERVAL == 0) select(level, client);
        changes = 0;
        var iterator = pending.entrySet().iterator();
        while (iterator.hasNext() && changes < MAX_CHANGES_PER_TICK) {
            var change = iterator.next();
            long node = change.getKey(); int emission = change.getValue();
            if (emission == 0) emissions.remove(node); else emissions.put(node, emission);
            level.getChunkSource().getLightEngine().getLayerListener(LightLayer.BLOCK)
                .checkBlock(BlockPos.of(node));
            iterator.remove(); changes++; totalChanges++;
        }
    }

    private static void select(ClientLevel level, Minecraft client) {
        long started = System.nanoTime();
        Vec3 camera = client.gameRenderer.mainCamera().position();
        List<Candidate> candidates = new ArrayList<>();
        if (enabled) for (var visual : ClientFireVisualManager.INSTANCE.snapshot(level)) {
            var cell = visual.cell();
            int emission = FireLightClusters.emission(cell.maximumHeat(), cell.averageIntensity(),
                visual.transitionWeight(), cell.phase());
            if (emission == 0 || cell.centroid().distanceToSqr(camera) > 64 * 64) continue;
            Vec3 normal = Vec3.atLowerCornerOf(cell.dominantFace().getUnitVec3i());
            BlockPos position = BlockPos.containing(cell.centroid().add(normal.scale(0.25)));
            if (!level.hasChunkAt(position)) continue;
            if (level.getBlockState(position).isSolidRender()) position = position.relative(cell.dominantFace());
            if (level.getBlockState(position).isSolidRender()) continue;
            candidates.add(new Candidate(position.immutable(), emission));
        }
        candidateCount = candidates.size();
        List<Source> eligible = sources.stream()
            .filter(source -> level.hasChunkAt(source.position())
                && !level.getBlockState(source.position()).isSolidRender()).toList();
        List<Source> next = FireLightClusters.select(candidates, eligible, camera);
        Long2IntOpenHashMap desired = new Long2IntOpenHashMap();
        for (Source source : next) desired.put(source.position().asLong(), source.emission());
        pending.clear();
        // Remove obsolete lights before adding replacements, preserving the hard cap.
        for (var entry : emissions.long2IntEntrySet())
            if (!desired.containsKey(entry.getLongKey())) pending.put(entry.getLongKey(), 0);
        var blockLight = level.getChunkSource().getLightEngine().getLayerListener(LightLayer.BLOCK);
        for (var entry : desired.long2IntEntrySet()) {
            long node = entry.getLongKey(); int emission = entry.getIntValue();
            // Repair a server light packet overwrite without blindly relighting stable terrain.
            if (emissions.get(node) != emission || blockLight.getLightValue(BlockPos.of(node)) < emission)
                pending.put(node, emission);
        }
        sources = next;
        selectionMillis = (System.nanoTime() - started) / 1_000_000.0;
    }

    /** Called only by the client block-light engine; integrated-server lighting stays native. */
    public static int emission(ClientLevel level, long node) {
        if (level != activeLevel) return 0;
        int emission = emissions.get(node);
        return emission > 0 && level.getChunkSource().getLightEngine()
            .lightOnInColumn(SectionPos.getZeroNode(SectionPos.blockToSection(node))) ? emission : 0;
    }

    /** Immutable, already clustered emitters. Do not rescan burning blocks per frame. */
    public static List<Source> heatSources(ClientLevel level) {
        return enabled && activeLevel == level ? sources : List.of();
    }

    public static Stats stats() {
        return new Stats(enabled, emissions.size(), candidateCount, changes, totalChanges, selectionMillis);
    }
    public record Stats(boolean enabled, int sources, int candidates, int changedThisTick,
        long totalChanges, double selectionMillis) { }

    public static SortedParticleQuads.Lighting particleLighting(Vec3 camera) {
        return activeLevel == null || !enabled || sources.isEmpty() ? null
            : new SmokeLighting(activeLevel, sources, camera);
    }

    private static final class SmokeLighting implements SortedParticleQuads.Lighting {
        private final ClientLevel level;
        private final List<Source> lights;
        private final Vec3 camera;
        private final Long2IntOpenHashMap cached = new Long2IntOpenHashMap();
        private final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        private final double minX, maxX, minY, maxY, minZ, maxZ;
        private final float flicker;

        SmokeLighting(ClientLevel level, List<Source> lights, Vec3 camera) {
            this.level = level; this.lights = lights; this.camera = camera;
            double x0 = Double.POSITIVE_INFINITY, y0 = x0, z0 = x0;
            double x1 = Double.NEGATIVE_INFINITY, y1 = x1, z1 = x1;
            for (Source source : lights) {
                var p = source.position(); int radius = source.emission();
                x0 = Math.min(x0, p.getX() - radius); x1 = Math.max(x1, p.getX() + radius + 1);
                y0 = Math.min(y0, p.getY() - radius); y1 = Math.max(y1, p.getY() + radius + 1);
                z0 = Math.min(z0, p.getZ() - radius); z1 = Math.max(z1, p.getZ() + radius + 1);
            }
            minX = x0; maxX = x1; minY = y0; maxY = y1; minZ = z0; maxZ = z1;
            cached.defaultReturnValue(-1);
            flicker = (float)(0.93 + 0.07 * Math.sin(level.getGameTime() * 0.23));
        }
        @Override public float glow(float x, float y, float z, float material) {
            if (material != 0 && material != 4) return 0;
            double wx = x + camera.x, wy = y + camera.y, wz = z + camera.z;
            if (wx < minX || wx > maxX || wy < minY || wy > maxY || wz < minZ || wz > maxZ) return 0;
            float glow = 0;
            for (Source source : lights) glow = Math.max(glow, FireLightClusters.glow(source, wx, wy, wz));
            if (glow < 0.003F) return 0;
            position.set(wx, wy, wz);
            long key = position.asLong(); int brightness = cached.get(key);
            if (brightness < 0) {
                brightness = level.getChunkSource().getLightEngine().getLayerListener(LightLayer.BLOCK)
                    .getLightValue(position);
                if (cached.size() < 2048) cached.put(key, brightness);
            }
            return Math.min(glow, brightness / 15.0F) * flicker;
        }
        @Override public int shade(int color, float glow) {
            return warmColor(color, glow);
        }
    }

    public static int warmColor(int color, float glow) {
        if (glow <= 0) return color;
        int red = Math.min(255, (color >>> 16 & 255) + (int)(glow * 166));
        int green = Math.min(255, (color >>> 8 & 255) + (int)(glow * 78));
        int blue = Math.min(255, (color & 255) + (int)(glow * 14));
        return color & 0xFF000000 | red << 16 | green << 8 | blue;
    }
}
