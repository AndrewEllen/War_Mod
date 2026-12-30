package com.andye.warmod.warhead.client;

import com.andye.warmod.WarMod;
import com.andye.warmod.scheduler.WarModServerWorkScheduler;
import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.warhead.WarheadPreparedCommitManager;
import com.andye.warmod.warhead.network.ClientboundWarheadImpactPayload;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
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

    // Each side owns its own queue. The client never touches a live server chunk.
    private record Copy(LevelChunkSection section, DataLayer block, DataLayer sky) { }
    private static final boolean STATS = Boolean.getBoolean("war_mod.terrainStats");
    private static final int DRAIN = Math.clamp(Integer.getInteger("war_mod.voxySectionsPerTick", 96), 1, 256);
    private static final long SLICE_NS = 1_500_000L;
    private record Target(MinecraftServer server, ResourceKey<Level> dimension, Object engine,
        ConcurrentHashMap<Long, Integer> heights, Set<Long> covered,
        DeferredBlastSections<Copy> queue) { }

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
    private static Method serviceOf, taskCount, enabled;
    private static java.lang.reflect.Field instance;
    private static ClientQueue remote;
    private static long mergedUploads;

    private static final class ClientQueue {
        final ClientLevel level;
        final Object engine;
        final Map<UUID, Region> regions = new HashMap<>();
        final DeferredBlastSections<Copy> queue = new DeferredBlastSections<>();
        ClientQueue(ClientLevel level, Object engine) { this.level = level; this.engine = engine; }
    }

    private record Region(double x, double z, long expires) {
        boolean contains(long key) {
            double dx = SectionPos.x(key) * 16.0 + 8 - x;
            double dz = SectionPos.z(key) * 16.0 + 8 - z;
            return dx * dx + dz * dz <= 448.0 * 448;
        }
    }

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
            try {
                instance = world.getField("instanceIn");
                serviceOf = instance.getType().getMethod("getIngestService");
                enabled = instance.getType().getMethod("isIngestEnabled", lookup.getDeclaringClass());
                taskCount = serviceOf.getReturnType().getMethod("getTaskCount");
            } catch (ReflectiveOperationException missingCounters) {
                // A different Voxy build may expose only rawIngest.
                instance = null;
            }
            ServerTickEvents.END_LEVEL_TICK.register(VoxyBlastBridge::recover);
            ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
                Target active = owner(level);
                if (active != null) save(level, chunk, active.queue);
            });
            ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
                if (remote != null && remote.level == level) save(level, chunk, remote.queue);
            });
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (disabled) return;
                try {
                    MinecraftServer server = client.getSingleplayerServer();
                    ClientLevel level = client.level;
                    Object engine = level == null ? null : lookup.invoke(null, level);
                    if (engine == null) {
                        target = null;
                        remote = null;
                        return;
                    }
                    Target old = target;
                    if (server == null) target = null;
                    else if (old == null || old.engine != engine || old.server != server
                        || old.dimension != level.dimension())
                        target = new Target(server, level.dimension(), engine, new ConcurrentHashMap<>(),
                            ConcurrentHashMap.newKeySet(), new DeferredBlastSections<>());
                    if (remote == null || remote.level != level || remote.engine != engine)
                        remote = new ClientQueue(level, engine);
                    ClientQueue local = remote;
                    long tick = level.getGameTime();
                    local.regions.values().removeIf(region -> region.expires < tick);
                    if (local.queue.size() > 0) drain(level, engine, local.queue, 12, key -> {
                        for (Region region : local.regions.values()) if (region.contains(key)) return true;
                        return false;
                    });
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    disable(failure);
                }
            });
            WarheadPreparedCommitManager.setTerrainListener(new WarheadPreparedCommitManager.TerrainListener() {
                @Override public void relit(ServerLevel level, LevelChunk chunk, Set<Integer> sections,
                                            boolean biomeChanged) {
                    VoxyBlastBridge.relit(level, chunk, sections, biomeChanged);
                }

                @Override public void releasing(ServerLevel level, long packed) {
                    // FULL access can lapse long before an unload event (e.g. a
                    // neighbouring ticket keeps the chunk at a lower status).
                    Target active = owner(level);
                    if (active == null || active.queue.size() == 0) return;
                    LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(packed), ChunkPos.getZ(packed));
                    if (chunk != null) save(level, chunk, active.queue);
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            disable(failure);
        }
    }

    private static Target owner(ServerLevel level) {
        Target active = target;
        return active != null && active.server == level.getServer()
            && active.dimension == level.dimension() ? active : null;
    }

    private static void relit(ServerLevel level, LevelChunk chunk, Set<Integer> sections, boolean biomeChanged) {
        Target active = owner(level);
        if (active == null) return;
        if (active.heights.size() >= 16_384) active.heights.clear();
        active.heights.put(key(chunk.getPos().x(), chunk.getPos().z()),
            chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 8, 8) + 1);
        if (DISABLE_BRIDGE || !accepting(active.engine)) return;
        for (int y : sections) mark(active, level, chunk, y);
        if (biomeChanged) {
            int surface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, 8, 8) >> 4;
            if (!sections.contains(surface)) mark(active, level, chunk, surface);
        }
    }

    private static void mark(Target active, ServerLevel level, LevelChunk chunk, int y) {
        if (level.getSectionIndexFromSectionY(y) < 0
            || level.getSectionIndexFromSectionY(y) >= chunk.getSectionsCount()) return;
        long key = SectionPos.asLong(chunk.getPos().x(), y, chunk.getPos().z());
        active.queue.mark(key, level.getGameTime());
        active.covered.add(key);
    }

    private static void save(Level level, LevelChunk chunk, DeferredBlastSections<Copy> queue) {
        if (queue.size() == 0) return;
        for (int i = 0; i < chunk.getSectionsCount(); i++) {
            long key = SectionPos.asLong(chunk.getPos().x(), level.getSectionYFromSectionIndex(i), chunk.getPos().z());
            queue.beforeUnload(key, p -> copy(level, chunk, p));
        }
    }

    private static Copy copy(Level level, LevelChunk chunk, long key) {
        if (chunk == null) return null;
        SectionPos pos = SectionPos.of(key);
        int i = level.getSectionIndexFromSectionY(pos.y());
        if (i < 0 || i >= chunk.getSectionsCount()) return null;
        var light = level.getLightEngine();
        var block = light.getLayerListener(LightLayer.BLOCK).getDataLayerData(pos);
        var sky = light.getLayerListener(LightLayer.SKY).getDataLayerData(pos);
        return new Copy(chunk.getSection(i).copy(), block == null ? null : block.copy(),
            sky == null ? null : sky.copy());
    }

    private static void recover(ServerLevel level) {
        Target active = owner(level);
        if (active == null || active.queue.size() == 0) return;
        try {
            long elapsed = WarModServerWorkScheduler.elapsedTickNanos(level);
            int budget = elapsed < 40_000_000L ? DRAIN : Math.max(1, DRAIN / 8);
            drain(level, active.engine, active.queue, budget, key ->
                WarheadPreparedCommitManager.writingChunk(level,
                    ChunkPos.pack(SectionPos.x(key), SectionPos.z(key))));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            disable(failure);
        }
    }

    private static boolean accepting(Object engine) {
        if (instance == null) return true;
        try {
            Object owner = instance.get(engine);
            return owner != null && Boolean.TRUE.equals(enabled.invoke(owner, (Object)null));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            disable(failure);
            return false;
        }
    }

    private static void drain(Level level, Object engine, DeferredBlastSections<Copy> queue,
            int budget, java.util.function.LongPredicate busy) throws ReflectiveOperationException {
        if (instance != null) {
            Object owner = instance.get(engine);
            if (owner == null || !Boolean.TRUE.equals(enabled.invoke(owner, (Object)null))) return;
            Object service = serviceOf.invoke(owner);
            if (service == null || (int)taskCount.invoke(service) >= 512) return;
        }
        long tick = level.getGameTime();
        int attempts = queue.drain(tick, budget, System.nanoTime() + SLICE_NS, busy,
            key -> copy(level, level.getChunkSource().getChunkNow(SectionPos.x(key), SectionPos.z(key)), key),
            (key, copy) -> {
                try {
                    boolean sent = Boolean.TRUE.equals(ingest.invoke(null, engine, copy.section,
                        SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), copy.block, copy.sky));
                    if (sent && level instanceof ServerLevel server) {
                        Target active = owner(server);
                        if (active != null && active.queue == queue) active.covered.remove(key);
                    }
                    return sent;
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException(failure);
                }
            });
        if (STATS && (queue.size() == 0 || tick % 100 == 0 || attempts > 0 && queue.submitted() == attempts))
            WarMod.LOGGER.info("Blast LOD {} tick={} {}", level instanceof ServerLevel ? "server" : "client",
                tick, queue.stats());
    }

    static void contact(ClientboundWarheadImpactPayload payload) {
        if (remote == null || payload.payloadType() != WarheadPayloadType.NUCLEAR) return;
        if (remote.regions.size() < 256) remote.regions.put(payload.warheadId(),
            new Region(payload.impactX(), payload.impactZ(), remote.level.getGameTime() + 2400));
    }

    static void complete(ClientLevel level, UUID impact) {
        if (remote == null || remote.level != level || !remote.regions.containsKey(impact)) return;
        // Queue behind the vanilla light installers. Do not stall the terrain acknowledgement.
        var local = remote;
        level.queueLightUpdate(() -> local.regions.remove(impact));
    }

    public static int pending(ServerLevel level) {
        Target active = owner(level);
        return active == null ? 0 : active.queue.size();
    }

    public static boolean canBatchClient() {
        return !NATIVE_PER_BLOCK && clientIngest != null && !disabled;
    }

    public static boolean deferUpload(Object engine, LevelChunkSection section, int x, int y, int z) {
        if (!canBatchClient() || !Minecraft.getInstance().isSameThread()) return false;
        ClientQueue local = remote;
        if (local == null || engine != local.engine || Minecraft.getInstance().level != local.level) return false;
        long key = SectionPos.asLong(x, y, z);
        Target active = target;
        boolean owned = active != null && active.engine == engine && active.covered.contains(key);
        if (!owned && !local.queue.contains(key)) return false;
        // Skip only submissions of a live section. A detached copy from our
        // drain (or another producer) must always reach the real ingest method.
        int index = local.level.getSectionIndexFromSectionY(y);
        if (index < 0 || index >= local.level.getSectionsCount()) return false;
        var chunk = local.level.getChunkSource().getChunkNow(x, z);
        if (chunk == null || chunk.getSection(index) != section) return false;
        if (STATS && ++mergedUploads % 256 == 1)
            WarMod.LOGGER.info("Blast LOD merged live client submissions={}", mergedUploads);
        return true;
    }

    static boolean publishClientSection(ClientLevel level, Object world, SectionPos pos) {
        Target active = target;
        if (active != null && active.dimension == level.dimension() && active.covered.contains(pos.asLong()))
            return false;
        if (remote != null && remote.level == level) {
            if (accepting(remote.engine)) remote.queue.mark(pos.asLong(), level.getGameTime());
            return false;
        }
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
        remote = null;
        target = null;
        WarheadPreparedCommitManager.setTerrainListener(null);
        WarMod.LOGGER.warn("Optional Voxy blast updates unavailable", failure);
    }
}
