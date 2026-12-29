package com.andye.warmod.warhead.client.render;

import static org.junit.jupiter.api.Assertions.*;

import java.util.SplittableRandom;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

final class CloudOpacityTest {
    @Test
    void closeOnlyCompleteTilesAndKeepForegroundAndTerrainEdges() {
        CloudOpacity mask = new CloudOpacity();
        mask.reset(1, 1, 96);
        for (int i = 0; i < 80; i++) mask.cover(0, 0, 12, 8, 255);
        assertTrue(mask.hidden(0, 0, 22, 1));
        assertFalse(mask.hidden(0, 0, 15, 1));
        assertFalse(mask.hidden(0, 0, 11, 1));
        assertFalse(mask.hidden(0, 0, 22, 15));
        assertFalse(mask.hidden(12, 0, 22, 3));
        assertFalse(mask.hidden(0, 0, -22, 1));
        mask.reset(1, 1, 96);
        assertEquals(0, mask.closedCells());
        assertFalse(mask.hidden(0, 0, 22, 1));
    }

    @Test
    void cloudDeckNearPlaneAndDiscardedFragmentsCannotContribute() {
        CloudOpacity mask = new CloudOpacity();
        mask.reset(1, 1, 20);
        for (int i = 0; i < 200; i++) {
            mask.cover(0, 0, 0.01F, 20, 255);
            mask.cover(0, 0, 22, 50, 255);
            mask.cover(0, 0, 12, 30, 7);
            mask.cover(0, 0, 8, 0.2F, 255);
        }
        assertEquals(0, mask.closedCells());
        for (int i = 0; i < 30; i++) mask.cover(0, 0, 2, 20, 255);
        assertEquals(32 * 18, mask.closedCells());
        assertTrue(mask.hidden(0, 0, 10, 500));
        var clip = new Matrix4f().perspective(1, 1, 0.05F, 100);
        assertTrue(mask.begin(clip, new Vector3f(1,0,0), new Vector3f(0,1,0),
            new Vector3f(0,0,1), 80));
        assertEquals(0, mask.closedCells());
        assertFalse(mask.begin(clip.zero(), new Vector3f(), new Vector3f(), new Vector3f(), 80));
    }

    @Test
    void opacityBoundStaysBelowTheQuantizedShaderEvenWithZeroTextureAlpha() {
        var random = new SplittableRandom(34);
        for (int i = 0; i < 80000; i++) {
            double x = random.nextDouble(-1, 1), y = random.nextDouble(-1, 1);
            int alpha = random.nextInt(256);
            double u = (Math.floor(x * 15) + 0.5) / 15;
            double v = (Math.floor(y * 15) + 0.5) / 15;
            double f = Math.clamp((u*u + v*v - 0.22) / 0.73, 0, 1);
            double actual = Math.min(1, alpha * 1.46 / 255) * 0.48 * (1 - f*f*(3 - 2*f));
            if (actual < 0.024 || x*x + y*y > 0.99) actual = 0;
            assertTrue(CloudOpacity.minimumOpacity((float)Math.hypot(x, y), alpha) <= actual);
        }
    }

    @Test
    void heatUsesTwoVisibleSourcesAndStopsAfterCooling() {
        var view = new BlastView(new Matrix4f().perspective(1, 1, 0.05F, 1000));
        var heat = new GroundRippleRenderer.Heat[GroundRippleRenderer.MAX_HEAT];
        GroundRippleRenderer.blastHeat(heat, view, new Vec3(0,0,-500), 340, true, 3.55F);
        GroundRippleRenderer.collectHeat(heat, view, new Vec3(0,0,25), 1, 1, 1);
        GroundRippleRenderer.collectHeat(heat, view, Vec3.ZERO, 1, 1, 1);
        assertNull(heat[0]);
        GroundRippleRenderer.collectHeat(heat, view, new Vec3(0,0,-25), 1, 0.6F, 1);
        GroundRippleRenderer.blastHeat(heat, view, new Vec3(0,0,-500), 80, true, 3.55F);
        GroundRippleRenderer.blastHeat(heat, view, new Vec3(0,0,-100), 30, false, 1);
        assertTrue(heat[0].score() >= heat[1].score());
        assertTrue(heat[1].strength() > 0.6F);
    }
}
