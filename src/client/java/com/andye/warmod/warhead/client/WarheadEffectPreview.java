package com.andye.warmod.warhead.client;

import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.warhead.client.render.NuclearParticleCloudRenderer;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** Local effect rehearsal: a controllable visual clock with no world mutation. */
public final class WarheadEffectPreview {
    private static ClientLevel level;
    private static ImpactVisualState state;
    private static double anchorTime;
    private static double anchorAge;
    private static double speed = 1.0;

    private WarheadEffectPreview() { }

    public static void start(final WarheadPayloadType type) {
        start(type, 0);
    }

    public static void start(final WarheadPayloadType type, final float requestedScale) {
        clear();
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) return;
        level = client.level;
        Vec3 look = client.player.getLookAngle();
        Vec3 direction = new Vec3(look.x, 0, look.z);
        direction = direction.lengthSqr() < 1.0E-8 ? new Vec3(0, 0, 1) : direction.normalize();
        Vec3 origin = client.player.position().add(direction.scale(180.0));
        state = new ImpactVisualState(UUID.randomUUID(), origin, level.getGameTime(),
            0x5052455649455731L, type, type == WarheadPayloadType.NUCLEAR
                ? (requestedScale > 0 ? Math.clamp(requestedScale, 1.82F, 3.55F) : 2.70F)
                : 1.25F);
        anchorTime = level.getGameTime();
        anchorAge = 0;
        speed = 1;
    }

    public static void speed(final double value) {
        if (!Double.isFinite(value) || value < 0 || value > 4) return;
        if (state != null && level == Minecraft.getInstance().level) {
            anchorAge = age(level.getGameTime(), 0);
            anchorTime = level.getGameTime();
        }
        speed = value;
    }

    public static void seek(final double value) {
        if (state == null || !Double.isFinite(value) || value < 0) return;
        anchorAge = Math.min(value, state.profile().totalImpactLifetimeTicks() - 1.0);
        anchorTime = level.getGameTime();
        NuclearParticleCloudRenderer.resetField(state.visualSeed());
    }

    public static Sample sample(final ClientLevel currentLevel, final long time, final double partial) {
        if (currentLevel != level) { clear(); return null; }
        if (state == null) return null;
        double age = age(time, partial);
        if (age >= state.profile().totalImpactLifetimeTicks()) { clear(); return null; }
        return new Sample(state, age);
    }

    public static boolean isPreview(final UUID id) {
        return state != null && state.warheadId().equals(id);
    }

    private static double age(final long time, final double partial) {
        return Math.max(0, anchorAge + (time + partial - anchorTime) * speed);
    }

    public static void clear() {
        if (state != null) NuclearParticleCloudRenderer.resetField(state.visualSeed());
        state = null;
        level = null;
    }

    public record Sample(ImpactVisualState state, double age) { }
}
