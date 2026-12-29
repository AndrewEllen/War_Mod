package com.andye.warmod.warhead.client;

import com.andye.warmod.warhead.network.ClientboundBlastBiomes;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.BitSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;

/** Apply vanilla palettes immediately, coalescing only the mesh invalidations.
 * Include one neighbour in every direction for biome blending at the edges. */
final class BlastBiomeRefresh {
    private static final LongOpenHashSet dirty = new LongOpenHashSet();
    private static ClientLevel owner;

    private BlastBiomeRefresh() {}

    static void accept(Minecraft client, ClientboundBlastBiomes update) {
        ClientLevel level = client.level;
        if (level == null) return;
        var pos = update.data().pos();
        if (level.getChunkSource().getChunkNow(pos.x(), pos.z()) == null) return;
        if (owner != level) {
            dirty.clear();
            owner = level;
        }
        var data = update.data().getReadBuffer();
        try {
            level.getChunkSource().replaceBiomes(pos.x(), pos.z(), data);
        } finally {
            data.release();
        }
        level.onChunkLoaded(pos);
        include(dirty, pos.x(), pos.z(), level.getMinSectionY(), level.getSectionsCount(), update.sections());
    }

    static void include(LongOpenHashSet result, int x, int z, int minY, int count, BitSet changed) {
        for (int from = changed.nextSetBit(0); from >= 0 && from < count; ) {
            int end = changed.nextClearBit(from);
            for (int y = Math.max(0, from - 1); y < Math.min(count, end + 1); y++) {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    result.add(SectionPos.asLong(x + dx, minY + y, z + dz));
                }
            }
            from = changed.nextSetBit(end);
        }
    }

    static void endTick(Minecraft client) {
        if (owner != null) {
            if (owner == client.level) BlastRedraws.submit(owner, dirty);
            dirty.clear();
            owner = null;
        }
        BlastRedraws.endTick(client);
    }

    static void flush(Minecraft client) {
        if (owner != null && owner == client.level) BlastRedraws.submit(owner, dirty);
        BlastRedraws.finish(client);
        clear();
    }

    static void clear() {
        dirty.clear();
        owner = null;
        BlastRedraws.clear();
    }
}
