package com.andye.warmod.warhead.client;

import com.andye.warmod.WarMod;
import com.andye.warmod.warhead.WarheadPreparedCommitManager;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.SectionPos;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

/** Voxy normally observes client chunks. In single player, feed it the relit
 * blast edits outside tracking range too. Never request chunks or send packets. */
public final class VoxyBlastBridge {
    private VoxyBlastBridge() { }

    // Store only a surface sample, never a chunk reference. The map belongs
    // to the current world/engine pair and is discarded with that target.
    private record Target(MinecraftServer server, ResourceKey<Level> dimension, Object engine,
        ConcurrentHashMap<Long, Integer> heights) { }

    public static int surface(ResourceKey<Level> dimension, int x, int z, int fallback) {
        Target active = target;
        if (active == null || active.dimension != dimension) return fallback;
        Integer height = active.heights.get(key(x >> 4, z >> 4));
        return height == null ? fallback : height;
    }

    private static long key(int cx, int cz) {
        return ((long)cx << 32) | (cz & 0xffffffffL);
    }
    private static volatile Target target;
    private static volatile boolean disabled;
    private static Method ingest;
    private static Method clientIngest;
    private static final boolean DISABLE_BRIDGE = Boolean.getBoolean("war_mod.disableVoxyBridge");
    private static final boolean NATIVE_PER_BLOCK = Boolean.getBoolean("war_mod.voxyPerBlock");
    private static long submitted;

    public static void register() {
        if (!FabricLoader.getInstance().isModLoaded("voxy")) return;
        try {
            Class<?> world = Class.forName("me.cortex.voxy.common.world.WorldEngine");
            Method lookup = Class.forName("me.cortex.voxy.commonImpl.WorldIdentifier")
                .getMethod("ofEngineNullable", Level.class);
            ingest = Class.forName("me.cortex.voxy.common.world.service.VoxelIngestService")
                .getMethod("rawIngest", world, LevelChunkSection.class, int.class, int.class,
                    int.class, DataLayer.class, DataLayer.class);
            try {
                clientIngest = ingest.getDeclaringClass().getMethod("rawIngest",
                    Class.forName("me.cortex.voxy.commonImpl.WorldIdentifier"), LevelChunkSection.class,
                    int.class, int.class, int.class, DataLayer.class, DataLayer.class);
            } catch (NoSuchMethodException unavailable) {
                WarMod.LOGGER.info("Using native per-block Voxy updates");
            }
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (disabled) return;
                MinecraftServer server = client.getSingleplayerServer();
                if (server == null || client.level == null) {
                    target = null;
                    return;
                }
                try {
                    Object engine = lookup.invoke(null, client.level);
                    Target old = target;
                    if (engine == null) target = null;
                    else if (old == null || old.engine != engine || old.server != server
                        || old.dimension != client.level.dimension())
                        target = new Target(server, client.level.dimension(), engine, new ConcurrentHashMap<>());
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    disable(failure);
                }
            });
            WarheadPreparedCommitManager.setTerrainListener(VoxyBlastBridge::relit);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            disable(failure);
        }
    }

    private static void relit(ServerLevel level, LevelChunk chunk, Set<Integer> sections, boolean biomeChanged) {
        Target active = target;
        if (active == null || level.getServer() != active.server || level.dimension() != active.dimension) return;
        try {
            if (active.heights.size() >= 16_384) active.heights.clear();
            active.heights.put(key(chunk.getPos().x(), chunk.getPos().z()),
                chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 8, 8) + 1);
            if (DISABLE_BRIDGE) return;
            for (int y : sections) submit(active.engine, level, chunk, y);
            if (biomeChanged) {
                int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, 8, 8) >> 4;
                if (!sections.contains(surface)) submit(active.engine, level, chunk, surface);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            disable(failure);
        }
    }

    private static void submit(Object engine, ServerLevel level, LevelChunk chunk, int y)
        throws ReflectiveOperationException {
        int index = level.getSectionIndexFromSectionY(y);
        if (index < 0 || index >= chunk.getSectionsCount()) return;
        var pos = SectionPos.of(chunk.getPos(), y);
        var light = level.getChunkSource().getLightEngine();
        DataLayer block = light.getLayerListener(LightLayer.BLOCK).getDataLayerData(pos);
        DataLayer sky = light.getLayerListener(LightLayer.SKY).getDataLayerData(pos);
        // Voxy queues conversion on its own workers. Snapshot on the server thread.
        if (Boolean.TRUE.equals(ingest.invoke(null, engine, chunk.getSection(index).copy(),
            pos.x(), y, pos.z(), block == null ? null : block.copy(), sky == null ? null : sky.copy()))) {
            if (++submitted == 1) WarMod.LOGGER.info("Voxy accepted a relit blast section at {}", pos);
        }
    }

    public static boolean canBatchClient() {
        return !NATIVE_PER_BLOCK && clientIngest != null && !disabled;
    }

    static boolean publishClientSection(ClientLevel level, Object world, SectionPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
        int index = level.getSectionIndexFromSectionY(pos.y());
        if (chunk == null || index < 0 || index >= chunk.getSectionsCount() || clientIngest == null) return false;
        try {
            var light = level.getLightEngine();
            var block = light.getLayerListener(LightLayer.BLOCK).getDataLayerData(pos);
            var sky = light.getLayerListener(LightLayer.SKY).getDataLayerData(pos);
            return Boolean.TRUE.equals(clientIngest.invoke(null, world, chunk.getSection(index).copy(),
                pos.x(), pos.y(), pos.z(), block == null ? null : block.copy(), sky == null ? null : sky.copy()));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            clientIngest = null;
            WarMod.LOGGER.warn("Falling back to native Voxy block updates", failure);
            return false;
        }
    }

    private static void disable(Throwable failure) {
        disabled = true;
        target = null;
        WarheadPreparedCommitManager.setTerrainListener(null);
        WarMod.LOGGER.warn("Optional Voxy blast updates unavailable", failure);
    }
}
