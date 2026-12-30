package com.andye.warmod.icbm.client;

import com.andye.warmod.client.EffectClock;
import com.andye.warmod.icbm.IcbmConstants;
import com.andye.warmod.icbm.network.ClientboundIcbmGuidanceUpdatePayload;
import com.andye.warmod.icbm.network.ClientboundIcbmLaunchPayload;
import com.andye.warmod.icbm.network.ClientboundIcbmRemovePayload;
import com.andye.warmod.icbm.network.ClientboundIcbmSeparationPayload;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

public final class ClientIcbmVisualManager {
    public static final ClientIcbmVisualManager INSTANCE = new ClientIcbmVisualManager();
    private final Map<UUID, IcbmVisualState> activeMissiles = new LinkedHashMap<>();
    private final Map<UUID, SpentIcbmStageState> spentStages = new LinkedHashMap<>();
    private final Map<UUID, RetainedTrail> retainedTrails = new LinkedHashMap<>();
    private ClientLevel activeLevel;

    private ClientIcbmVisualManager() { }

    public synchronized void acceptLaunch(final ClientboundIcbmLaunchPayload payload) {
        if (!payload.isWellFormed() || !ensure(Minecraft.getInstance().level)) return;
        activeMissiles.remove(payload.missileId());
        retainedTrails.remove(payload.missileId());
        trim(activeMissiles, IcbmConstants.MAX_ACTIVE_CLIENT_ICBMS);
        activeMissiles.put(payload.missileId(), IcbmVisualState.fromPayload(payload));
        IcbmLaunchGroundSmokeManager.INSTANCE.start(activeLevel, payload.missileId(),
            payload.launchPosition(), payload.visualSeed(), payload.launchGameTime(), 1.0F,
            com.andye.warmod.icbm.client.render.IcbmLaunchGroundSmokePolicy.ICBM_LOBES);
    }

    public synchronized void acceptGuidance(final ClientboundIcbmGuidanceUpdatePayload payload) {
        if (!payload.isWellFormed() || !ensure(Minecraft.getInstance().level)) return;
        activeMissiles.computeIfPresent(payload.missileId(),
            (id, state) -> state.withGuidance(payload));
    }

    public synchronized void acceptSeparation(final ClientboundIcbmSeparationPayload payload) {
        if (!payload.isWellFormed() || !ensure(Minecraft.getInstance().level)) return;
        retire(payload.missileId());
        if (payload.deliveryMode() == com.andye.warmod.warhead.WarheadDeliveryMode.CLUSTER_FOUR)
            IcbmSeparationEffect.spawn(activeLevel, payload);
    }

    public synchronized void acceptRemove(final ClientboundIcbmRemovePayload payload) {
        if (payload.isWellFormed() && ensure(Minecraft.getInstance().level))
            retire(payload.missileId());
    }

    private void retire(final UUID id) {
        IcbmVisualState state = activeMissiles.remove(id);
        if (state == null) return;
        trim(retainedTrails, IcbmConstants.MAX_ACTIVE_CLIENT_ICBMS);
        double end = Math.min(state.flightPlan().separationTick(),
            state.elapsed(EffectClock.tick(activeLevel), 0));
        retainedTrails.put(id, new RetainedTrail(state, end));
    }

    public synchronized void tick(final Minecraft client) {
        if (!ensure(client.level)) return;
        long time = EffectClock.tick(client.level);
        for (IcbmVisualState missile : activeMissiles.values()) {
            SpentIcbmStageState stage = missile.releaseBooster(time);
            if (stage == null) continue;
            trim(spentStages, IcbmConstants.MAX_ACTIVE_SPENT_STAGES);
            spentStages.put(stage.missileId(), stage);
            if (stage.age(time, 0) < 2) IcbmSeparationEffect.release(activeLevel, stage.startPosition());
        }
        for (UUID id : activeMissiles.entrySet().stream()
            .filter(entry -> entry.getValue().expired(time)).map(Map.Entry::getKey).toList()) {
            retire(id);
        }
        spentStages.entrySet().removeIf(entry -> entry.getValue().expired(time));
        retainedTrails.entrySet().removeIf(entry -> entry.getValue().expired(time));
    }

    public synchronized Snapshot snapshot(final ClientLevel level) {
        return level != null && level == activeLevel
            ? new Snapshot(List.copyOf(activeMissiles.values()), List.copyOf(spentStages.values()),
                List.copyOf(retainedTrails.values())) : Snapshot.EMPTY;
    }

    public synchronized void clear() {
        activeMissiles.clear();
        spentStages.clear();
        retainedTrails.clear();
        IcbmLaunchGroundSmokeManager.INSTANCE.clear();
        activeLevel = null;
    }

    private boolean ensure(final ClientLevel level) {
        if (level == null) { clear(); return false; }
        if (level != activeLevel) { clear(); activeLevel = level; }
        return true;
    }

    private static <T> void trim(final Map<UUID, T> map, final int limit) {
        while (map.size() >= limit) {
            Iterator<UUID> iterator = map.keySet().iterator();
            if (!iterator.hasNext()) return;
            iterator.next();
            iterator.remove();
        }
    }

    public record RetainedTrail(IcbmVisualState state, double emissionEnd) {
        boolean expired(final long time) {
            return state.elapsed(time, 0) > emissionEnd + IcbmConstants.TRAIL_LIFETIME_TICKS;
        }
    }

    public record Snapshot(List<IcbmVisualState> missiles, List<SpentIcbmStageState> spentStages,
        List<RetainedTrail> trails) {
        private static final Snapshot EMPTY = new Snapshot(List.of(), List.of(), List.of());
    }
}
