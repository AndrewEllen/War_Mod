package com.andye.warmod.warhead.client.render;

import static org.junit.jupiter.api.Assertions.*;

import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.warhead.client.WarheadClientVisualProfiles;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class NuclearCloudGeometryTest {
    @AfterEach
    void releaseClouds() { NuclearParticleCloudRenderer.clearLevel(); }

    @Test
    void compositeCloudAvoidsDuplicateCoolingCardsAndBoundsDistantGeometry() {
        long seed = 0x434C4F55444CL;
        var profile = WarheadClientVisualProfiles.get(WarheadPayloadType.NUCLEAR, seed);
        var sources = List.of(new NuclearCloudSource.Basic(Vec3.ZERO, 300, 2.7F, seed));
        var pose = new PoseStack().last();
        var camera = new Quaternionf();
        var composite = new CountingVertices();
        NuclearParticleCloudRenderer.renderCloud(pose, composite, 300, 2.7F, profile,
            seed, WarheadMesh.Lod.NEAR, sources, camera, Vec3.ZERO);

        var split = new CountingVertices();
        NuclearParticleCloudRenderer.renderFire(pose, split, 300, 2.7F, profile,
            seed, WarheadMesh.Lod.NEAR, true, sources, camera, Vec3.ZERO);
        NuclearParticleCloudRenderer.renderFire(pose, split, 300, 2.7F, profile,
            seed, WarheadMesh.Lod.NEAR, false, sources, camera, Vec3.ZERO);
        NuclearParticleCloudRenderer.renderSmoke(pose, split, 300, 2.7F, profile,
            seed, WarheadMesh.Lod.NEAR, sources, camera, Vec3.ZERO);
        assertTrue(composite.vertices > 4_000);
        assertTrue(composite.vertices < split.vertices,
            "Thermal transitions must not draw one cloud particle in multiple passes");

        var distant = new CountingVertices();
        NuclearParticleCloudRenderer.renderCloud(pose, distant, 300, 2.7F, profile,
            seed, WarheadMesh.Lod.FAR, sources, camera, Vec3.ZERO);
        assertTrue(distant.vertices < 5_000 * 4);
        assertTrue(distant.vertices < composite.vertices);
        assertEquals(0, distant.vertices % 4);
    }

    private static final class CountingVertices implements VertexConsumer {
        private int vertices;

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            assertTrue(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z));
            vertices++;
            return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(int color) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
