package com.andye.warmod.civildefence;

import com.andye.warmod.block.entity.WirelessRedstoneBlockEntity;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class WirelessNetworking {
    private WirelessNetworking() { }
    public static void register() {
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!player.isShiftKeyDown() || !player.mayBuild() || player.isSpectator()
                || !level.getBlockState(hit.getBlockPos()).is(com.andye.warmod.block.ModBlocks.WIRELESS_REDSTONE))
                return net.minecraft.world.InteractionResult.PASS;
            if (!level.isClientSide() && level.mayInteract(player, hit.getBlockPos())
                && level.getBlockEntity(hit.getBlockPos()) instanceof WirelessRedstoneBlockEntity radio) radio.toggleMode();
            return net.minecraft.world.InteractionResult.SUCCESS;
        });
        PayloadTypeRegistry.clientboundPlay().register(WirelessConfigPayload.TYPE, WirelessConfigPayload.STREAM_CODEC);
        PayloadTypeRegistry.serverboundPlay().register(WirelessConfigPayload.TYPE, WirelessConfigPayload.STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(WirelessConfigPayload.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            var level = player.level();
            if (!player.mayBuild() || !player.isAlive() || !level.hasChunkAt(payload.pos())
                || player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(payload.pos())) > 64
                || !level.mayInteract(player, payload.pos())
                || !(level.getBlockEntity(payload.pos()) instanceof WirelessRedstoneBlockEntity radio)) return;
            // Mode is changed only by the block interaction, never trusted from a packet.
            try {
                radio.setFrequency(payload.frequency());
                player.sendOverlayMessage(Component.literal("Wireless frequency: " + radio.frequency()));
            } catch (IllegalArgumentException exception) {
                player.sendOverlayMessage(Component.literal(exception.getMessage()));
            }
        });
    }
    public static void open(ServerPlayer player, WirelessRedstoneBlockEntity radio) {
        ServerPlayNetworking.send(player, new WirelessConfigPayload(radio.getBlockPos(), radio.frequency(), radio.receiver()));
    }
}
