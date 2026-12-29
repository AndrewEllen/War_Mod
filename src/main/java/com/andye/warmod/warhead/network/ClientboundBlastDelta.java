package com.andye.warmod.warhead.network;

import com.andye.warmod.WarMod;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** Frame a single tracked blast edit without changing vanilla section or light encoding. */
public record ClientboundBlastDelta(List<ClientboundSectionBlocksUpdatePacket> sections,
        @Nullable ClientboundLightUpdatePacket lighting) implements CustomPacketPayload {
    public static final int MAX_SECTIONS = 24;
    public static final Type<ClientboundBlastDelta> TYPE = new Type<>(
        Identifier.fromNamespaceAndPath(WarMod.MOD_ID, "blast_delta"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ClientboundBlastDelta> STREAM_CODEC =
        StreamCodec.of((buf, delta) -> {
            buf.writeVarInt(delta.sections.size());
            for (var update : delta.sections) ClientboundSectionBlocksUpdatePacket.STREAM_CODEC.encode(buf, update);
            buf.writeBoolean(delta.lighting != null);
            if (delta.lighting != null) ClientboundLightUpdatePacket.STREAM_CODEC.encode(buf, delta.lighting);
        }, buf -> {
            int count = buf.readVarInt();
            if (count < 0 || count > MAX_SECTIONS) throw new IllegalArgumentException("Invalid blast section count");
            var updates = new ArrayList<ClientboundSectionBlocksUpdatePacket>(count);
            for (int i = 0; i < count; i++) updates.add(ClientboundSectionBlocksUpdatePacket.STREAM_CODEC.decode(buf));
            return new ClientboundBlastDelta(updates, buf.readBoolean()
                ? ClientboundLightUpdatePacket.STREAM_CODEC.decode(buf) : null);
        });

    public ClientboundBlastDelta {
        sections = List.copyOf(sections);
        if (sections.size() > MAX_SECTIONS || (sections.isEmpty() && lighting == null)) {
            throw new IllegalArgumentException("Invalid blast batch");
        }
    }

    @Override public Type<ClientboundBlastDelta> type() { return TYPE; }
}
