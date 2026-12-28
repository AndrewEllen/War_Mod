package com.andye.warmod.fire.client.render;

import java.util.Arrays;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

/** Bounds actual screen coverage, including close cards that fill the view. */
final class FireFrameBudget {
    enum Material { FLAME, SMOKE, EMBER }
    private static final int COLUMNS = 32, ROWS = 18;
    private final Matrix4f projection, view;
    private final FrustumIntersection frustum;
    private final float[][] coverage = new float[3][COLUMNS * ROWS];
    private final float[] surfaceCoverage = new float[COLUMNS * ROWS];
    private final int[] accepted = new int[3];
    private final int[] candidates = new int[3];
    private final int[] limits;
    private int offscreen, overlap;

    FireFrameBudget(Matrix4f projection, Matrix4f view, double quality) {
        this.projection = projection == null ? new Matrix4f() : new Matrix4f(projection);
        this.view = view == null ? new Matrix4f() : new Matrix4f(view);
        frustum = new FrustumIntersection(new Matrix4f(this.projection).mul(this.view));
        double scale = Math.sqrt(Math.max(0.25, Math.min(4, quality)));
        limits = new int[] {(int)(4096 * scale), (int)(2048 * scale), (int)(384 * scale)};
    }

    void reset() {
        for (float[] layer : coverage) Arrays.fill(layer, 0);
        Arrays.fill(surfaceCoverage, 0);
        Arrays.fill(accepted, 0); Arrays.fill(candidates, 0); offscreen = overlap = 0;
    }
    /** Bound rejected-particle work before wind lookup, trigonometry or vertices. */
    boolean prepare(Material material) {
        int layer = material.ordinal();
        return accepted[layer] < limits[layer] && candidates[layer]++ < limits[layer] * 3;
    }
    boolean accept(double x, double y, double z, float radius, float aspect, Material material) {
        return accept(x, y, z, radius, aspect, material, 1,
            material == Material.FLAME ? 0.45F : 1.0F);
    }

    boolean accept(double x, double y, double z, float radius, float aspect,
        Material material, int quads, float silhouette) {
        return accept(x, y, z, radius, aspect, material, quads, silhouette, false);
    }

    boolean accept(double x, double y, double z, float radius, float aspect,
        Material material, int quads, float silhouette, boolean surface) {
        float bound = radius * (float)Math.sqrt(1 + aspect * aspect);
        if (!frustum.testSphere((float)x, (float)y, (float)z, bound)) {
            offscreen++; return false;
        }
        float vx = (float)(view.m00() * x + view.m10() * y + view.m20() * z + view.m30());
        float vy = (float)(view.m01() * x + view.m11() * y + view.m21() * z + view.m31());
        float vz = (float)(view.m02() * x + view.m12() * y + view.m22() * z + view.m32());
        float w = projection.m03() * vx + projection.m13() * vy + projection.m23() * vz + projection.m33();
        // Camera-facing cards have constant view depth, even when their bounds
        // intersect the near plane. A card behind the eye contributes no pixels.
        if (w <= 0.01F) { offscreen++; return false; }
        float px = (projection.m00() * vx + projection.m10() * vy + projection.m20() * vz + projection.m30()) / w;
        float py = (projection.m01() * vx + projection.m11() * vy + projection.m21() * vz + projection.m31()) / w;
        // The shader masks the corners. Charge the visible ellipse without
        // inflating the transparent margins to a full diagonal.
        float factor = material == Material.EMBER ? 1.42F : 1.06F;
        float rx = Math.abs(projection.m00()) * radius * factor / w;
        float ry = Math.abs(projection.m11()) * radius * aspect * factor / w;
        return acceptRectangle((px - rx + 1) * 0.5F, (py - ry + 1) * 0.5F,
            (px + rx + 1) * 0.5F, (py + ry + 1) * 0.5F, material, quads, silhouette, surface);
    }

    boolean acceptRectangle(float left, float bottom, float right, float top, Material material) {
        return acceptRectangle(left, bottom, right, top, material, 1,
            material == Material.FLAME ? 0.45F : 1.0F);
    }

    /** Joined tongue segments reserve geometry together and charge one silhouette. */
    boolean acceptRectangle(float left, float bottom, float right, float top,
        Material material, int quads, float silhouette) {
        return acceptRectangle(left, bottom, right, top, material, quads, silhouette, false);
    }

    boolean acceptRectangle(float left, float bottom, float right, float top,
        Material material, int quads, float silhouette, boolean surface) {
        if (!Float.isFinite(left + bottom + right + top) || right <= 0 || left >= 1
            || top <= 0 || bottom >= 1 || right <= left || top <= bottom) {
            offscreen++; return false;
        }
        int layer = material.ordinal();
        if (quads < 1 || quads > limits[layer] - accepted[layer]
            || !Float.isFinite(silhouette) || silhouette <= 0 || silhouette > 1) {
            overlap++; return false;
        }
        float x0 = Math.max(0, left) * COLUMNS, x1 = Math.min(1, right) * COLUMNS;
        float y0 = Math.max(0, bottom) * ROWS, y1 = Math.min(1, top) * ROWS;
        int firstX = (int)x0, lastX = Math.min(COLUMNS - 1, (int)x1);
        int firstY = (int)y0, lastY = Math.min(ROWS - 1, (int)y1);
        boolean fuel = surface && material == Material.FLAME;
        float maxLayers = fuel ? 4 : material == Material.FLAME ? 7 : material == Material.SMOKE ? 4 : 8;
        // Flame masks occupy less than half their rectangle; charge their
        // visible silhouette while retaining a hard geometry cap as well.
        // Low roots and rising gas must overlap to form a continuous flame.
        // They share hard geometry/preparation caps, but neither may erase the
        // other's whole near-surface band by charging transparent quad margins.
        float[] tiles = fuel ? surfaceCoverage : coverage[layer];
        // Rejecting a whole source for a sliver in a neighbouring full tile
        // tears holes in the flame bed. Allow limited spill only on small
        // cards and retain a hard per-tile ceiling even there.
        float spill = (x1 - x0) * (y1 - y0);
        spill = spill < 16 ? spill * 0.30F : 0;
        for (int y = firstY; y <= lastY; y++) for (int x = firstX; x <= lastX; x++) {
            float area = Math.max(0, Math.min(x + 1, x1) - Math.max(x, x0))
                * Math.max(0, Math.min(y + 1, y1) - Math.max(y, y0));
            float layers = tiles[y * COLUMNS + x] + area * silhouette;
            if (layers > maxLayers) {
                spill -= area;
                if (spill < 0 || layers > maxLayers * 1.45F) { overlap++; return false; }
            }
        }
        for (int y = firstY; y <= lastY; y++) for (int x = firstX; x <= lastX; x++)
            tiles[y * COLUMNS + x] += Math.max(0, Math.min(x + 1, x1) - Math.max(x, x0))
                * Math.max(0, Math.min(y + 1, y1) - Math.max(y, y0)) * silhouette;
        accepted[layer] += quads; return true;
    }
    DrawStats stats() { return new DrawStats(accepted[0], accepted[1], accepted[2], offscreen, overlap); }
    int remaining(Material material) { return limits[material.ordinal()] - accepted[material.ordinal()]; }
    record DrawStats(int flames, int smoke, int embers, int offscreen, int overdrawRejected) { }
}
