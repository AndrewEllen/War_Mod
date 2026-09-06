package com.andye.warmod.silo;

import com.andye.warmod.block.MissileSiloStructure;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

public final class MissileSiloChunkTicketManager {
    // Radius 2 is level 31: the silo must actually tick while opening, firing and resetting.
    private static final int SIMULATION_TICKET_RADIUS = 2;
    private static final Map<ServerLevel, Map<ChunkPos, Integer>> REFERENCES = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<UUID, LaunchLease>> SILOS = new WeakHashMap<>();
    private record LaunchLease(net.minecraft.core.BlockPos centre, Set<ChunkPos> chunks, long resetDeadline) { }

    private MissileSiloChunkTicketManager() {
    }

    public static synchronized boolean acquireLaunch(final ServerLevel level, final UUID siloId,
        final net.minecraft.core.BlockPos centre, final Direction facing) {
        Map<UUID, LaunchLease> silos = SILOS.computeIfAbsent(level, ignored -> new LinkedHashMap<>());
        if (silos.size() >= MissileSiloConstants.MAX_PENDING_LAUNCHES_PER_LEVEL || silos.containsKey(siloId)) return false;
        Set<ChunkPos> chunks = MissileSiloStructure.footprintChunks(centre, facing);
        acquireFootprint(level, chunks);
        silos.put(siloId, new LaunchLease(centre.immutable(), chunks, Long.MAX_VALUE));
        return true;
    }

    public static synchronized void unregisterSilo(final ServerLevel level, final UUID siloId) {
        Map<UUID, LaunchLease> silos = SILOS.get(level);
        if (silos == null) return;
        LaunchLease lease = silos.remove(siloId);
        if (lease != null) releaseFootprint(level, lease.chunks());
        if (silos.isEmpty()) SILOS.remove(level);
    }

    public static synchronized void acquireFootprint(final ServerLevel level, final Set<ChunkPos> chunks) {
        Map<ChunkPos, Integer> references = REFERENCES.computeIfAbsent(level, ignored -> new HashMap<>());
        for (ChunkPos chunk : chunks) {
            int count = references.getOrDefault(chunk, 0);
            if (count == 0) level.getChunkSource().addTicketWithRadius(MissileSiloChunkTicketType.SILO, chunk, SIMULATION_TICKET_RADIUS);
            references.put(chunk, count + 1);
        }
    }

    public static synchronized void releaseFootprint(final ServerLevel level, final Set<ChunkPos> chunks) {
        Map<ChunkPos, Integer> references = REFERENCES.get(level);
        if (references == null) return;
        for (ChunkPos chunk : chunks) {
            int count = references.getOrDefault(chunk, 0);
            if (count <= 1) {
                references.remove(chunk);
                level.getChunkSource().removeTicketWithRadius(MissileSiloChunkTicketType.SILO, chunk, SIMULATION_TICKET_RADIUS);
            } else references.put(chunk, count - 1);
        }
        if (references.isEmpty()) REFERENCES.remove(level);
    }

    public static synchronized boolean hasLaunch(final ServerLevel level, final UUID siloId) {
        Map<UUID, LaunchLease> silos = SILOS.get(level);
        LaunchLease lease = silos == null ? null : silos.get(siloId);
        if (lease != null && lease.resetDeadline() != Long.MAX_VALUE && !resetting(level, siloId, lease)) {
            // A queued redstone pulse can arrive in the same tick that reload finishes.
            unregisterSilo(level, siloId);
            return false;
        }
        return lease != null;
    }

    public static synchronized void retainForReset(final ServerLevel level, final UUID siloId) {
        Map<UUID, LaunchLease> silos = SILOS.get(level);
        if (silos == null) return;
        LaunchLease lease = silos.get(siloId);
        if (lease != null) silos.put(siloId, new LaunchLease(lease.centre(), lease.chunks(), level.getGameTime() + 600));
    }

    public static synchronized void tick(final ServerLevel level) {
        Map<UUID, LaunchLease> silos = SILOS.get(level);
        if (silos == null) return;
        for (var entry : java.util.List.copyOf(silos.entrySet())) {
            LaunchLease lease = entry.getValue();
            if (lease.resetDeadline() == Long.MAX_VALUE) continue;
            if (!resetting(level, entry.getKey(), lease) || level.getGameTime() >= lease.resetDeadline()) unregisterSilo(level, entry.getKey());
        }
    }

    private static boolean resetting(ServerLevel level, UUID siloId, LaunchLease lease) {
        return level.getBlockEntity(lease.centre()) instanceof com.andye.warmod.block.entity.MissileSiloBlockEntity silo
            && silo.siloId().equals(siloId)
            && (silo.siloState() == com.andye.warmod.block.MissileSiloState.LAUNCHING
                || silo.siloState() == com.andye.warmod.block.MissileSiloState.COOLDOWN
                || silo.siloState() == com.andye.warmod.block.MissileSiloState.RELOADING);
    }

    public static synchronized void validateLoadedSilos(final ServerLevel level) {
        for (MissileSiloRecord record : java.util.List.copyOf(MissileSiloSavedData.get(level).records())) {
            ChunkPos centreChunk = new ChunkPos(record.centre().getX() >> 4, record.centre().getZ() >> 4);
            if (!level.getChunkSource().hasChunk(centreChunk.x(), centreChunk.z())) continue;
            boolean valid = level.getBlockEntity(record.centre()) instanceof com.andye.warmod.block.entity.MissileSiloBlockEntity silo
                && silo.siloId().equals(record.siloId())
                && level.getBlockState(record.centre()).is(com.andye.warmod.block.ModBlocks.MISSILE_SILO);
            if (!valid) {
                unregisterSilo(level, record.siloId());
                MissileSiloSavedData.get(level).remove(record.siloId());
            }
        }
    }
    public static synchronized void clearRuntimeState() {
        for (Map.Entry<ServerLevel, Map<ChunkPos, Integer>> entry : REFERENCES.entrySet())
            for (ChunkPos chunk : entry.getValue().keySet())
                entry.getKey().getChunkSource().removeTicketWithRadius(MissileSiloChunkTicketType.SILO, chunk, SIMULATION_TICKET_RADIUS);
        REFERENCES.clear();
        SILOS.clear();
    }

    public static synchronized int registeredCount(final ServerLevel level) {
        Map<UUID, LaunchLease> silos = SILOS.get(level);
        return silos == null ? 0 : silos.size();
    }
}
