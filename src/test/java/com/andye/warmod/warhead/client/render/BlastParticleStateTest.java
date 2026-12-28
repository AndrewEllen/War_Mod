package com.andye.warmod.warhead.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.andye.warmod.particle.WorldEffectParticles;
import java.util.ArrayList;
import java.util.List;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

final class BlastParticleStateTest {
    @Test
    void differentBlastSourcesShareOneSortAndKeepTheirCapturedWorldPoses() {
        var state = new WorldEffectParticles(new Quaternionf());
        var stack = new PoseStack();
        for (float z : new float[]{-2, -12, -6}) {
            stack.pushPose();
            stack.translate(0, 0, z);
            state.add(stack, (pose, buffer) -> {
                for (int corner = 0; corner < 4; corner++)
                    buffer.addVertex(pose, 0, 0, 0).setColor(-1).setUv(0, 0).setLight(0xF000F0);
            });
            stack.popPose();
        }
        stack.translate(0, 0, 1000);
        var layer = state.layers().iterator().next();
        assertTrue(layer.translucent(), "Clouds must route to the post-water native particle stage");
        var capture = new Capture();
        state.buildLayer(layer, capture);
        assertEquals(List.of(-12.0F, -6.0F, -2.0F), capture.depths);
    }

    @Test
    void surfaceFireAndNuclearSmokeShareTheSameNativeLayerAndDepthOrder() {
        var state = new WorldEffectParticles(new Quaternionf());
        var pose = new PoseStack().last();
        state.add(pose, WorldEffectParticles.BLAST, (p, buffer) -> {
            for (int corner = 0; corner < 4; corner++)
                buffer.addVertex(0, 0, -3).setUv(0, 0).setColor(-1).setLight(0xF000F0);
        });
        state.add(pose, WorldEffectParticles.FLAME, (p, buffer) -> {
            for (int corner = 0; corner < 4; corner++)
                buffer.addVertex(0, 0, -9).setUv(0, 0).setColor(-1).setLight(0xF000F0);
        });
        assertEquals(1, state.layers().size());
        var capture = new Capture();
        state.buildLayer(state.layers().iterator().next(), capture);
        assertEquals(List.of(-9F, -3F), capture.depths);
    }

    private static final class Capture implements VertexConsumer {
        private int vertices;
        final List<Float> depths = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            if (vertices++ % 4 == 0) depths.add(z);
            return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(int argb) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
