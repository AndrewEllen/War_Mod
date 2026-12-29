package com.andye.warmod.warhead.client.render;

import java.util.Arrays;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Conservative front-to-back visibility for the tagged nuclear material.
 * Each cell stores an upper bound on remaining transmission across its ENTIRE
 * area. The hardware still sorts and blends surviving sprites in the usual
 * order. No framebuffer writes or previous-frame visibility are involved.
 */
final class CloudOpacity {
    private static final int NX = 32, NY = 18;
    private static final int CELLS = NX * NY;
    // Photon uses HDR colour and weighted fog distance. Require more opacity
    // than the LDR reference, including margin for half-precision blending.
    private static final float CLOSED = 1.0F / 65536;
    private final float[] transmission = new float[CELLS];
    private final float[] depth = new float[CELLS];
    private final int[] closed = new int[NY];
    private float dx, dy, halfX, halfY, range;
    private int covered;

    // Use the camera basis used to generate the sprites, including roll.
    // Bound all four corner rays in slope space; perspective offsets, bob
    // and asymmetric frusta must not shrink the tested viewport.
    boolean begin(Matrix4f clip, Vector3f right, Vector3f up, Vector3f normal, float range) {
        if (!(range > 6)) return false;
        Matrix4f inverse = new Matrix4f(clip).invert();
        Vector4f ray = new Vector4f();
        float x = 0, y = 0;
        for (int i = 0; i < 4; i++) {
            inverse.transform(ray.set((i & 1) * 2 - 1, (i & 2) - 1, 0.5F, 1));
            float d = -normal.dot(ray.x, ray.y, ray.z);
            if (!(d > 0 && ray.w > 0)) return false;
            x = Math.max(x, Math.abs(right.dot(ray.x, ray.y, ray.z) / d));
            y = Math.max(y, Math.abs(up.dot(ray.x, ray.y, ray.z) / d));
        }
        if (!(x > 0 && x < 5 && y > 0 && y < 4)) return false;
        reset(x * 1.05F + 0.02F, y * 1.05F + 0.02F, range);
        return true;
    }

    void reset(float extentX, float extentY, float limit) {
        halfX = extentX / NX;
        halfY = extentY / NY;
        dx = 2 * halfX;
        dy = 2 * halfY;
        range = limit;
        Arrays.fill(transmission, 1);
        Arrays.fill(closed, 0);
        Arrays.fill(depth, 0);
        covered = 0;
    }

    static float minimumOpacity(float radius, int alpha) {
        // blast_particle.glsl tag 2. Each coordinate is snapped to a
        // cell centre (sqrt(2)/30 maximum displacement). Rotation does
        // not change the Euclidean radius. Texture alpha may be zero.
        float r = radius + 0.051F;
        float f = (r * r - 0.22F) / 0.73F;
        if (f >= 1) return 0;
        f = Math.max(f, 0);
        float a = Math.min(1, alpha * (1.45F / 255)) * 0.479F * (1 - f * f * (3 - 2 * f));
        return a > 0.026F ? a - 0.001F : 0;
    }

    // Only fully covered cells can close. A near-plane intersection,
    // tiny sprite or offscreen centre is never proof of coverage by itself.
    void cover(float x, float y, float z, float radius, int alpha) {
        if (!(z > 0.2F && radius > 0 && alpha > 9) || covered == CELLS) return;
        float rx = radius / z, ry = rx;
        if (rx <= halfX || ry <= halfY) return;
        x /= z;
        y /= z;
        int x0 = Math.max(0, (int)((x - rx) / dx + NX / 2));
        int y0 = Math.max(0, (int)((y - ry) / dy + NY / 2));
        int x1 = Math.min(NX - 1, (int)((x + rx) / dx + NX / 2));
        int y1 = Math.min(NY - 1, (int)((y + ry) / dy + NY / 2));
        for (int row = y0; row <= y1; row++) {
            if (closed[row] == -1) continue;
            float farY = Math.abs((row - NY / 2) * dy + halfY - y) + halfY;
            float v = farY / ry;
            for (int col = x0; col <= x1; col++) {
                if ((closed[row] & (1 << col)) != 0) continue;
                float farX = Math.abs((col - NX / 2) * dx + halfX - x) + halfX;
                float u = farX / rx;
                float a = minimumOpacity((float)Math.sqrt(u * u + v * v), alpha);
                if (a == 0) continue;
                float sx = (Math.abs(col + 0.5F - NX / 2) + 0.5F) * dx;
                float sy = (Math.abs(row + 0.5F - NY / 2) + 0.5F) * dy;
                if (z * z * (1 + sx * sx + sy * sy) > range * range) continue;
                int cell = row * NX + col;
                depth[cell] = Math.max(depth[cell], z);
                if ((transmission[cell] *= 1 - a) < CLOSED) {
                    closed[row] |= 1 << col;
                    covered++;
                }
            }
        }
    }

    int closedCells() { return covered; }

    boolean hidden(float x, float y, float z, float radius) {
        if (covered == 0 || z <= 6 || !(radius > 0)) return false;
        // Round outwards and include both boundary tiles. Keep fully
        // offscreen cases here for the normal frustum test.
        float rx = radius * 1.01F + 0.01F, ry = rx + 0.01F;
        int x0 = Math.max(0, (int)Math.floor((x - rx) / (z * dx) + NX / 2));
        int x1 = Math.min(NX - 1, (int)Math.floor((x + rx) / (z * dx) + NX / 2));
        int y0 = Math.max(0, (int)Math.floor((y - ry) / (z * dy) + NY / 2));
        int y1 = Math.min(NY - 1, (int)Math.floor((y + ry) / (z * dy) + NY / 2));
        if (x1 < x0 || y1 < y0) return false;
        int bits = (-1 << x0) & (-1 >>> (31 - x1));
        for (int row = y0; row <= y1; row++) {
            if ((closed[row] & bits) != bits) return false;
            // If terrain clips the front card it must clip the rear one
            // too. At <= 96 blocks the LOD fade spans at most four blocks.
            for (int i = row * NX + x0; i <= row * NX + x1; i++)
                if (z < depth[i] + 6) return false;
        }
        return true;
    }
}
