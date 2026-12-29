package com.andye.warmod.warhead.client;

import com.andye.warmod.WarMod;
import com.andye.warmod.mixin.client.BlastLightAccess;
import com.andye.warmod.warhead.network.ClientboundBlastDelta;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.BitSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.world.level.block.Block;

/** Scope deduplication to the synchronous delivery of our own prepared edits.
 * Vanilla still runs prediction, block callbacks, lighting and heightmap updates. */
public final class BlastRefresh {
    private static final boolean STATS = Boolean.getBoolean("war_mod.terrainStats");
    private static final ThreadLocal<BlastRefresh> ACTIVE = new ThreadLocal<>();
    private static long batches, changes, redraws, lightLayers, lightRedraws, borderCalls, ingests;

    private final ClientLevel level;
    private final LongOpenHashSet dirty = new LongOpenHashSet(16);
    private BlockPos applying;
    private boolean collected;
    private Object voxyWorld;
    private final LongOpenHashSet voxySections = new LongOpenHashSet(2);

    private BlastRefresh(ClientLevel level) { this.level = level; }

    static void accept(Minecraft client, ClientboundBlastDelta delta) {
        var connection = client.getConnection();
        ClientLevel level = client.level;
        if (connection == null || level == null || connection.getLevel() != level) return;
        var batch = new BlastRefresh(level);
        var previous = ACTIVE.get();
        ACTIVE.set(batch);
        try {
            for (var section : delta.sections()) section.runUpdates(batch::apply);
        } finally {
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
            if (STATS) redraws += batch.dirty.size();
            BlastRedraws.submit(level, batch.dirty);
            if (batch.voxyWorld != null) {
                for (long p : batch.voxySections) {
                    if (VoxyBlastBridge.publishClientSection(level, batch.voxyWorld, SectionPos.of(p))) ingests++;
                }
            }
        }
        var packet = delta.lighting();
        if (packet != null) {
            // Use vanilla's full-chunk light installer (markDirty=false) to keep
            // every write, including empty clears. Union only the mesh requests.
            level.queueLightUpdate(() -> {
                if (client.level != level || connection.getLevel() != level) return;
                var data = packet.getLightData();
                ((BlastLightAccess)connection).war_mod$applyLightData(packet.getX(), packet.getZ(), data, false);
                var engine = level.getChunkSource().getLightEngine();
                var pending = ((LightQueue)level).war_mod$dirtyLights();
                var output = pending == null ? new LongOpenHashSet() : pending;
                int before = output.size();
                addLights(output, packet.getX(), packet.getZ(), engine.getMinLightSection(),
                    engine.getLightSectionCount(), data);
                if (STATS) lightRedraws += output.size() - before;
                if (pending == null) BlastRedraws.submit(level, output);
            });
        }
        if (STATS && (++batches & 511) == 0) {
            WarMod.LOGGER.info("Blast batches={} block callbacks={} redraws={} light layers={} light redraws={} Voxy requests={} accepted={}",
                batches, changes, redraws, lightLayers, lightRedraws, borderCalls, ingests);
        }
    }

    private void apply(BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        applying = pos;
        collected = false;
        level.setServerVerifiedBlockState(pos, state,
            Block.UPDATE_NEIGHBORS | Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        applying = null;
    }

    /** Only intercept the two non-urgent renderer calls for this exact packet position. */
    public static boolean collect(ClientLevel level, BlockPos pos) {
        var batch = ACTIVE.get();
        if (batch == null || batch.level != level || batch.applying != pos) return false;
        if (STATS) changes++;
        if (!batch.collected) {
            includeBlock(batch.dirty, pos.getX(), pos.getY(), pos.getZ());
            batch.collected = true;
        }
        return true;
    }

    public static boolean collectVoxy(Object world, int x, int y, int z) {
        var batch = ACTIVE.get();
        if (batch == null || batch.applying == null || world == null
            || (batch.voxyWorld != null && batch.voxyWorld != world)
            || !VoxyBlastBridge.canBatchClient()) return false;
        long section = SectionPos.asLong(x, y, z);
        if (section != SectionPos.asLong(batch.applying)) return false;
        batch.voxyWorld = world;
        batch.voxySections.add(section);
        if (STATS) borderCalls++;
        return true;
    }

    static void includeBlock(LongOpenHashSet out, int x, int y, int z) {
        for (int sx = (x - 1) >> 4; sx <= (x + 1) >> 4; sx++)
            for (int sy = (y - 1) >> 4; sy <= (y + 1) >> 4; sy++)
                for (int sz = (z - 1) >> 4; sz <= (z + 1) >> 4; sz++)
                    out.add(SectionPos.asLong(sx, sy, sz));
    }

    static void addLights(LongOpenHashSet out, int x, int z, int min, int count,
            ClientboundLightUpdatePacketData data) {
        var layers = (BitSet)data.getSkyYMask().clone();
        layers.or(data.getEmptySkyYMask());
        layers.or(data.getBlockYMask());
        layers.or(data.getEmptyBlockYMask());
        if (STATS) lightLayers += data.getSkyYMask().cardinality() + data.getEmptySkyYMask().cardinality()
            + data.getBlockYMask().cardinality() + data.getEmptyBlockYMask().cardinality();
        // Padding is part of the light engine's coordinate system.
        for (int start = layers.nextSetBit(0); start >= 0 && start < count;) {
            int end = Math.min(count, layers.nextClearBit(start));
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                for (int y = min + start - 1; y <= min + end; y++)
                    out.add(SectionPos.asLong(x + dx, y, z + dz));
            start = layers.nextSetBit(end);
        }
    }

    public static void submitLights(ClientLevel level, LongOpenHashSet dirty) {
        BlastRedraws.submit(level, dirty);
    }

    static void flush(ClientLevel level, LongOpenHashSet dirty) {
        var it = dirty.iterator();
        while (it.hasNext()) {
            long p = it.nextLong();
            int x = SectionPos.x(p), y = SectionPos.y(p), z = SectionPos.z(p);
            level.setSectionRangeDirty(x, y, z, x, y, z);
        }
        dirty.clear();
    }

    public interface LightQueue {
        LongOpenHashSet war_mod$dirtyLights();
    }
}
