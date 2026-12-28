package com.andye.warmod.mixin.client;

import com.andye.warmod.warhead.client.render.BlastSkyLight;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
public abstract class IrisBlastLightMixin {
    @Inject(method = "addNonDynamicUniforms", at = @At("TAIL"), require = 0, remap = false)
    private static void warMod$addLight(@Coerce Object uniforms, @Coerce Object ids,
        @Coerce Object directives, @Coerce Object notifier, CallbackInfo ci) {
        BlastSkyLight.registerUniform(uniforms);
    }
}
