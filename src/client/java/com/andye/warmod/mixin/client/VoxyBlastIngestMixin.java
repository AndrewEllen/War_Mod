package com.andye.warmod.mixin.client;

import com.andye.warmod.warhead.client.BlastRefresh;
import com.andye.warmod.warhead.client.VoxyBlastBridge;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Voxy 0.2.19 hands a worker the live client section for each border removal.
 * Its ClientLevel hook ignores the result. Give it a stable snapshot at batch end. */
@Pseudo
@Mixin(targets = "me.cortex.voxy.common.world.service.VoxelIngestService", remap = false)
public abstract class VoxyBlastIngestMixin {
    @Inject(method = "rawIngest(Lme/cortex/voxy/commonImpl/WorldIdentifier;Lnet/minecraft/world/level/chunk/LevelChunkSection;IIILnet/minecraft/world/level/chunk/DataLayer;Lnet/minecraft/world/level/chunk/DataLayer;)Z",
        at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void warMod$deferBlast(@Coerce Object world, LevelChunkSection section,
            int x, int y, int z, DataLayer block, DataLayer sky, CallbackInfoReturnable<Boolean> ci) {
        if (BlastRefresh.collectVoxy(world, x, y, z)) ci.setReturnValue(true);
    }

    // Sodium uploads call the engine overload directly, after our block
    // callback has unwound. Only intercept client sections owned by a blast.
    @Inject(method = "rawIngest(Lme/cortex/voxy/common/world/WorldEngine;Lnet/minecraft/world/level/chunk/LevelChunkSection;IIILnet/minecraft/world/level/chunk/DataLayer;Lnet/minecraft/world/level/chunk/DataLayer;)Z",
        at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void warMod$deferUpload(@Coerce Object engine, LevelChunkSection section,
            int x, int y, int z, DataLayer block, DataLayer sky, CallbackInfoReturnable<Boolean> ci) {
        if (VoxyBlastBridge.deferUpload(engine, section, x, y, z)) ci.setReturnValue(true);
    }
}
