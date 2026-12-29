package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.andye.warmod.warhead.network.ClientboundBlastDelta;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

final class BlastReplicationTest {
    static { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test
    void cornersAndEdgesAreCountedOnce() {
        int count = 0;
        for (int p = 0; p < 4096; p++) if (BlastReplication.boundary(p)) count++;
        assertEquals(1352, count);
    }

    @Test
    void wirePreservesVanillaBlockStatesAndRejectsInvalidCounts() {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var pos = new BlockPos(-34, -11, 33);
            var state = Blocks.STONE.defaultBlockState();
            buf.writeLong(SectionPos.asLong(pos));
            buf.writeVarInt(1);
            buf.writeVarLong(((long)Block.getId(state) << 12) | SectionPos.sectionRelativePos(pos));
            var section = ClientboundSectionBlocksUpdatePacket.STREAM_CODEC.decode(buf);
            var batch = new ClientboundBlastDelta(List.of(section), null);
            ClientboundBlastDelta.STREAM_CODEC.encode(buf, batch);
            var decoded = ClientboundBlastDelta.STREAM_CODEC.decode(buf);
            var positions = new java.util.ArrayList<BlockPos>();
            decoded.sections().getFirst().runUpdates((block, value) -> {
                assertEquals(state, value);
                positions.add(block.immutable());
            });
            assertEquals(List.of(pos), positions);
            assertEquals(0, buf.readableBytes());
            buf.writeVarInt(ClientboundBlastDelta.MAX_SECTIONS + 1);
            assertThrows(IllegalArgumentException.class, () -> ClientboundBlastDelta.STREAM_CODEC.decode(buf));
            assertThrows(IllegalArgumentException.class, () -> new ClientboundBlastDelta(List.of(), null));
        } finally {
            buf.release();
        }
    }
}
