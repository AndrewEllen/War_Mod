package com.andye.warmod.warhead.network;

import com.andye.warmod.WarMod;
import java.util.BitSet;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket.ChunkBiomeData;
import net.minecraft.resources.Identifier;

/** Vanilla biome data plus the section indices touched by this terrain commit. */
public record ClientboundBlastBiomes(ChunkBiomeData data, BitSet sections) implements CustomPacketPayload {
    public static final Type<ClientboundBlastBiomes> TYPE = new Type<>(
        Identifier.fromNamespaceAndPath(WarMod.MOD_ID, "blast_biomes"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundBlastBiomes> STREAM_CODEC =
        StreamCodec.of((buffer, value) -> {
            value.data.write(buffer);
            buffer.writeBitSet(value.sections);
        }, buffer -> new ClientboundBlastBiomes(new ChunkBiomeData(buffer), buffer.readBitSet()));

    public ClientboundBlastBiomes {
        if (sections.isEmpty()) throw new IllegalArgumentException("Missing changed biome sections");
        sections = (BitSet)sections.clone();
    }

    @Override public BitSet sections() { return (BitSet)sections.clone(); }
    @Override public Type<ClientboundBlastBiomes> type() { return TYPE; }
}
