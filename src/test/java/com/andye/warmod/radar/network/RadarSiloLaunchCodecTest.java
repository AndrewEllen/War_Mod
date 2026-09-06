package com.andye.warmod.radar.network;

import com.andye.warmod.icbm.IcbmConstants;
import com.andye.warmod.radar.*;
import com.andye.warmod.radar.display.*;
import com.andye.warmod.radar.display.network.ClientboundRadarDisplayStatePayload;
import com.andye.warmod.radar.station.RadarStationObservation;
import com.andye.warmod.warhead.WarheadPayloadType;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RadarSiloLaunchCodecTest {
    @Test void siloIgnitionAndMaximumStrategicCoastRoundTrip() {
        for (int ignition : new int[]{IcbmConstants.IGNITION_TICKS, IcbmConstants.SILO_IGNITION_TICKS})
            for (int coast : new int[]{180, 1001, IcbmConstants.MAXIMUM_COAST_TICKS}) {
                var expected = track(ignition, coast);
                var buffer = buffer();
                try {
                    RadarNetworkCodecs.writeTrack(buffer, expected);
                    assertEquals(expected, RadarNetworkCodecs.readTrack(buffer));
                    assertEquals(0, buffer.readableBytes());
                } finally { buffer.release(); }
            }
    }

    @Test void actualRadarDisplayPacketAcceptsLongRangeSiloLaunch() {
        var track = track(IcbmConstants.SILO_IGNITION_TICKS, IcbmConstants.MAXIMUM_COAST_TICKS);
        var observation = new RadarStationObservation(track.trackId(), track, new Vec3(10000,100,10000),
            new Vec3(0,1,0), new Vec3(0,100,0), 500, 0, true);
        var expected = new ClientboundRadarDisplayStatePayload(new RadarDisplaySnapshot(UUID.randomUUID(),
            Identifier.withDefaultNamespace("overworld"), BlockPos.ZERO, Direction.NORTH, 2, 2, 1000, 1000,
            true, true, RadarDisplayOfflineReason.NONE, UUID.randomUUID(), new BlockPos(5,100,0),
            500, 0, 80, 256, 500, 15, List.of(observation)));
        var buffer = buffer();
        try {
            ClientboundRadarDisplayStatePayload.STREAM_CODEC.encode(buffer, expected);
            assertEquals(expected, ClientboundRadarDisplayStatePayload.STREAM_CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }

    @Test void invalidDurationsStillFailInsteadOfWeakeningPacketValidation() {
        for (var track : List.of(track(0,180), track(IcbmConstants.SILO_IGNITION_TICKS+1,180),
                track(20,0), track(20,IcbmConstants.MAXIMUM_COAST_TICKS+1))) {
            var buffer = buffer();
            try {
                RadarNetworkCodecs.writeTrack(buffer, track);
                assertThrows(IllegalArgumentException.class, () -> RadarNetworkCodecs.readTrack(buffer));
            } finally { buffer.release(); }
        }
    }

    private static RadarTrackSnapshot track(int ignition, int coast) {
        var plan = new RadarCarrierPlanSnapshot(new Vec3(10000,100,10000), new Vec3(10000,500,10000),
            new Vec3(0,500,0), new Vec3(0,100,0), 500, ignition, IcbmConstants.BOOST_TICKS, coast, 42);
        return new RadarTrackSnapshot(UUID.randomUUID(), RadarTrackKind.ICBM, UUID.randomUUID(), "Operator",
            Optional.of(WarheadPayloadType.CONVENTIONAL), Optional.empty(), RadarTrackPhase.IGNITION,
            Optional.of(plan), List.of(), Optional.empty());
    }

    private static RegistryFriendlyByteBuf buffer() { return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY); }
}
