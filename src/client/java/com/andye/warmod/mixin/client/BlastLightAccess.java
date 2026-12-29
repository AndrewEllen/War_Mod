package com.andye.warmod.mixin.client;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ClientPacketListener.class)
public interface BlastLightAccess {
    @Invoker("applyLightData")
    void war_mod$applyLightData(int x, int z, ClientboundLightUpdatePacketData data, boolean markDirty);
}
