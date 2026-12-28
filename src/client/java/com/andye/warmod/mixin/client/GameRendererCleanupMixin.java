package com.andye.warmod.mixin.client;

import com.andye.warmod.compat.DistantHorizonsCompat;
import com.andye.warmod.warhead.client.render.GroundRippleRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererCleanupMixin {
    // The world is complete. The next depth clear is for the hand and UI.
    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
        target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearDepthTexture(Lcom/mojang/blaze3d/textures/GpuTexture;D)V"))
    private void warmod$groundRipple(DeltaTracker delta, CallbackInfo ci) {
        GroundRippleRenderer.render((GameRenderer)(Object)this);
    }

    @Inject(method = "close", at = @At("RETURN"))
    private void warmod$closeCompatibilityRenderResources(final CallbackInfo ci) {
        GroundRippleRenderer.close();
        DistantHorizonsCompat.close();
    }
}
