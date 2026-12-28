package com.andye.warmod.mixin.client;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Explicit opt-in for MCP inspection while another application owns input. */
@Mixin(MouseHandler.class)
public abstract class BackgroundReviewMouseMixin {
    @Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
    private void warMod$preventReviewMouseCapture(final CallbackInfo ci) {
        if (Boolean.getBoolean("war_mod.backgroundReview")) ci.cancel();
    }
}
