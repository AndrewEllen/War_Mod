package com.andye.warmod.warhead.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import org.joml.Quaternionf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class ConventionalCloudGeometryTest {
    @Test void smokeStartsAtTheChargeAndLosesSpeedAsItRollsOut() {
        for (float scale : new float[]{0.34F, 0.64F, 1F, 1.38F}) {
            float previous = ConventionalBlastVisualV5.skirtRadius(0, scale);
            assertEquals(0, previous);
            float velocity = Float.POSITIVE_INFINITY;
            for (int t = 1; t < 80; t++) {
                float radius = ConventionalBlastVisualV5.skirtRadius(t, scale);
                assertTrue(radius >= previous && radius - previous <= velocity + 0.00001F);
                velocity = radius - previous;
                previous = radius;
            }
        }
    }

    @AfterEach
    void clear() { ConventionalBlastVisualV5.clear(); }

    @Test
    void largerBillowsStayWithinBudgetAndDoNotReshuffleAsTheCloudCools() {
        var near = capture(250, WarheadMesh.Lod.NEAR);
        var next = capture(250.01, WarheadMesh.Lod.NEAR);
        var far = capture(250, WarheadMesh.Lod.FAR);
        assertTrue(near.positions.size() > 1000 * 3);
        assertTrue(near.positions.size() < 2000 * 4 * 3);
        assertTrue(far.positions.size() < near.positions.size());
        assertEquals(near.positions.size(), next.positions.size());
        for (int coordinate = 0; coordinate < near.positions.size(); coordinate++)
            assertEquals(near.positions.get(coordinate), next.positions.get(coordinate), 0.10F,
                "Retained billows must move continuously through cooling");
    }

    @Test
    void thermalEnvelopeGrowsFromImpactAndLocalLightDecays() {
        float r = ConventionalBlastVisualV5.expansion(0, 1);
        assertTrue(r < 0.2F);
        for (int tick = 1; tick <= 90; tick++) {
            float next = ConventionalBlastVisualV5.expansion(tick, 1);
            assertTrue(next >= r && next <= 1);
            r = next;
        }
        assertTrue(r > 0.99F);
        float flash = BlastRadiance.conventionalSky(1, 120, 1);
        assertTrue(flash > BlastRadiance.conventionalSky(1, 740, 1));
        assertTrue(flash > BlastRadiance.conventionalSky(12, 120, 1));
        assertEquals(0, BlastRadiance.conventionalSky(100, 120, 1));
        assertTrue(BlastDustField.density(180, false, 1) > 0.15F);
    }

    @Test
    void pocketsOfSootAndIncandescentGasCoexistWhileCooling() {
        for (var lod : WarheadMesh.Lod.values()) {
            var ignition = capture(9, lod);
            var rolling = capture(65, lod);
            var spent = capture(163, lod);
            assertEquals(0, ignition.soot);
            assertTrue(rolling.soot > rolling.cards / 10, lod + " lost the dark folds");
            assertTrue(rolling.hot > rolling.cards / 9, lod + " cooled the entire body together");
            assertTrue(spent.hot < rolling.hot / 4);
            assertTrue(spent.soot > spent.cards / 2);
        }
    }

    @Test
    void nearbyGasSharesTheSameEddyWithoutJumpingBetweenFrames() {
        float min = 1, max = 0;
        for (int i = 0; i < 100; i++) {
            float x = i * 0.02F;
            float soot = BlastRadiance.soot(x, 0.2F, 0.3F, 0.61F);
            min = Math.min(min, soot);
            max = Math.max(max, soot);
            assertEquals(soot, BlastRadiance.soot(x + 0.002F, 0.2F, 0.3F, 0.611F), 0.05F);
        }
        assertTrue(min < 0.1F && max > 0.9F);
    }

    private static Capture capture(double age, WarheadMesh.Lod lod) {
        var capture = new Capture();
        ConventionalBlastVisualV5.renderThermal(new PoseStack().last(), capture,
            age, 1.25F, 0x5052455649455731L, lod, new Quaternionf());
        assertEquals(0, capture.positions.size() % 12);
        return capture;
    }

    private static final class Capture implements VertexConsumer {
        final List<Float> positions = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            assertTrue(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z));
            positions.add(x); positions.add(y); positions.add(z);
            return this;
        }
        int cards, hot, soot;
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            if (positions.size() % 12 == 0 && a > 60) {
                cards++;
                if (r > 240 && g > 153) hot++;
                if (Math.max(r, Math.max(g, b)) < 75) soot++;
            }
            return this;
        }
        @Override public VertexConsumer setColor(int argb) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
