package com.andye.warmod.civildefence;

import com.andye.warmod.block.WirelessRedstoneBlock;
import com.andye.warmod.block.entity.WirelessRedstoneBlockEntity;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;

/** One simultaneous input snapshot per level tick. Only ticking, loaded radios participate. */
public final class WirelessRedstoneNetwork {
    private static final Map<ServerLevel, List<WirelessRedstoneBlockEntity>> BATCHES = new IdentityHashMap<>();
    private WirelessRedstoneNetwork() { }
    public static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(WirelessRedstoneNetwork::flush);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> BATCHES.clear());
    }
    public static void visit(ServerLevel level, WirelessRedstoneBlockEntity radio) {
        BATCHES.computeIfAbsent(level, ignored -> new ArrayList<>()).add(radio);
    }
    private static void flush(ServerLevel level) {
        List<WirelessRedstoneBlockEntity> radios = BATCHES.remove(level);
        if (radios == null) return;
        Map<String, Integer> frequencies = new HashMap<>();
        Map<WirelessRedstoneBlockEntity, Integer> inputs = new IdentityHashMap<>();
        for (var radio : radios) {
            if (radio.isRemoved() || radio.receiver()) continue;
            int signal = level.getBestNeighborSignal(radio.getBlockPos());
            inputs.put(radio, signal);
            if (!radio.frequency().isEmpty()) frequencies.merge(radio.frequency(), signal, Math::max);
        }
        for (var radio : radios) {
            if (radio.isRemoved()) continue;
            radio.setPower(radio.receiver() ? frequencies.getOrDefault(radio.frequency(), 0) : inputs.getOrDefault(radio, 0));
        }
    }
}
