package com.andye.warmod.warhead.client;

import com.andye.warmod.acoustics.ModSoundEvents;
import com.andye.warmod.warhead.WarheadVisualMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/** Local dust and wind, independent of the much shorter fireball and sound events. */
public final class FalloutDrift {
    private static FalloutDrift current;
    private final Vec3 source;
    private final Vec3 ambient;
    private final float scale;
    private final long seed;
    private final long start;
    private final int lifetime;
    private float cover;
    private float level;
    private AirSound sound;

    public record Frame(Vec3 source, Vec3 offset, double age, long seed, float gain) {}

    private FalloutDrift(ImpactVisualState impact, long time, double exposure) {
        source = impact.impactPosition();
        ambient = impact.ambientWind();
        scale = impact.visualScale();
        seed = impact.visualSeed();
        start = time;
        lifetime = duration(scale);
        cover = (float)exposure;
    }

    static int duration(float scale) {
        return 20 * (120 + Math.round(120 * Math.clamp(scale / 3.55F, 0F, 1F)));
    }

    static double envelope(double age, int lifetime) {
        return smooth((age - 22) / 64) * (1 - smooth((age / lifetime - 0.68) / 0.32));
    }

    private static double smooth(double x) {
        x = Math.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }

    // Signed integral of the slowing reverse flow and the gentler outward breeze.
    // The very same particles turn around just as the fast inrush disperses.
    static double travel(double t) {
        return 0.132 * t + 54 * Math.expm1(-t / 35) + 1.7 * Math.sin(t / 36)
            + 0.54 * Math.sin(t / 15);
    }

    static void begin(ImpactVisualState impact, long time, double exposure) {
        if (current != null && current.level > 0.15F && current.scale > impact.visualScale()) return;
        clear();
        current = new FalloutDrift(impact, time, exposure);
    }

    static void tick(Minecraft client, long time) {
        FalloutDrift d = current;
        if (d == null) return;
        long age = time - d.start;
        if (client.player == null || age < 0 || age >= d.lifetime) {
            clear();
            return;
        }
        Vec3 eye = client.player.getEyePosition();
        double range = d.source.distanceTo(eye);
        if (age % 6 == 0) {
            d.cover = client.player.isInWater() || range >= WarheadVisualMath.airReach(true, d.scale)
                ? 0 : (float)ClientWarheadVisualManager.localExposure(client, d.source);
            if (d.cover < 0.2F) d.cover = 0;
        }
        float target = BlastGust.strength(range, true, d.scale, d.cover);
        d.level += (target - d.level) * 0.15F;
        float volume = d.gain(age) * 0.155F;
        if (volume > 0.001F) {
            if (d.sound == null || !client.getSoundManager().isActive(d.sound)) {
                d.sound = new AirSound(volume);
                client.getSoundManager().play(d.sound);
            }
            d.sound.setGain(volume);
        } else d.stop();
    }

    private float gain(double age) {
        double swell = 0.81 + 0.13 * Math.sin(age / 47) + 0.06 * Math.sin(age / 18);
        return (float)(level * envelope(age, lifetime) * swell);
    }

    public static Frame sample(long time, double partial, Vec3 camera) {
        FalloutDrift d = current;
        if (d == null) return null;
        double age = time - d.start + partial;
        float gain = d.gain(age);
        if (gain < 0.005F) return null;
        Vec3 radial = new Vec3(camera.x - d.source.x, 0, camera.z - d.source.z).normalize();
        double wind = 0.045 * age / Math.max(1, d.ambient.horizontalDistance());
        Vec3 drift = radial.scale(travel(age)).add(d.ambient.x * wind, 0, d.ambient.z * wind);
        return new Frame(d.source, drift, age, d.seed, gain);
    }

    private void stop() {
        if (sound == null) return;
        Minecraft.getInstance().getSoundManager().stop(sound);
        sound = null;
    }

    static void clear() {
        if (current != null) current.stop();
        current = null;
    }

    private static final class AirSound extends AbstractTickableSoundInstance {
        AirSound(float gain) {
            super(ModSoundEvents.SETTLING, SoundSource.BLOCKS, RandomSource.create());
            volume = gain;
            relative = true;
            looping = true;
            attenuation = SoundInstance.Attenuation.NONE;
        }
        void setGain(float gain) { volume = gain; }
        @Override public void tick() {}
    }
}
