package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class BiomeMaskParityTest {
    static { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test
    void strategicClusterMatchesEverySectionOfTheOriginalDome() {
        int[] top = new int[256];
        Arrays.fill(top, 64);
        int sections = 0;
        for (int i = 0; i < 4; i++) {
            var center = new Vec3(8 + (i == 0 ? 4.5 : i == 2 ? -4.5 : 0), 64,
                8 + (i == 1 ? 4.5 : i == 3 ? -4.5 : 0));
            var impact = new PreparedImpactSpec(new UUID(1, i), center, WarheadPayloadType.NUCLEAR,
                WarheadYield.STRATEGIC_NUCLEAR, 0x5EEDL + i * 0x9E3779B97F4A7C15L, true);
            var footprint = WarheadFootprintCalculator.calculate(impact.payload(), impact.yield(), center);
            for (long packed : footprint.requiredChunks()) {
                sections += compare(impact, footprint, ChunkPos.unpack(packed), top, -64, 319);
            }
        }
        assertEquals(33791, sections);
    }

    @Test
    void cliffsNegativeCoordinatesAndPartialBuildBoundsKeepGaps() {
        var random = new Random(78);
        for (var yield : List.of(WarheadYield.TACTICAL_NUCLEAR, WarheadYield.STRATEGIC_NUCLEAR,
                WarheadYield.HEAVY_NUCLEAR)) {
            Vec3 center = new Vec3(-16.25, -4, -32.75);
            var footprint = WarheadFootprintCalculator.calculate(yield.payloadType(), yield, center);
            int[] top = new int[256];
            for (int n = 0; n < 400; n++) {
                int min = random.nextInt(-120, -32), max = random.nextInt(256, 344);
                for (int i = 0; i < top.length; i++) {
                    top[i] = switch (random.nextInt(6)) {
                        case 0 -> min - 1;
                        case 1 -> min;
                        case 2 -> max;
                        default -> random.nextInt(min, max + 1);
                    };
                }
                var impact = new PreparedImpactSpec(new UUID(0, n), center, yield.payloadType(), yield,
                    random.nextLong(), false);
                compare(impact, footprint, new ChunkPos(random.nextInt(-24, 18), random.nextInt(-12, 9)),
                    top, min, max);
            }
        }
    }

    private static int compare(PreparedImpactSpec impact, WarheadFootprint footprint,
            ChunkPos chunk, int[] top, int min, int max) {
        int base = SectionPos.blockToSectionCoord(min);
        int count = SectionPos.blockToSectionCoord(max) - base + 1;
        var snapshot = new WarheadChunkSnapshot(chunk, 0, base, new long[count],
            min, max, 0, -1, WarheadSnapshotFeatures.BIOMES, top, top,
            new WarheadStateMetadata(new int[1], new float[1], 0), List.of(),
            new byte[count], new int[count], new long[0], new int[0]);
        // Original scalar path. Keep it independent of the compiler's lane grouping.
        long[] expected = new long[count];
        for (int column = 0; column < 256; column++) {
            int x = chunk.getMinBlockX() + (column & 15), z = chunk.getMinBlockZ() + (column >> 4);
            double dx = x + 0.5 - impact.target().x, dz = z + 0.5 - impact.target().z;
            double distance = Math.sqrt(dx * dx + dz * dz);
            long hash = impact.seed() ^ ((long)x << 32) ^ (z & 0xFFFF_FFFFL) ^ 0x42494F4D455F4544L;
            if (!NuclearBiomePolicy.survivesFeather(distance, footprint.biomeRadius(),
                    NuclearPolicyHash.unit(hash)) || top[column] < min) continue;
            int height = NuclearBiomePolicy.verticalHeight(distance, footprint.biomeRadius(),
                impact.yield().visualScale());
            if (height < 0) continue;
            for (int y = QuartPos.fromBlock(top[column] + NuclearBiomeDome.BOTTOM_OFFSET);
                    y <= QuartPos.fromBlock(top[column] + height); y++) {
                int blockY = QuartPos.toBlock(y);
                if (blockY < min || blockY > max) continue;
                int bit = (y & 3) * 16 + (QuartPos.fromBlock(z) & 3) * 4 + (QuartPos.fromBlock(x) & 3);
                expected[SectionPos.blockToSectionCoord(blockY) - base] |= 1L << bit;
            }
        }
        var sections = new ArrayList<PreparedBiomeSectionPlan>();
        for (int i = 0; i < count; i++) {
            if (expected[i] != 0) sections.add(new PreparedBiomeSectionPlan(i + base, expected[i]));
        }
        assertEquals(sections, WarheadPlanCompiler.compileBiomes(impact, footprint, snapshot), chunk::toString);
        return sections.size();
    }
}
