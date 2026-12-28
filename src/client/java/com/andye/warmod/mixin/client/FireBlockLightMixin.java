package com.andye.warmod.mixin.client;

import com.andye.warmod.fire.client.ClientFireLighting;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.BlockLightEngine;
import net.minecraft.world.level.lighting.BlockLightSectionStorage;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockLightEngine.class)
// The vanilla generic map type is protected; this mixin only needs the chunk getter.
@SuppressWarnings({"rawtypes", "unchecked"})
public abstract class FireBlockLightMixin extends LightEngine {
    protected FireBlockLightMixin(LightChunkGetter getter, BlockLightSectionStorage storage) {
        super(getter, storage);
    }
    @Inject(method = "getEmission", at = @At("RETURN"), cancellable = true)
    private void warMod$surfaceFireLight(long node, BlockState state, CallbackInfoReturnable<Integer> ci) {
        if (chunkSource.getLevel() instanceof ClientLevel level) {
            int light = ClientFireLighting.emission(level, node);
            if (light > ci.getReturnValueI()) ci.setReturnValue(light);
        }
    }
}
