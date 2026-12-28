package com.andye.warmod.radar;

import com.andye.warmod.warhead.WarheadPayloadType;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

public record RadarTerminalPlanSnapshot(UUID warheadId, int clusterIndex, int clusterCount,
    Vec3 startPosition, Vec3 targetPosition, long launchGameTime, int flightTicks,
    long visualSeed, WarheadPayloadType payloadType, Vec3 inheritedVelocity) {
    public RadarTerminalPlanSnapshot(UUID id, Vec3 start, Vec3 target, long time, int ticks, long seed) {
        this(id, 0, 1, start, target, time, ticks, seed, WarheadPayloadType.CONVENTIONAL, Vec3.ZERO);
    }

    public RadarTerminalPlanSnapshot(UUID id, int index, int count, Vec3 start, Vec3 target,
        long time, int ticks, long seed, WarheadPayloadType type) {
        this(id, index, count, start, target, time, ticks, seed, type, Vec3.ZERO);
    }
}
