package com.andye.warmod.civildefence.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;

/** Generated from the rotor group in civil_defence/air_raid_siren.bbmodel. */
final class SirenRotorMesh {
    private static final float[][] CUBES = {
        {1.80000F, 8.00000F, 7.00000F, 4.20000F, 10.00000F, 9.00000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {1.80000F, 7.50000F, 7.50000F, 4.20000F, 8.00000F, 8.50000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {1.80000F, 10.00000F, 7.50000F, 4.20000F, 10.50000F, 8.50000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {1.80000F, 8.50000F, 6.50000F, 4.20000F, 9.50000F, 7.00000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {1.80000F, 8.50000F, 9.00000F, 4.20000F, 9.50000F, 9.50000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {1.95000F, 6.00000F, 7.50000F, 4.05000F, 7.50000F, 8.50000F, 97.00000F, 1.00000F, 127.00000F, 31.00000F},
        {1.95000F, 10.50000F, 7.50000F, 4.05000F, 12.00000F, 8.50000F, 97.00000F, 1.00000F, 127.00000F, 31.00000F},
        {1.95000F, 8.50000F, 5.00000F, 4.05000F, 9.50000F, 6.50000F, 97.00000F, 1.00000F, 127.00000F, 31.00000F},
        {1.95000F, 8.50000F, 9.50000F, 4.05000F, 9.50000F, 11.00000F, 97.00000F, 1.00000F, 127.00000F, 31.00000F},
        {0.60000F, 8.50000F, 7.50000F, 1.10000F, 9.50000F, 8.50000F, 33.00000F, 1.00000F, 63.00000F, 31.00000F},
        {11.80000F, 8.00000F, 7.00000F, 14.20000F, 10.00000F, 9.00000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {11.80000F, 7.50000F, 7.50000F, 14.20000F, 8.00000F, 8.50000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {11.80000F, 10.00000F, 7.50000F, 14.20000F, 10.50000F, 8.50000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {11.80000F, 8.50000F, 6.50000F, 14.20000F, 9.50000F, 7.00000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {11.80000F, 8.50000F, 9.00000F, 14.20000F, 9.50000F, 9.50000F, 65.00000F, 1.00000F, 95.00000F, 31.00000F},
        {11.95000F, 6.00000F, 7.50000F, 14.05000F, 7.50000F, 8.50000F, 97.00000F, 1.00000F, 127.00000F, 31.00000F},
        {11.95000F, 10.50000F, 7.50000F, 14.05000F, 12.00000F, 8.50000F, 97.00000F, 1.00000F, 127.00000F, 31.00000F},
        {11.95000F, 8.50000F, 5.00000F, 14.05000F, 9.50000F, 6.50000F, 97.00000F, 1.00000F, 127.00000F, 31.00000F},
        {11.95000F, 8.50000F, 9.50000F, 14.05000F, 9.50000F, 11.00000F, 97.00000F, 1.00000F, 127.00000F, 31.00000F},
        {14.90000F, 8.50000F, 7.50000F, 15.40000F, 9.50000F, 8.50000F, 33.00000F, 1.00000F, 63.00000F, 31.00000F},
        {1.10000F, 8.70000F, 7.70000F, 14.90000F, 9.30000F, 8.30000F, 33.00000F, 1.00000F, 63.00000F, 31.00000F}
    };
    private static final int[] VISIBLE_FACES = {63, 47, 31, 61, 62, 47, 31, 61, 62, 63, 63, 47, 31, 61, 62, 47, 31, 61, 62, 63, 51};
    private static final int[][] FACES = {
        {1,0,3,2, 0,0,-1}, {4,5,6,7, 0,0,1},
        {0,4,7,3, -1,0,0}, {5,1,2,6, 1,0,0},
        {3,7,6,2, 0,1,0}, {0,1,5,4, 0,-1,0}
    };
    private static final float[][][] VERTICES = vertices();
    private SirenRotorMesh() { }
    private static float[][][] vertices() {
        float[][][] vertices = new float[CUBES.length][][];
        for (int i=0; i<CUBES.length; i++) {
            float[] c = CUBES[i];
            vertices[i] = new float[][] {{c[0],c[1],c[2]}, {c[3],c[1],c[2]}, {c[3],c[4],c[2]}, {c[0],c[4],c[2]},
                {c[0],c[1],c[5]}, {c[3],c[1],c[5]}, {c[3],c[4],c[5]}, {c[0],c[4],c[5]}};
        }
        return vertices;
    }
    static void render(PoseStack.Pose pose, VertexConsumer buffer, int light) {
        for (int index=0; index<CUBES.length; index++) {
            float[] c = CUBES[index];
            float[][] p = VERTICES[index];
            for (int face = 0; face < FACES.length; face++) {
                if ((VISIBLE_FACES[index] & (1 << face)) == 0) continue;
                int[] f = FACES[face];
                for (int i = 0; i < 4; i++) {
                float[] v = p[f[i]];
                float u = (i == 0 || i == 3 ? c[6] : c[8]) / 128;
                float t = (i < 2 ? c[9] : c[7]) / 128;
                buffer.addVertex(pose, (v[0]-8)/16, (v[1]-9)/16, (v[2]-8)/16)
                    .setColor(255,255,255,255).setUv(u,t).setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(light).setNormal(pose, f[4], f[5], f[6]);
                }
            }
        }
    }
}
