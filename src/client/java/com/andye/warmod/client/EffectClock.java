package com.andye.warmod.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Flight, impact, tracer and sound cues share one presentation timeline.
 * The world clock is periodically set from network time, which can repeat or
 * skip several ticks. Integrate the frame delta and pay back the difference
 * gradually. Only the server decides when a missile hits or is removed.
 */
public final class EffectClock {
    private static final EffectClock CLOCK = new EffectClock();
    private static ClientLevel activeLevel;
    private double time = Double.NaN;

    public static void register() {
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> reset(level));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset(null));
        LevelExtractionEvents.END_EXTRACTION.register(context -> {
            var level = context.level();
            if (level != activeLevel) reset(level);
            if (level == null) return;
            var delta = context.deltaTracker();
            var rate = level.tickRateManager();
            CLOCK.advance(level.getGameTime(), delta.getGameTimeDeltaPartialTick(true),
                delta.getGameTimeDeltaTicks(), Minecraft.getInstance().isPaused(),
                rate.isFrozen(), rate.isSteppingForward());
        });
    }

    private static void reset(ClientLevel level) {
        activeLevel = level;
        CLOCK.time = Double.NaN;
    }

    // A launch packet or sound can arrive before the first world frame.
    public static double now(ClientLevel level) {
        if (level != activeLevel || Double.isNaN(CLOCK.time)) return level.getGameTime();
        return CLOCK.time;
    }

    public static long tick(ClientLevel level) {
        return (long) now(level);
    }

    double advance(long tick, double partial, double elapsed, boolean paused,
                   boolean frozen, boolean stepping) {
        double observed = tick + (frozen ? 0 : partial);
        if (Double.isNaN(time)) return time = observed;
        if (paused) return time;
        if (frozen) {
            if (stepping) time = Math.max(time, observed);
            return time;
        }
        if (elapsed <= 0) return time;

        double error = observed - (time + elapsed);
        // Settle small corrections over roughly half a second. A long server
        // stall can slow or hold a flight, but never reverse it or race ahead.
        double adjustment = error * -Math.expm1(-elapsed / 10.0);
        double step = elapsed + Math.clamp(adjustment, -0.2 * elapsed, 0.2 * elapsed);
        time = Math.max(time, Math.min(time + step, observed + 16));
        return time;
    }
}
