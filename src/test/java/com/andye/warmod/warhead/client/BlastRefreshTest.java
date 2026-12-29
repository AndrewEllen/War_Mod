package com.andye.warmod.warhead.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.BitSet;
import java.util.Random;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import org.junit.jupiter.api.Test;

final class BlastRefreshTest {
    private static ClientboundLightUpdatePacketData layers(BitSet... masks) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (BitSet mask : masks) buf.writeBitSet(mask);
            buf.writeVarInt(0);
            buf.writeVarInt(0);
            return new ClientboundLightUpdatePacketData(buf, 0, 0);
        } finally {
            buf.release();
        }
    }

    @Test
    void deadlinesNeverSlideAndEnteringTheProtectedAreaFlushesImmediately() {
        var queue = new BlastRedraws();
        var dirty = new LongOpenHashSet();
        long near = SectionPos.asLong(-2, 4, 2);
        long mid = SectionPos.asLong(5, 3, 5);
        long far = SectionPos.asLong(12, 3, 2);
        assertTrue(queue.enqueue(near, 0, 0));
        assertFalse(queue.enqueue(mid, 0, 0));
        assertFalse(queue.enqueue(far, 0, 0));
        queue.drain(0, 0, false, dirty::add);
        assertEquals(1, dirty.size());
        assertTrue(dirty.contains(mid));
        assertFalse(queue.enqueue(far, 0, 0));
        queue.drain(0, 0, false, dirty::add);
        assertFalse(dirty.contains(far));
        assertFalse(queue.enqueue(far, 0, 0));
        queue.drain(0, 0, false, dirty::add);
        assertTrue(dirty.contains(far));
        dirty.clear();
        assertFalse(queue.enqueue(far, 0, 0));
        queue.drain(10, 0, false, dirty::add);
        assertTrue(dirty.contains(far));
        assertFalse(queue.enqueue(far, 0, 0));
        dirty.clear();
        queue.drain(0, 0, true, dirty::add);
        assertTrue(dirty.contains(far));
        queue.drain(0, 0, true, p -> { throw new AssertionError("Duplicate redraw"); });
    }

    @Test
    void blockBordersMatchVanillaOneBlockPadding() {
        var actual = new LongOpenHashSet();
        var expected = new LongOpenHashSet();
        for (int x = -16; x < 0; x++) for (int y = -32; y < -16; y++) for (int z = 0; z < 16; z++) {
            actual.clear();
            expected.clear();
            BlastRefresh.includeBlock(actual, x, y, z);
            for (int i = x - 1; i <= x + 1; i++) for (int j = y - 1; j <= y + 1; j++)
                for (int k = z - 1; k <= z + 1; k++)
                    expected.add(SectionPos.asLong(i >> 4, j >> 4, k >> 4));
            assertEquals(expected, actual);
        }
    }

    @Test
    void overlappingLightPacketsMergeAcrossColumns() {
        var dirty = new LongOpenHashSet();
        var mask = new BitSet();
        mask.set(2, 10);
        var data = layers(mask, mask, new BitSet(), new BitSet());
        BlastRefresh.addLights(dirty, 0, 0, -5, 26, data);
        assertEquals(90, dirty.size());
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            BlastRefresh.addLights(dirty, x, z, -5, 26, data);
        assertEquals(490, dirty.size());
    }

    @Test
    void randomSkyBlockAndClearMasksMatchEveryVanillaNeighbour() {
        var random = new Random(73);
        for (int trial = 0; trial < 500; trial++) {
            int min = random.nextInt(20) - 15, count = random.nextInt(32) + 1;
            var expected = new LongOpenHashSet();
            var actual = new LongOpenHashSet();
            var masks = new BitSet[4];
            for (int i = 0; i < masks.length; i++) {
                masks[i] = new BitSet();
                for (int bit = 0; bit < count; bit++) {
                    if (random.nextInt(6) != 0) continue;
                    masks[i].set(bit);
                    for (int x = -4; x <= -2; x++) for (int z = 6; z <= 8; z++)
                        for (int y = min + bit - 1; y <= min + bit + 1; y++)
                            expected.add(SectionPos.asLong(x, y, z));
                }
            }
            BlastRefresh.addLights(actual, -3, 7, min, count, layers(masks));
            assertEquals(expected, actual);
        }
    }
}
