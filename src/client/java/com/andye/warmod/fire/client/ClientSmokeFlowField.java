package com.andye.warmod.fire.client;

import com.andye.warmod.fire.FireAirSpace;
import com.andye.warmod.fire.FireRepresentationPlan.Card;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Resolve shelter during extraction. A pooled fire may span a roof, its
 * underside and several rooms, so the key is the parcel's actual air block. */
public final class ClientSmokeFlowField {
    public static final ClientSmokeFlowField INSTANCE = new ClientSmokeFlowField();
    private static final int MAX_PROBES = 128;
    private static final int CACHE_SIZE = 4096;
    private final Long2ObjectLinkedOpenHashMap<Cached> cache = new Long2ObjectLinkedOpenHashMap<>();
    private long tick = Long.MIN_VALUE;
    private int remaining;

    private ClientSmokeFlowField() {}

    public void clear() {
        cache.clear();
        tick = Long.MIN_VALUE;
    }

    public void tick(ClientLevel level) {
        if (level != null && tick != level.getGameTime()) {
            tick = level.getGameTime();
            remaining = MAX_PROBES;
        }
    }

    /** Null is the common, unbounded case. Never sample unloaded terrain. */
    public SmokeFlow[] sample(ClientLevel level, List<Card> cards) {
        if (cards.isEmpty()) return null;
        tick(level);
        long last = Long.MAX_VALUE;
        SmokeFlow flow = SmokeFlow.OPEN;
        SmokeFlow[] result = null;
        for (int i = 0; i < cards.size(); i++) {
            Vec3 point = cards.get(i).position();
            long key = BlockPos.asLong(Mth.floor(point.x), Mth.floor(point.y), Mth.floor(point.z));
            if (i == 0 || key != last) {
                flow = request(level, key);
                last = key;
            }
            if (flow == SmokeFlow.OPEN) continue;
            if (result == null) result = new SmokeFlow[cards.size()];
            result[i] = flow;
        }
        return result;
    }

    private SmokeFlow request(ClientLevel level, long key) {
        Cached cached = cache.get(key);
        if (cached != null && cached.until > tick) return cached.flow;
        if (remaining == 0) return cached == null ? SmokeFlow.BLOCKED : cached.flow;
        remaining--;
        BlockPos pos = BlockPos.of(key);
        if (!level.hasChunkAt(pos)) {
            // An unavailable root must not starve every other loaded cell.
            if (cached == null && cache.size() >= CACHE_SIZE) cache.removeFirst();
            cache.putAndMoveToLast(key, new Cached(SmokeFlow.BLOCKED, tick + 10));
            return SmokeFlow.BLOCKED;
        }
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        SmokeFlow flow = probe(pos.getX(), pos.getY(), pos.getZ(),
            (x,y,z) -> FireAirSpace.clear(level, cursor.set(x,y,z)),
            (x,y,z) -> FireAirSpace.sky(level, cursor.set(x,y,z)));
        if (cached == null && cache.size() >= CACHE_SIZE) cache.removeFirst();
        cache.putAndMoveToLast(key, new Cached(flow, tick + 10 + Math.floorMod(key, 9)));
        return flow;
    }

    @FunctionalInterface
    interface Test { boolean at(int x, int y, int z); }

    /** Grow a clear rectangular volume one verified strip at a time. Checking
     * the entire strip (not just four rays) prevents leaks at inside corners.
     * A low doorway can admit fire without venting the ceiling layer. */
    static SmokeFlow probe(int x, int y, int z, Test clear, Test sky) {
        if (!clear.at(x, y, z)) return SmokeFlow.BLOCKED;
        boolean outside = sky.at(x, y, z);
        int top = y + 1;
        if (!outside) while (top < y + 20 && clear.at(x, top, z)) top++;
        int limit = outside ? 1 : 5;
        int minX = x, maxX = x, minZ = z, maxZ = z;
        int blocked = 0, exitX = 0, exitZ = 0;
        for (int step = 1; step <= limit && blocked != 15; step++) {
            for (int side = 0; side < 4; side++) {
                if ((blocked & 1 << side) != 0) continue;
                int dx = side == 0 ? -step : side == 1 ? step : 0;
                int dz = side == 2 ? -step : side == 3 ? step : 0;
                int left = dx == 0 ? minX : x + dx, right = dx == 0 ? maxX : x + dx;
                int back = dz == 0 ? minZ : z + dz, front = dz == 0 ? maxZ : z + dz;
                if (!strip(clear, left, right, back, front, y, outside ? y + 3 : top)) {
                    blocked |= 1 << side;
                    continue;
                }
                minX = Math.min(minX, left); maxX = Math.max(maxX, right);
                minZ = Math.min(minZ, back); maxZ = Math.max(maxZ, front);
            }
        }
        if (outside && blocked == 0) return SmokeFlow.OPEN;
        if (!outside) {
            // A doorway can be narrower than the smoke layer. Trace a
            // continuous lane just under the roof, even past a window sill.
            int best = 8;
            for (int side = 0; side < 4; side++) {
                int dx = side == 0 ? -1 : side == 1 ? 1 : 0;
                int dz = side == 2 ? -1 : side == 3 ? 1 : 0;
                for (int step = 1; step < best; step++) {
                    int i = x + dx * step, k = z + dz * step;
                    if (!clear.at(i, top - 1, k)) break;
                    if (!sky.at(i, top - 1, k)) continue;
                    exitX = dx * step;
                    exitZ = dz * step;
                    best = step;
                }
            }
        }
        return new SmokeFlow(y, outside ? Double.POSITIVE_INFINITY : top,
            minX < x && outside ? Double.NEGATIVE_INFINITY : minX,
            maxX > x && outside ? Double.POSITIVE_INFINITY : maxX + 1,
            minZ < z && outside ? Double.NEGATIVE_INFINITY : minZ,
            maxZ > z && outside ? Double.POSITIVE_INFINITY : maxZ + 1,
            exitX, exitZ);
    }

    private static boolean strip(Test clear, int left, int right, int back, int front, int y, int top) {
        for (int i = left; i <= right; ++i)
            for (int k = back; k <= front; ++k)
                for (int h = y; h < top; ++h)
                    if (!clear.at(i, h, k)) return false;
        return true;
    }

    public record SmokeFlow(double base, double ceiling, double minX, double maxX,
                            double minZ, double maxZ, int exitX, int exitZ) {
        public static final SmokeFlow OPEN = new SmokeFlow(Double.NEGATIVE_INFINITY,
            Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 0, 0);
        public static final SmokeFlow BLOCKED = new SmokeFlow(0, 0, 0, 0, 0, 0, 0, 0);
        public boolean covered() { return Double.isFinite(ceiling); }
        /** Restrict smoke in transit to the one-block-wide verified opening. */
        public SmokeFlow outlet(Vec3 root) {
            int x = Mth.floor(root.x), z = Mth.floor(root.z);
            return new SmokeFlow(ceiling - 1, ceiling,
                Math.min(x, x + exitX), Math.max(x, x + exitX) + 1,
                Math.min(z, z + exitZ), Math.max(z, z + exitZ) + 1, 0, 0);
        }
        public boolean vented() { return exitX != 0 || exitZ != 0; }
    }

    private record Cached(SmokeFlow flow, long until) {}
}
