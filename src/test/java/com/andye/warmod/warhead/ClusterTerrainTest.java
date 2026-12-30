package com.andye.warmod.warhead;

import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class ClusterTerrainTest {
    @Test void cachedColumnsAreIdenticalAtEdgesAndInteriorForEveryNuclearYield() {
        for (var yield : WarheadYield.values()) {
            if (yield.payloadType() != WarheadPayloadType.NUCLEAR) continue;
            var profile = NuclearTerrainProfile.forYield(yield);
            int n = (int)Math.ceil(profile.horizontalRadius()) + 2;
            for (int z = -n; z <= n; z++) for (int x = -n; x <= n; x++)
                assertEquals(NuclearCraterPolicy.computeColumn(profile, x, z), NuclearCraterPolicy.column(profile, x, z));
        }
    }

    @Test void unionPreservesDistinctBlocksAndEmptySectionTransitions() {
        var out = new HashMap<Integer, ShortOpenHashSet>();
        WarheadPreparedCommitManager.mergeSections(out, Map.of(-2, ShortOpenHashSet.of((short)0, (short)4095)));
        WarheadPreparedCommitManager.mergeSections(out, Map.of(-2, ShortOpenHashSet.of((short)1, (short)4095),
            5, new ShortOpenHashSet()));
        assertEquals(3, out.get(-2).size());
        assertTrue(out.containsKey(5));
    }

    @Test void unseenCentralOwnerPreventsPrematureReveal() {
        var center = new Vec3(8, 70, 8);
        var footprint = WarheadFootprintCalculator.calculate(WarheadPayloadType.NUCLEAR, WarheadYield.HEAVY_NUCLEAR, center);
        var progress = new TerrainProgress(center, footprint);
        for (long packed : footprint.requiredChunks()) {
            if (packed == ChunkPos.pack(0,0)) continue;
            progress.finished(packed);
            progress.craterDone(packed);
        }
        assertFalse(progress.excavated());
        assertEquals(0, progress.completedInterior(300));
        progress.craterDone(ChunkPos.pack(0,0));
        assertTrue(progress.excavated());
        assertEquals(0, progress.completedInterior(300));
        progress.finished(ChunkPos.pack(0,0));
        assertEquals(300, progress.completedInterior(300));
    }
}
