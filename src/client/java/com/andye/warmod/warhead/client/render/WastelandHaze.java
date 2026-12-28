package com.andye.warmod.warhead.client.render;

import com.andye.warmod.worldgen.ModBiomes;
import java.lang.ref.WeakReference;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

/** Fade on simulation time at biome edges. Never request terrain for a visual effect. */
final class WastelandHaze {
    private WeakReference<ClientLevel> world = new WeakReference<>(null);
    private double lastTime;
    private float opacity;

    float sample(ClientLevel level, Vec3 camera, double time, FogType medium) {
        BlockPos pos = BlockPos.containing(camera);
        boolean inside = level.hasChunkAt(pos) && level.getBiome(pos).is(ModBiomes.NUCLEAR_WASTELAND);
        if (world.get() != level || time < lastTime - 1) {
            world = new WeakReference<>(level);
            opacity = inside ? 1 : 0;
        } else {
            float amount = (float)Math.clamp((time - lastTime) / 32, 0, 1);
            opacity = Math.clamp(opacity + (inside ? amount : -amount), 0f, 1f);
        }
        lastTime = time;
        return medium == FogType.NONE ? opacity : 0;
    }
}
