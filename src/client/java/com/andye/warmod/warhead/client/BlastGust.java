package com.andye.warmod.warhead.client;

import com.andye.warmod.acoustics.ModSoundEvents;
import com.andye.warmod.warhead.WarheadVisualMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/** A crossing is local to the listener. Anchor each gust once in world space,
 * so turning the head or walking away never drags the grit along with the HUD. */
public record BlastGust(Vec3 eye, Vec3 direction, long seed, long start, float gain,
                        boolean nuclear, boolean inward) {
    private static BlastGust current;
    private static GustSound crack, wind;

    public record Frame(BlastGust gust, double age) {}

    static float strength(double distance, boolean nuclear, float scale, double exposure) {
        double reach = WarheadVisualMath.airReach(nuclear, scale);
        if (distance < 0 || distance >= reach || exposure <= 0) return 0;
        double x = distance / reach;
        double yield = nuclear ? Math.clamp(scale / 3.55, 0.52, 1) : 0.32 * scale;
        return (float)(yield * exposure * (1 - 0.54 * x * x)
            * Math.min(1, (1 - x) * 4.5));
    }

    static void arrive(Minecraft client, ImpactVisualState state, long time, boolean nuclear,
                       boolean inward, double exposure, double late) {
        if (late > 4 || client.player == null) return;
        Vec3 eye = client.player.getEyePosition();
        Vec3 delta = eye.subtract(state.impactPosition());
        float force = strength(delta.length(), nuclear, state.visualScale(), exposure);
        if (client.player.isInWater()) force *= 0.12F;
        if (force < 0.04F || (current != null && time - current.start < 9 && current.gain >= force)) return;
        Vec3 out = delta.horizontalDistanceSqr() < 0.01 ? new Vec3(0, 0, 1)
            : new Vec3(delta.x, 0, delta.z).normalize();
        current = new BlastGust(eye, inward ? out.reverse() : out, state.visualSeed(),
            time, force, nuclear, inward);
        var sounds = client.getSoundManager();
        if (wind != null) sounds.stop(wind);
        if (inward) {
            wind = new GustSound(ModSoundEvents.INRUSH, 0.89F * force, 0.93F);
        } else {
            if (crack != null) sounds.stop(crack);
            crack = new GustSound(ModSoundEvents.FRONT_CRACK, force, nuclear ? 0.81F : 1.06F);
            sounds.play(crack);
            wind = new GustSound(ModSoundEvents.FRONT_WIND, 0.81F * force, nuclear ? 1.0F : 1.38F);
        }
        sounds.play(wind);
    }

    public static Frame sample(long time, double partial) {
        if (current == null || current.gain < 0.09F) return null;
        double age = time - current.start + partial;
        return age < 0 || age >= current.duration() ? null : new Frame(current, age);
    }

    public int duration() { return inward ? 107 : nuclear ? 99 : 50; }

    static void clear() {
        FalloutDrift.clear();
        current = null;
        if (crack != null) Minecraft.getInstance().getSoundManager().stop(crack);
        if (wind != null) Minecraft.getInstance().getSoundManager().stop(wind);
        crack = wind = null;
    }

    /** Stereo air movement at the ears. The main sound and its echoes remain positional. */
    private static final class GustSound extends AbstractSoundInstance {
        GustSound(SoundEvent event, float gain, float rate) {
            super(event, SoundSource.BLOCKS, RandomSource.create());
            volume = gain;
            pitch = rate;
            attenuation = SoundInstance.Attenuation.NONE;
            relative = true;
        }

        @Override public boolean canStartSilent() { return true; }
    }
}
