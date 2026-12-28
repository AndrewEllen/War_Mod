package com.andye.warmod.mixin.client;

import com.andye.warmod.warhead.client.render.PortableBlastRenderer;
import com.andye.warmod.warhead.client.render.WarheadRenderPipelines;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SubmitNodeCollection.class)
public abstract class PortableBlastSubmitMixin {
    @Inject(method = "submitCustomGeometry", at = @At("HEAD"), cancellable = true)
    private void warMod$separateBlastLayer(PoseStack stack, RenderType type,
            SubmitNodeCollector.CustomGeometryRenderer draw, CallbackInfo ci) {
        if (WarheadRenderPipelines.portableLayer(type)) {
            PortableBlastRenderer.add(stack.last(), draw);
            ci.cancel();
        }
    }
}
