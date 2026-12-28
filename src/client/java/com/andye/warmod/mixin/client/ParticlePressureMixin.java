package com.andye.warmod.mixin.client;

import com.andye.warmod.warhead.client.ParticlePressureWave;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(Particle.class)
public abstract class ParticlePressureMixin implements ParticlePressureWave.Receiver {
    @Shadow protected double x;
    @Shadow protected double y;
    @Shadow protected double z;
    @Shadow protected double xd;
    @Shadow protected double yd;
    @Shadow protected double zd;

    @Override
    public void warMod$push(ParticlePressureWave wave) {
        double dx = x - wave.center().x;
        double dy = y - wave.center().y;
        double dz = z - wave.center().z;
        double squared = dx * dx + dy * dy + dz * dz;
        double impulse = wave.impulse(squared);
        if (impulse == 0 || squared < 1.0e-6) return;
        double scale = impulse / Math.sqrt(squared);
        xd += dx * scale;
        yd += dy * scale + 0.17 * Math.abs(impulse);
        zd += dz * scale;
    }
}
