package com.andye.warmod.fire.client;

import static org.junit.jupiter.api.Assertions.*;
import com.andye.warmod.fire.FirePhase;
import com.andye.warmod.fire.client.FireLightClusters.Candidate;
import com.andye.warmod.fire.client.FireLightClusters.Source;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class FireLightClustersTest {
    @Test void lightStrengthGrowsWithHeatAndIntensityWithinStablePhaseCaps() {
        int previous = 0;
        for (int step = 1; step <= 10; step++) {
            int emission = FireLightClusters.emission(0.65F, step / 10F, 1, FirePhase.FLAMING);
            assertTrue(emission >= previous); previous = emission;
        }
        assertTrue(FireLightClusters.emission(1, 1, 1, FirePhase.FLAMING)
            > FireLightClusters.emission(0.3F, 1, 1, FirePhase.FLAMING));
        assertEquals(15, FireLightClusters.emission(1, 1, 1, FirePhase.FLAMING));
        assertEquals(12, FireLightClusters.emission(1, 1, 1, FirePhase.IGNITION));
        assertEquals(10, FireLightClusters.emission(1, 1, 1, FirePhase.DECAYING));
    }
    @Test void thousandsOfParticlesAndDuplicateLodsStillUseOneEmitterPerSpatialGroup() {
        var candidates = new ArrayList<Candidate>();
        for (int i = 0; i < 4000; i++) candidates.add(new Candidate(new BlockPos(i % 8, 1, i % 8), 15));
        var lights = FireLightClusters.select(candidates, List.of(), Vec3.ZERO);
        assertEquals(1, lights.size());
        candidates.clear();
        for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++)
            candidates.add(new Candidate(new BlockPos(x * 8, 1, z * 8), 15));
        lights = FireLightClusters.select(candidates, List.of(), Vec3.ZERO);
        assertEquals(16, lights.size());
        assertTrue(lights.stream().allMatch(light -> Vec3.atCenterOf(light.position()).length() <= 64));
    }
    @Test void ChangingAggregatesDoNotMoveAStableEmitterOrAddTheirHeatTogether() {
        var position = new BlockPos(-3, 4, -2);
        var old = new Source(FireLightClusters.group(position), position, 15);
        var next = FireLightClusters.select(List.of(new Candidate(new BlockPos(-7, 7, -7), 13),
            new Candidate(new BlockPos(-1, 1, -1), 15)), List.of(old), Vec3.ZERO);
        assertEquals(List.of(old), next);
        assertEquals(FireLightClusters.group(new BlockPos(-8, 0, -8)), old.group());
    }
    @Test void ExtinguishedFiresAndDistantFieldsReleaseTheirSources() {
        var position = BlockPos.ZERO;
        var old = new Source(FireLightClusters.group(position), position, 15);
        assertTrue(FireLightClusters.select(List.of(), List.of(old), Vec3.ZERO).isEmpty());
        assertTrue(FireLightClusters.select(List.of(new Candidate(new BlockPos(100, 0, 0), 15)),
            List.of(), Vec3.ZERO).isEmpty());
        assertEquals(0, FireLightClusters.emission(1, 1, 1, FirePhase.SMOLDERING));
        assertEquals(0, FireLightClusters.emission(1, 1, 0.1F, FirePhase.FLAMING));
        assertEquals(0, FireLightClusters.emission(Float.NaN, 1, 1, FirePhase.FLAMING));
    }
    @Test void SmokeGlowFallsOffAndDoesNotAlterAlphaOrUnlitCloudColors() {
        var source = new Source(0, BlockPos.ZERO, 15);
        assertEquals(1, FireLightClusters.glow(source, 0.5, 0.5, 0.5));
        assertTrue(FireLightClusters.glow(source, 0.5, 5.5, 0.5)
            > FireLightClusters.glow(source, 0.5, 10.5, 0.5));
        assertEquals(0, FireLightClusters.glow(source, 0.5, 16, 0.5));
        int color = 0x60404040;
        assertEquals(color, ClientFireLighting.warmColor(color, 0));
        int lit = ClientFireLighting.warmColor(color, 1);
        assertEquals(color >>> 24, lit >>> 24);
        assertTrue((lit >>> 16 & 255) > (lit >>> 8 & 255));
        assertTrue((lit >>> 8 & 255) > (lit & 255));
    }
}
