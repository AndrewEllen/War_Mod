package com.andye.warmod.particle;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Arrays;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Reusable native particle geometry, sorted across every contributing emitter. */
public final class SortedParticleQuads implements VertexConsumer {
    private float[] values = new float[4096 * 5];
    private int[] colours = new int[4096];
    private int[] lights = new int[4096];
    private int[] order = new int[1024];
    private int[] sortKeys = new int[1024];
    private int[] scratchOrder = new int[1024];
    private final int[] histogram = new int[256];
    private int vertices;
    private float textureTile;
    private float forwardX, forwardY, forwardZ;
    private boolean viewDepth;

    public void reset() { vertices = 0; textureTile = 0; viewDepth = false; }
    public void reset(final Quaternionf camera) {
        reset();
        Vector3f forward = new Vector3f(0, 0, -1).rotate(camera);
        forwardX = forward.x; forwardY = forward.y; forwardZ = forward.z;
        viewDepth = true;
    }
    public void textureTile(final float tile) { textureTile = tile; }

    // The default VertexConsumer overload allocates a Vector3f for each corner.
    // All particle transforms are affine, so write their components directly.
    @Override public VertexConsumer addVertex(final Matrix4fc pose,
        final float x, final float y, final float z) {
        return addVertex(pose.m00() * x + pose.m10() * y + pose.m20() * z + pose.m30(),
            pose.m01() * x + pose.m11() * y + pose.m21() * z + pose.m31(),
            pose.m02() * x + pose.m12() * y + pose.m22() * z + pose.m32());
    }
    @Override public VertexConsumer setNormal(final PoseStack.Pose pose,
        final float x, final float y, final float z) { return this; }

    @Override public VertexConsumer addVertex(final float x, final float y, final float z) {
        if (vertices == colours.length) {
            int capacity = colours.length * 2;
            values = Arrays.copyOf(values, capacity * 5);
            colours = Arrays.copyOf(colours, capacity);
            lights = Arrays.copyOf(lights, capacity);
            order = Arrays.copyOf(order, capacity / 4);
            sortKeys = Arrays.copyOf(sortKeys, capacity / 4);
            scratchOrder = Arrays.copyOf(scratchOrder, capacity / 4);
        }
        int offset = vertices++ * 5;
        values[offset] = x;
        values[offset + 1] = y;
        values[offset + 2] = z;
        return this;
    }

    @Override public VertexConsumer setColor(final int r, final int g, final int b, final int a) {
        return setColor(a << 24 | r << 16 | g << 8 | b);
    }
    @Override public VertexConsumer setColor(final int colour) {
        colours[vertices - 1] = colour;
        return this;
    }
    @Override public VertexConsumer setUv(final float u, final float v) {
        int offset = (vertices - 1) * 5;
        // UV tiles preserve the emitter material through the global depth sort.
        values[offset + 3] = u + textureTile;
        values[offset + 4] = v;
        return this;
    }
    @Override public VertexConsumer setUv2(final int u, final int v) {
        lights[vertices - 1] = u | v << 16;
        return this;
    }
    @Override public VertexConsumer setUv1(final int u, final int v) { return this; }
    @Override public VertexConsumer setNormal(final float x, final float y, final float z) { return this; }
    @Override public VertexConsumer setLineWidth(final float width) { return this; }

    public void writeTo(final VertexConsumer target) {
        writeTo(target, null);
    }

    /** Lighting is sampled once per surviving quad, after fire's coverage budget. */
    public interface Lighting {
        float glow(float x, float y, float z, float material);
        int shade(int color, float glow);
    }

    public void writeTo(final VertexConsumer target, final Lighting lighting) {
        if (vertices % 4 != 0) throw new IllegalStateException("Incomplete particle quad");
        int quads = vertices / 4;
        for (int quad = 0; quad < quads; quad++) {
            float x = 0, y = 0, z = 0;
            for (int corner = 0; corner < 4; corner++) {
                int offset = (quad * 4 + corner) * 5;
                x += values[offset]; y += values[offset + 1]; z += values[offset + 2];
            }
            // View depth handles wide, oblique plumes correctly. Radial distance
            // can otherwise paint an off-axis near card over a farther flame.
            float depth = viewDepth ? x * forwardX + y * forwardY + z * forwardZ
                : x * x + y * y + z * z;
            if (lighting != null) {
                float material = (float)Math.floor(values[quad * 20 + 3] * 0.5F) * 2;
                float glow = lighting.glow(x * 0.25F, y * 0.25F, z * 0.25F, material);
                if (glow > 0) for (int corner = 0; corner < 4; corner++) {
                    int vertex = quad * 4 + corner;
                    colours[vertex] = lighting.shade(colours[vertex], glow);
                }
            }
            int bits = Float.floatToIntBits(depth);
            // Flip the signed-float ordering into an unsigned, descending key.
            // Optical glare belongs over the resolved smoke, even on the
            // camera-facing side of the cloud. Keep the true vertex depth so
            // opaque terrain and buildings can still occlude the flash.
            sortKeys[quad] = values[quad * 20 + 3] >= WorldEffectParticles.GLARE
                ? -1 : ~(bits ^ ((bits >> 31) | Integer.MIN_VALUE));
            order[quad] = quad;
        }
        sort(quads);
        for (int ordinal = 0; ordinal < quads; ordinal++) {
            int first = order[ordinal] * 4;
            for (int corner = 0; corner < 4; corner++) {
                int vertex = first + corner;
                int offset = vertex * 5;
                target.addVertex(values[offset], values[offset + 1], values[offset + 2])
                    .setUv(values[offset + 3], values[offset + 4])
                    .setColor(colours[vertex]).setLight(lights[vertex]);
            }
        }
    }

    private void sort(final int quads) {
        if (quads < 2) return;
        // Stable byte radix sorting has a fixed linear cost for large clouds,
        // and equal-depth cards retain their emitter order without flickering.
        int[] input = order, output = scratchOrder;
        for (int shift = 0; shift < 32; shift += 8) {
            Arrays.fill(histogram, 0);
            for (int index = 0; index < quads; index++)
                histogram[(sortKeys[input[index]] >>> shift) & 255]++;
            int offset = 0;
            for (int bin = 0; bin < 256; bin++) {
                int count = histogram[bin];
                histogram[bin] = offset;
                offset += count;
            }
            for (int index = 0; index < quads; index++) {
                int quad = input[index];
                output[histogram[(sortKeys[quad] >>> shift) & 255]++] = quad;
            }
            int[] swap = input; input = output; output = swap;
        }
    }
}
