package com.andye.warmod.radar.station;

import com.andye.warmod.WarMod;
import com.andye.warmod.block.entity.RadarStationBlockEntity;
import com.andye.warmod.radar.RadarTrackKind;
import com.andye.warmod.radar.RadarTrackingService;
import com.andye.warmod.radar.station.network.RadarStationNetworking;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

public final class RadarStationTrackingService {
    private RadarStationTrackingService() { }

    public static void tick(ServerLevel level) {
        long now = level.getGameTime();
        if ((now & 1L) != 0) return;
        var stations = RadarStationSavedData.get(level);
        if (stations.size() == 0) return;

        var telemetry = RadarTrackingService.currentTelemetry(level, now);
        Set<UUID> active = new HashSet<>();
        for (var track : telemetry) active.add(track.trackId());

        for (var record : stations.records()) {
            // Looking up a block entity in a distant saved station can synchronously load its chunk.
            if (!level.hasChunkAt(record.centre())
                || !(level.getBlockEntity(record.centre()) instanceof RadarStationBlockEntity station)
                || !station.radarId().equals(record.radarId())) continue;

            double previous = RadarSweepMath.angleDegrees(now - 2, station.phaseOffset());
            double current = RadarSweepMath.angleDegrees(now, station.phaseOffset());
            List<RadarStationObservation> fresh = new ArrayList<>();
            boolean changed = false;
            Vec3 centre = Vec3.atCenterOf(record.centre());
            for (var track : telemetry) {
                if (track.kind() == RadarTrackKind.INTERCEPTOR) continue;
                double dx = track.currentPosition().x - centre.x;
                double dz = track.currentPosition().z - centre.z;
                double range = RadarStationConstants.DETECTION_RANGE_BLOCKS;
                if (dx * dx + dz * dz > range * range) continue;
                double bearing = RadarSweepMath.bearingFrom(centre, track.currentPosition());
                if (!RadarSweepMath.crossed(previous, current, bearing, RadarStationConstants.BEAM_WIDTH_DEGREES)) continue;

                Vec3 impact = track.predictedImpactPosition();
                double ix = impact.x - centre.x;
                double iz = impact.z - centre.z;
                boolean threat = ix * ix + iz * iz <= station.warningRadius() * station.warningRadius();
                var observation = new RadarStationObservation(track.trackId(), track.snapshot(),
                    track.currentPosition(), track.currentVelocity(), impact, now, now, threat);
                changed |= station.observe(level, observation);
                fresh.add(observation);
                if (SharedConstants.IS_RUNNING_IN_IDE) {
                    WarMod.LOGGER.info("Radar station {} sweep detected {}: bearing={}, sweep={}",
                        station.radarId(), track.trackId(), bearing, current);
                }
            }
            changed |= station.prune(level, now, active);
            if (!fresh.isEmpty()) RadarStationNetworking.sendObservations(station, fresh);
            if (changed) RadarStationNetworking.sendState(station);
        }
    }
}
