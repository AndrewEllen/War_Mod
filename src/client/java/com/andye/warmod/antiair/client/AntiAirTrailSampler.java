package com.andye.warmod.antiair.client;

import com.andye.warmod.icbm.client.IcbmTrailSample;
import com.andye.warmod.antiair.client.render.AntiAirMissileMesh;
import com.andye.warmod.icbm.client.render.IcbmLongRangeRenderContext;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

public final class AntiAirTrailSampler {

    private AntiAirTrailSampler() { }

    public static List<IcbmTrailSample> sample(final AntiAirVisualState state,
        final long gameTime, final double partial,
        final IcbmLongRangeRenderContext.Lod lod) {
        if (!state.powered() && !state.fallback()) return List.of();
        double coast = state.fallbackAge(gameTime, partial);
        if (coast >= 128) return List.of();
        // Join the samples with the same depth-tested ribbon as the carrier.
        // Never sample positions from before launch.
        double history = Math.min(96, state.age(gameTime, partial));
        if (history <= 0) return List.of();
        int count = Math.min(1 + (int)Math.ceil(history), switch (lod) {
            case NEAR -> 54;
            case MEDIUM -> 36;
            case FAR -> 24;
            case EXTREME -> 16;
        });
        float nozzleOffset = AntiAirMissileMesh.nozzleY(state.variant());
        ArrayList<IcbmTrailSample> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            float age = index / (float) Math.max(1, count - 1);
            double ticks = age * history;
            double samplePartial = partial - ticks;
            Vec3 center = state.position(gameTime, samplePartial);
            Vec3 velocity = state.velocity(gameTime, samplePartial);
            if (!center.isFinite() || !velocity.isFinite()) continue;
            Vec3 axis = velocity.lengthSqr() < 1.0E-8
                ? new Vec3(0.0, 1.0, 0.0) : velocity.normalize();
            Vec3 nozzle = center.add(axis.scale(nozzleOffset));
            float tail = Math.clamp((float)((96 - ticks) / 44), 0, 1);
            float density = tail * tail * (3 - 2 * tail);
            // Keep exhaust where it was emitted. The unpowered body only
            // sheds a short, fading condensation wake as it passes the target.
            float plume = 1.0F - Math.clamp((float) ((coast - ticks) / 6), 0, 1);
            float vapor = 0.55F * Math.clamp((float) ((128 - coast) / 72), 0, 1);
            density *= plume + (1.0F - plume) * vapor;
            result.add(new IcbmTrailSample(nozzle, ticks, 0.82F, Vec3.ZERO,
                (float)((state.seed() & 255) + (state.age(gameTime, partial) - ticks) * 0.63),
                0.58F * plume, density));
        }
        return List.copyOf(result);
    }
}
