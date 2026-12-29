package com.andye.warmod.warhead.client;

import static org.junit.jupiter.api.Assertions.*;

import com.andye.warmod.warhead.network.ClientboundBlastBiomes;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.BitSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket.ChunkBiomeData;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

final class BlastBiomeRefreshTest {
    @Test
    void mergesSharedNeighboursAndClampsToBuildLimits() {
        var dirty = new LongOpenHashSet();
        BitSet changed = new BitSet();
        changed.set(0);
        changed.set(7, 9);
        changed.set(23);
        BlastBiomeRefresh.include(dirty, -2, 4, -4, 24, changed);
        assertEquals(8 * 9, dirty.size());
        assertTrue(dirty.contains(SectionPos.asLong(-1, 2, 3)));
        assertFalse(dirty.contains(SectionPos.asLong(-2, -5, 4)));
        assertFalse(dirty.contains(SectionPos.asLong(-2, 20, 4)));
        BlastBiomeRefresh.include(dirty, -1, 4, -4, 24, changed);
        assertEquals(8 * 12, dirty.size());
    }

    @Test
    void preservesVanillaPayloadAndSectionIndicesAcrossWire() {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        var chunk = new ChunkBiomeData(new ChunkPos(-45, 92), new byte[]{4, 6, 8});
        var bits = new BitSet();
        bits.set(76);
        try {
            var packet = new ClientboundBlastBiomes(chunk, bits);
            bits.clear();
            ClientboundBlastBiomes.STREAM_CODEC.encode(buf, packet);
            var decoded = ClientboundBlastBiomes.STREAM_CODEC.decode(buf);
            assertEquals(chunk.pos(), decoded.data().pos());
            assertArrayEquals(chunk.buffer(), decoded.data().buffer());
            assertTrue(decoded.sections().get(76));
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }
}
