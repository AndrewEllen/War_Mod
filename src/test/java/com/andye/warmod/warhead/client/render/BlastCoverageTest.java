package com.andye.warmod.warhead.client.render;

import static org.junit.jupiter.api.Assertions.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

final class BlastCoverageTest {
    @Test
    void sphereTestsUseLocalSpaceAndKeepDistantAndPartialPlumes() {
        var view = new BlastView(new Matrix4f().perspective((float)Math.PI / 2, 1, 0.1F, 100));
        assertTrue(view.visible(0, 0, -2000, 1));
        assertFalse(view.visible(0, 0, 24, 1));
        var shifted = view.at(new Vec3(11, 0, -10));
        assertTrue(shifted.visible(0, 0, 0, 2));
        assertFalse(shifted.visible(0, 0, 0, 0.1F));
        assertTrue(shifted.visible(-11, 0, 0, 0.1F));
    }

    @Test
    void independentPlumesRetainFullDensityAndStackedSlicesAreStable() {
        var coverage = new BlastOverlap();
        assertEquals(BlastOverlap.Slice.FULL, coverage.add(Vec3.ZERO, 0, 1, 2));
        assertEquals(BlastOverlap.Slice.FULL, coverage.add(new Vec3(120, 0, 0), 0, 1, 3));
        assertEquals(BlastOverlap.Slice.FULL, coverage.add(Vec3.ZERO, 24, 1, 4));
        assertEquals(BlastOverlap.Slice.FULL, coverage.add(Vec3.ZERO, 0, 3, 5));
        var second = coverage.add(Vec3.ZERO, 1, 3, -47);
        assertEquals(2, second.stride());
        assertTrue(second.first() >= 0 && second.first() < second.stride());
    }
}
