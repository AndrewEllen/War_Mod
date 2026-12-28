package com.andye.warmod.mixin.client;

import com.andye.warmod.warhead.client.ImpactVisualState;
import com.andye.warmod.warhead.client.WarheadVisualTiming;
import com.andye.warmod.warhead.client.render.WarheadWorldRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Applies the shared nuclear animation and terrain-front clock during extraction. */
@Mixin(WarheadWorldRenderer.class)
public abstract class WarheadWorldVisualTimingMixin {
    @Redirect(
        method = "extract",
        at = @At(
            value = "INVOKE",
            target = "Lcom/andye/warmod/warhead/client/ImpactVisualState;ageTicks(JD)D"
        )
    )
    private static double warMod$visualImpactAge(final ImpactVisualState state,
        final long gameTime, final double partialTick) {
        double physicalAge = state.ageTicks(gameTime, partialTick);
        return WarheadVisualTiming.age(state.payloadType(), physicalAge);
    }
}
