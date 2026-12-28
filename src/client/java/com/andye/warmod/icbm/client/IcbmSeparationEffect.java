package com.andye.warmod.icbm.client;

import com.andye.warmod.acoustics.ModSoundEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import com.andye.warmod.icbm.network.ClientboundIcbmSeparationPayload;
import java.util.SplittableRandom;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

public final class IcbmSeparationEffect {
    private IcbmSeparationEffect() { }

    public static void spawn(ClientLevel level, ClientboundIcbmSeparationPayload payload) {
        spawn(level, payload.separationPosition(), payload.visualSeed());
    }

    static void release(ClientLevel level, Vec3 position) {
        // Keep this local to observers beside the joint. A surface listener
        // should not hear a close-up hiss from thousands of blocks away.
        Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
        if (camera.distanceToSqr(position) > 64 * 64) return;
        level.playLocalSound(position.x, position.y, position.z, ModSoundEvents.STAGE_RELEASE,
            SoundSource.BLOCKS, 1.6F, 1.0F, false);
    }

    private static void spawn(ClientLevel level, Vec3 position, long seed) {
        SplittableRandom random = new SplittableRandom(seed ^ 0x5345504152415445L);
        for (int i = 0; i < 16; i++) {
            level.addAlwaysVisibleParticle(i < 10 ? ParticleTypes.CLOUD : ParticleTypes.POOF, true,
                position.x + random.nextDouble(-0.5, 0.5), position.y,
                position.z + random.nextDouble(-0.5, 0.5), random.nextDouble(-0.12, 0.12),
                random.nextDouble(-0.04, 0.16), random.nextDouble(-0.12, 0.12));
        }
        level.addAlwaysVisibleParticle(ColorParticleOption.create(ParticleTypes.FLASH, 0xFFFFE8B0),
            true, position.x, position.y, position.z, 0, 0, 0);
    }
}
