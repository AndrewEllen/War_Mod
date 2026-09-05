package com.andye.warmod.civildefence.client;

import com.andye.warmod.block.entity.ModBlockEntities;
import com.andye.warmod.civildefence.WirelessConfigPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;

public final class CivilDefenceClient {
    private CivilDefenceClient() { }
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(WirelessConfigPayload.TYPE,
            (payload, context) -> Minecraft.getInstance().gui.setScreen(new WirelessFrequencyScreen(payload)));
        BlockEntityRenderers.register(ModBlockEntities.AIR_RAID_SIREN, AirRaidSirenRenderer::new);
    }
}
