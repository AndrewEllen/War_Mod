package com.andye.warmod.warhead.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;

/**
 * One queue per world/engine and owning thread. Each mark gives a new
 * version even when a write happens inside a submission callback. Live state
 * always wins over the optional last snapshot made as a chunk leaves the level.
 */
final class DeferredBlastSections<T> {
    @FunctionalInterface interface Sender<T> {
        boolean send(long key, T copy);
    }
    private static final class Entry<T> {
        final long first;
        long revision;
        T saved;
        Entry(long tick) { first = tick; }
    }

    private final Long2ObjectLinkedOpenHashMap<Entry<T>> pending = new Long2ObjectLinkedOpenHashMap<>();
    private long marks, copied, accepted, rejected, retained;
    private int backups;

    void mark(long section, long tick) {
        Entry<T> entry = pending.get(section);
        if (entry == null) {
            entry = new Entry<>(tick);
            pending.put(section, entry);
        } else if (entry.saved != null) {
            backups--;
            entry.saved = null;
        }
        entry.revision = ++marks;
    }

    void beforeUnload(long key, LongFunction<T> capture) {
        Entry<T> entry = pending.get(key);
        if (entry == null || entry.saved != null) return;
        entry.saved = capture.apply(key);
        if (entry.saved != null) {
            copied++;
            retained++;
            backups++;
        }
    }

    /** Bound both scans and copies. Rotate held or rejected sections so an
     * unrelated blast or missing chunk cannot block the head of the queue. */
    int drain(long tick, int quota, long deadline, LongPredicate busy,
            LongFunction<T> capture, Sender<T> sender) {
        int attempts = 0;
        int scan = Math.min(pending.size(), Math.max(128, quota * 4));
        while (scan-- > 0 && attempts < quota && System.nanoTime() < deadline) {
            long key = pending.firstLongKey();
            Entry<T> entry = pending.getAndMoveToLast(key);
            if (busy.test(key) && tick - entry.first < 2400 && pending.size() < 65536) continue;
            long revision = entry.revision;
            T copy = capture.apply(key);
            if (copy != null) copied++;
            else copy = entry.saved;
            if (copy == null || revision != entry.revision) continue;
            attempts++;
            if (sender.send(key, copy)) {
                accepted++;
                if (revision == entry.revision) {
                    pending.remove(key);
                    if (entry.saved != null) backups--;
                }
            } else {
                rejected++;
                break;
            }
        }
        return attempts;
    }

    int size() { return pending.size(); }
    boolean contains(long key) { return pending.containsKey(key); }
    long copies() { return copied; }
    long submitted() { return accepted; }
    long rejections() { return rejected; }
    String stats() {
        return "marks=" + marks + " copies=" + copied + " submitted=" + accepted
            + " rejected=" + rejected + " unloadCopies=" + retained
            + " retained=" + backups + " pending=" + size();
    }
}
