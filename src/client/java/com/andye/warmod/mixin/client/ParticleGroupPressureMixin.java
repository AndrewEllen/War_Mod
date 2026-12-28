package com.andye.warmod.mixin.client;

import com.andye.warmod.warhead.client.ParticlePressureWave;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleGroup.class)
public abstract class ParticleGroupPressureMixin {
    // Group dispatch also covers particles overriding tick without calling super.
    @Inject(method = "tickParticle", at = @At("HEAD"))
    private void warMod$front(Particle particle, CallbackInfo ci) {
        ParticlePressureWave.apply((ParticlePressureWave.Receiver) particle);
    }
}
