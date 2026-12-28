package com.andye.warmod.fire.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.andye.warmod.particle.SortedParticleQuads;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.joml.Quaternionf;
import org.joml.Matrix4f;

final class SortedFireQuadsTest {
    @Test
    void LightingSamplesOncePerQuadAndPreservesDepthMaterialAlphaAndLight() {
        var source = new SortedParticleQuads();
        source.textureTile(4);
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(corner % 2, corner / 2, -3).setUv(0, 0)
                .setColor(0x60404040).setLight(0xA000A0);
        int[] samples = {0};
        var lighting = new SortedParticleQuads.Lighting() {
            public float glow(float x, float y, float z, float material) {
                samples[0]++;
                assertEquals(0.5F, x); assertEquals(0.5F, y);
                assertEquals(-3, z); assertEquals(4, material);
                return 1;
            }
            public int shade(int color, float glow) {
                return com.andye.warmod.fire.client.ClientFireLighting.warmColor(color, glow);
            }
        };
        var target = new CapturedVertices();
        source.writeTo(target, lighting);
        assertEquals(1, samples[0]);
        assertEquals(List.of(-3F), target.depths);
        assertEquals(List.of(4F), target.materials);
        assertEquals(List.of(0xA000A0), target.lights);
        assertEquals(0x60, target.colours.getFirst() >>> 24);
    }
    @Test
    void flashCoversTheNearFaceOfTheCloudWithoutMovingItsTerrainDepth() {
        var source = new SortedParticleQuads();
        source.reset(new Quaternionf());
        source.textureTile(com.andye.warmod.particle.WorldEffectParticles.GLARE);
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(0, 0, -65).setUv(0, 0).setColor(0xFFFFFFFF).setLight(0xF000F0);
        source.textureTile(0);
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(0, 0, -20).setUv(0, 0).setColor(0xFF552211).setLight(0xA000A0);
        var target = new CapturedVertices();
        source.writeTo(target);
        assertEquals(List.of(-20F, -65F), target.depths);
        assertEquals(List.of(0F, 8F), target.materials);
    }

    @Test
    void blastSmokeInFrontOfSurfaceFlamesWinsRegardlessOfEmitterSubmissionOrder() {
        var source = new SortedParticleQuads();
        source.reset(new Quaternionf());
        source.textureTile(0); // nuclear smoke, submitted by the explosion renderer
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(0, 0, -3).setUv(0, 0).setColor(0xE0404040).setLight(0xA000A0);
        source.textureTile(2); // flame, submitted later by the surface renderer
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(0, 0, -9).setUv(0, 0).setColor(0xFFFFAA10).setLight(0xF000F0);
        source.textureTile(4); // still farther surface smoke
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(0, 0, -12).setUv(0, 0).setColor(0x80404040).setLight(0x900090);
        var target = new CapturedVertices();
        source.writeTo(target);
        assertEquals(List.of(-12F, -9F, -3F), target.depths);
        assertEquals(List.of(4F, 2F, 0F), target.materials);
        assertEquals(List.of(0x80404040, 0xFFFFAA10, 0xE0404040), target.colours);
    }
    @Test
    void foregroundFlamesAndSmokeSortTogetherWithoutLosingMaterialOrLight() {
        var source = new SortedParticleQuads();
        quad(source, 2, false, 0xFFCC2200, 0xF000F0);
        quad(source, 12, true, 0x80444444, 0x900090);
        quad(source, 6, false, 0xFFFFAA00, 0xF000F0);
        var target = new CapturedVertices();
        source.writeTo(target);
        assertEquals(List.of(12.0F, 6.0F, 2.0F), target.depths);
        assertEquals(List.of(2.0F, 0.0F, 0.0F), target.materials);
        assertEquals(List.of(0x80444444, 0xFFFFAA00, 0xFFCC2200), target.colours);
        assertEquals(List.of(0x900090, 0xF000F0, 0xF000F0), target.lights);
    }

    @Test
    void reusingScratchSpaceCannotReplayOldCards() {
        var source = new SortedParticleQuads();
        for (int index = 0; index < 2_000; index++) quad(source, index + 1, true, -1, 0);
        source.writeTo(new CapturedVertices());
        source.reset();
        quad(source, 3, false, -1, 0);
        var target = new CapturedVertices();
        source.writeTo(target);
        assertEquals(List.of(3.0F), target.depths);
        assertEquals(List.of(0.0F), target.materials);
    }

    @Test
    void obliqueNearCardsSortByViewDepthRatherThanRadialDistance() {
        var source = new SortedParticleQuads();
        source.reset(new Quaternionf());
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(20, 0, -2).setUv(0, 0).setColor(-1).setLight(0);
        quad(source, -12, true, -1, 0);
        var target = new CapturedVertices();
        source.writeTo(target);
        assertEquals(List.of(-12.0F, -2.0F), target.depths);
    }

    @Test
    void affinePoseTransformMatchesTranslatedScaledParticlePosition() {
        var source = new SortedParticleQuads();
        var transform = new Matrix4f().translation(3, 5, 7).scale(2, 3, 4);
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(transform, 1, 2, 3).setUv(0, 0).setColor(-1).setLight(0);
        var target = new CapturedVertices();
        source.writeTo(target);
        assertEquals(List.of(19.0F), target.depths);
    }

    @Test
    void packedSortHandlesSignedDepthsAndKeepsEqualDepthMaterialsStable() {
        var source = new SortedParticleQuads();
        source.reset(new Quaternionf());
        var indices = new ArrayList<Integer>();
        var positions = new ArrayList<Float>();
        for (int index = 0; index < 4096; index++) {
            float z = ((index * 1259) % 137 - 68) * 0.5F;
            indices.add(index); positions.add(z);
            quad(source, z, index % 2 == 0, 0xFF000000 | index, index);
        }
        indices.sort((a, b) -> Float.compare(positions.get(a), positions.get(b)));
        var target = new CapturedVertices();
        source.writeTo(target);
        assertEquals(indices.stream().map(positions::get).toList(), target.depths);
        assertEquals(indices.stream().map(i -> 0xFF000000 | i).toList(), target.colours);
        assertEquals(indices, target.lights);
        assertEquals(indices.stream().map(i -> i % 2 == 0 ? 2.0F : 0.0F).toList(), target.materials);
    }

    private static void quad(SortedParticleQuads source, float z, boolean smoke, int colour, int light) {
        source.textureTile(smoke ? 2.0F : 0.0F);
        for (int corner = 0; corner < 4; corner++)
            source.addVertex(0, 0, z).setUv(0, 0).setColor(colour).setLight(light);
    }

    private static final class CapturedVertices implements VertexConsumer {
        private int vertices;
        private final List<Float> depths = new ArrayList<>(), materials = new ArrayList<>();
        private final List<Integer> colours = new ArrayList<>(), lights = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            if (vertices++ % 4 == 0) depths.add(z);
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) {
            if (vertices % 4 == 1) materials.add(u);
            return this;
        }
        @Override public VertexConsumer setColor(int colour) {
            if (vertices % 4 == 1) colours.add(colour);
            return this;
        }
        @Override public VertexConsumer setUv2(int u, int v) {
            if (vertices % 4 == 1) lights.add(u | v << 16);
            return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
