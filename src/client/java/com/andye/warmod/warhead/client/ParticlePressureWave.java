package com.andye.warmod.warhead.client;

import com.andye.warmod.warhead.WarheadEffectProfile;
import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.warhead.WarheadVisualMath;
import com.andye.warmod.warhead.WarheadYieldScaling;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** Client-thread only. Retain only shells within particle range for this tick. */
public record ParticlePressureWave(Vec3 center, double innerSquared, double outerSquared, double push) {
    private static final ParticlePressureWave[] nearby = new ParticlePressureWave[4];
    private static int count;

    public interface Receiver {
        void warMod$push(ParticlePressureWave wave);
    }

    static void clear() {
        while (count > 0) nearby[--count] = null;
    }

    static void update(Iterable<ImpactVisualState> impacts, long time, LocalPlayer player) {
        clear();
        if (player == null) return;
        for (ImpactVisualState impact : impacts) {
            if (impact.effectProfile() == WarheadEffectProfile.ANTI_AIR_SAFE_SELF_DESTRUCT) continue;
            boolean nuclear = impact.payloadType() == WarheadPayloadType.NUCLEAR;
            double range = WarheadVisualMath.airReach(nuclear, impact.visualScale());
            double age = impact.ageTicks(time, 0);
            double step = WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
            double inner = Math.max(0, (age - 1) * step);
            if (age <= 0) continue;
            if (nuclear && inner >= range) {
                float scale = WarheadYieldScaling.radiusScale(impact.payloadType(), impact.visualScale());
                var back = returnSweep(impact.impactPosition(), age * WarheadVisualMath.NUCLEAR_TIME_SCALE, scale);
                if (back != null && Math.abs(back.center.distanceTo(player.position()) - Math.sqrt(back.innerSquared))
                        < 160 + Math.sqrt(back.outerSquared) - Math.sqrt(back.innerSquared)) {
                    nearby[count++] = back;
                    if (count == nearby.length) break;
                }
                continue;
            }
            if (inner >= range) continue;
            double outer = Math.min(range, age * step);
            Vec3 center = impact.impactPosition();
            if (Math.abs(center.distanceTo(player.position()) - outer) > 160 + step) continue;
            double strength = (nuclear ? 1.1 : 0.55) * (1 - 0.73 * outer / range);
            nearby[count++] = new ParticlePressureWave(center, inner * inner, outer * outer, strength);
            if (count == nearby.length) break;
        }
    }

    static ParticlePressureWave returnSweep(Vec3 center, double age, float scale) {
        double outer = WarheadVisualMath.nuclearReturnFront(age - WarheadVisualMath.NUCLEAR_TIME_SCALE, scale);
        double inner = WarheadVisualMath.nuclearReturnFront(age, scale);
        if (outer <= inner) return null;
        return new ParticlePressureWave(center, inner * inner, outer * outer, -0.48);
    }

    public static void apply(Receiver receiver) {
        for (int i = 0; i < count; i++) receiver.warMod$push(nearby[i]);
    }

    public double impulse(double distanceSquared) {
        return distanceSquared > innerSquared && distanceSquared <= outerSquared ? push : 0;
    }
}
