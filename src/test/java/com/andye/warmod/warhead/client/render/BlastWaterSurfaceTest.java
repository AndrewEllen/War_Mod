package com.andye.warmod.warhead.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.andye.warmod.warhead.WarheadVisualMath;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class BlastWaterSurfaceTest {
    @Test
    void wakeArrivesAtBothPressureCrossingsAndSettles() {
        var source = new Vec3(0, 0, -1199);
        double scale = 1.31F;
        double reach = WarheadVisualMath.nuclearReturnWaveMaximumRadius(scale);
        double first = source.length() / WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
        double second = WarheadVisualMath.nuclearReturnWaveArrivalTicks(source.length(), scale);
        assertNull(BlastWaterSurface.pulse(source, 1, (float)scale, reach, true));
        for (double t : new double[]{first, second}) {
            var pulse = BlastWaterSurface.pulse(source, t, (float)scale, reach, true);
            assertNotNull(pulse);
            assertEquals(t == first, pulse.speed() > 0);
            assertEquals(0, pulse.ageAt(source.length()), 0.001);
            var wake = BlastWaterSurface.pulse(source, t + 12, (float)scale, reach, true);
            assertEquals(12, wake.ageAt(source.length()), 0.001);
            assertNull(BlastWaterSurface.pulse(source, t + 55, (float)scale, reach, true));
        }
    }

    @Test
    void conventionalWakeIsLocalAndHasNoReturn() {
        var source = new Vec3(0, 0, 110);
        assertNotNull(BlastWaterSurface.pulse(source, 8, 0.4F, 128, false));
        assertNull(BlastWaterSurface.pulse(source, 80, 0.4F, 128, false));
        assertNull(BlastWaterSurface.pulse(source.scale(4), 28, 0.4F, 128, false));
    }
}
