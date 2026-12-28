package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class FlashIgnitionTest {
    @Test
    void flammableDetailsAreEligibleButWetProtectedOrDistantFuelIsNot() {
        int trim = WarheadSnapshotFlags.WOOD_DETAIL;
        assertTrue(FlashIgnition.candidate(trim, 8, 100, 0));
        assertTrue(FlashIgnition.candidate(WarheadSnapshotFlags.PLANK, 8, 100, 0));
        assertFalse(FlashIgnition.candidate(trim, 100, 100, 0));
        for (int flag : new int[] {WarheadSnapshotFlags.FLUID, WarheadSnapshotFlags.NATURAL_TREE,
                WarheadSnapshotFlags.INDESTRUCTIBLE}) {
            assertFalse(FlashIgnition.candidate(trim | flag, 8, 100, 0));
        }
        assertFalse(FlashIgnition.candidate(0, 8, 100, 0));
    }

    @Test
    void onlyOrdinaryNearbyClayIsScorchedAndItCannotStartAFire() {
        int clay = WarheadSnapshotFlags.TERRACOTTA | WarheadSnapshotFlags.COMMON_ROCK;
        assertTrue(FlashIgnition.scorchCandidate(clay, 0.61, 0));
        assertFalse(FlashIgnition.candidate(clay, 5, 100, 0));
        assertFalse(FlashIgnition.scorchCandidate(WarheadSnapshotFlags.COMMON_ROCK, 0.2, 0));
        assertFalse(FlashIgnition.scorchCandidate(clay, 0.92, 0));
        for (int flag : new int[] {WarheadSnapshotFlags.FLUID, WarheadSnapshotFlags.INDESTRUCTIBLE,
                WarheadSnapshotFlags.SEMANTIC}) {
            assertFalse(FlashIgnition.scorchCandidate(clay | flag, 0.1, 0));
        }
    }

    @Test
    void lightCannotPassThroughTheFrontWallOrAnOverhang() {
        var center = new Vec3(8.5, 3.5, 4.5);
        var light = new Vec3(0.5, 5.5, 4.5);
        assertEquals(Direction.WEST, FlashIgnition.exposedFace(center, light, pos -> false));
        assertNull(FlashIgnition.exposedFace(center, light, pos -> pos.getX() == 5));
        assertNull(FlashIgnition.exposedFace(center, light, pos -> pos.getX() == 7 || pos.getY() == 4));
        var above = center.add(0, 6, 0);
        assertEquals(Direction.UP, FlashIgnition.exposedFace(center, above, pos -> false));
        assertNull(FlashIgnition.exposedFace(center, above, pos -> pos.getY() == 4));
    }
}
