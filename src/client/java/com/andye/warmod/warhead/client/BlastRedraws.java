package com.andye.warmod.warhead.client;

import com.andye.warmod.WarMod;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import java.util.function.LongConsumer;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;

/** Client-thread only. Delay derived meshes, never collision, palettes or light data.
 * A packed section key always reads the latest world state when it is rebuilt. */
final class BlastRedraws {
    private static final boolean STATS = Boolean.getBoolean("war_mod.terrainStats");
    // Only derived redraws outside the immediate player neighbourhood can wait.
    private static final boolean DEFERRED = Boolean.parseBoolean(System.getProperty("war_mod.deferredRedraw", "true"));
    private static final BlastRedraws QUEUE = new BlastRedraws();
    private static ClientLevel owner;
    private final Long2LongOpenHashMap deadlines = new Long2LongOpenHashMap();
    private long tick;
    private long merged;
    private long issued;

    static void submit(ClientLevel level, LongOpenHashSet dirty) {
        if (dirty.isEmpty()) return;
        var client = Minecraft.getInstance();
        if (level != client.level) {
            dirty.clear();
            return;
        }
        if (!DEFERRED || client.player == null) {
            BlastRefresh.flush(level, dirty);
            return;
        }
        if (owner != level) {
            clear();
            owner = level;
        }
        var center = client.player.chunkPosition();
        var it = dirty.iterator();
        while (it.hasNext()) {
            long p = it.nextLong();
            if (QUEUE.enqueue(p, center.x(), center.z())) redraw(level, p);
        }
        dirty.clear();
    }

    private static void redraw(ClientLevel level, long p) {
        int x = SectionPos.x(p), y = SectionPos.y(p), z = SectionPos.z(p);
        level.setSectionRangeDirty(x, y, z, x, y, z);
    }

    private static int distance(long p, int x, int z) {
        return Math.max(Math.abs(SectionPos.x(p) - x), Math.abs(SectionPos.z(p) - z));
    }

    boolean enqueue(long p, int x, int z) {
        int distance = distance(p, x, z);
        if (distance <= 2) {
            deadlines.remove(p);
            issued++;
            return true;
        }
        long due = tick + (distance <= 5 ? 1 : distance <= 10 ? 2 : 3);
        long existing = deadlines.get(p);
        if (existing != 0) merged++;
        if (existing == 0 || due < existing) deadlines.put(p, due);
        return false;
    }

    void drain(int x, int z, boolean all, LongConsumer output) {
        if (!all) tick++;
        var it = deadlines.long2LongEntrySet().fastIterator();
        while (it.hasNext()) {
            var entry = it.next();
            long p = entry.getLongKey();
            if (!all && entry.getLongValue() > tick && distance(p, x, z) > 2) continue;
            it.remove();
            output.accept(p);
            issued++;
        }
    }

    static void endTick(Minecraft client) {
        if (owner == null) return;
        if (owner != client.level || client.player == null) {
            finish(client);
            return;
        }
        var center = client.player.chunkPosition();
        QUEUE.drain(center.x(), center.z(), false, p -> redraw(owner, p));
    }

    static void finish(Minecraft client) {
        if (owner != null && owner == client.level) {
            QUEUE.drain(0, 0, true, p -> redraw(owner, p));
            if (STATS && QUEUE.issued > 0) WarMod.LOGGER.info(
                "Blast mesh requests issued={} merged={}", QUEUE.issued, QUEUE.merged);
        }
        clear();
    }

    static void clear() {
        QUEUE.deadlines.clear();
        QUEUE.issued = QUEUE.merged = QUEUE.tick = 0;
        owner = null;
    }
}
