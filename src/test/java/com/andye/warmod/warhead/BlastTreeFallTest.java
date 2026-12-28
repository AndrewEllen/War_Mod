package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.*;
import net.minecraft.core.Direction;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

final class BlastTreeFallTest {
    @Test void trunkFallsAwayAndLandsOnVoxelCenters() {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            assertEquals(d, BlastTreeFall.away(d.getStepX(), d.getStepZ()));
            for (int i = 1; i <= 10; i++) {
                var initial = center(d, i, 0);
                var landed = center(d, i, 1);
                assertEquals(i + 0.5, initial.y, 0.0001);
                assertEquals(0.5, landed.y, 0.0001);
                assertEquals(i * d.getStepX(), landed.x, 0.0001);
                assertEquals(i * d.getStepZ(), landed.z, 0.0001);
                assertEquals(1, center(d, i, 0.4).distance(center(d, i + 1, 0.4)), 0.0001);
            }
        }
    }

    private static Vector3f center(Direction d, int i, double progress) {
        return BlastTreeFall.pose(d, i, progress).getMatrix().transformPosition(new Vector3f(0.5f));
    }
}
