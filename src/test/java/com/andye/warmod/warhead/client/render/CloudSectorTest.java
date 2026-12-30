package com.andye.warmod.warhead.client.render;

import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.warhead.WarheadYield;
import com.andye.warmod.warhead.client.ImpactVisualState;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class CloudSectorTest {
    @Test void aChainOfOverlappingImpactsDoesNotLoseTheFarEndOrDoubleCountItsMiddle() {
        var left = impact(0);
        var middle = impact(70);
        var right = impact(140);
        var groups = WarheadWorldRenderer.cloudGroups(List.of(left, middle, right), null, 60, 0);
        assertEquals(2, groups.size());
        assertEquals(2, groups.get(left.warheadId()).sources().size());
        assertEquals(1, groups.get(right.warheadId()).sources().size());
    }

    private static ImpactVisualState impact(int x) {
        return new ImpactVisualState(new UUID(0, x), new Vec3(x, 64, 0), 10L, x,
            WarheadPayloadType.NUCLEAR, WarheadYield.STRATEGIC_NUCLEAR.visualScale());
    }

    @Test void octantInterpolationIsContinuousAroundTheCap() {
        for (int i = -65536; i <= 65536; i++) {
            double a = Math.PI * i / 65536;
            float x = (float)Math.cos(a), z = (float)Math.sin(a);
            assertEquals((Math.atan2(z, x) + Math.PI) * 32 / Math.PI,
                NuclearParticleCloudRenderer.billowSector(x, z), 0.00001);
        }
    }
}
