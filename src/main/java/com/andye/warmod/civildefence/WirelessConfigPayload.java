package com.andye.warmod.civildefence;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Shared bounded codec; each direction is explicitly registered. */
public record WirelessConfigPayload(BlockPos pos, String frequency, boolean receiver) implements CustomPacketPayload {
    public static final Type<WirelessConfigPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("war_mod", "wireless_config"));
    public static final StreamCodec<RegistryFriendlyByteBuf, WirelessConfigPayload> STREAM_CODEC = StreamCodec.of(
        (buffer, value) -> { buffer.writeBlockPos(value.pos); buffer.writeUtf(value.frequency, WirelessFrequency.MAX_LENGTH); buffer.writeBoolean(value.receiver); },
        buffer -> new WirelessConfigPayload(buffer.readBlockPos(), buffer.readUtf(WirelessFrequency.MAX_LENGTH), buffer.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
