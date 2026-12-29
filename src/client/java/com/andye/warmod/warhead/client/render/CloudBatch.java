package com.andye.warmod.warhead.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Arrays;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Compact only the facing nuclear cap, stem and fire. Other materials stay
 * interleaved by Minecraft's original translucent sort, including the flash. */
final class CloudBatch implements AutoCloseable {
    private static final boolean TRACE = Boolean.getBoolean("war_mod.traceCloudOpacity");
    private static final int MAX = 65536, STRIDE = 8, LIMIT = 96;
    private static final ThreadLocal<CloudBatch> LOCAL = ThreadLocal.withInitial(CloudBatch::new);
    private final CloudOpacity mask = new CloudOpacity();
    private final int[] bins = new int[LIMIT + 1];
    private final int[] next = new int[MAX], colour = new int[MAX], light = new int[MAX];
    private final float[] cards = new float[MAX * STRIDE];
    private final Vector3f right = new Vector3f(), up = new Vector3f(), normal = new Vector3f();
    private float ox, oy, oz;
    private int count, frames;
    private boolean busy;

    static CloudBatch begin(BlastView view, Quaternionf camera, double eyeY, double compression) {
        if (compression != 1 || !WarheadRenderPipelines.hasBlastMaterials()
                || view.origin.lengthSqr() > 320 * 320 || Boolean.getBoolean("war_mod.disableCloudOpacity")) return null;
        // Only use a verified shader. No assumption about the cloud height
        // of custom packs or the transmission of volumetric sky layers.
        float range = WarheadRenderPipelines.portable() ? LIMIT :
            Math.min(LIMIT, IrisShaderState.cloudFloor() - (float)eyeY - 8);
        if (!(range > 6) || (!WarheadRenderPipelines.portable() && IrisShaderState.cloudFloor() <= 0)) return null;
        CloudBatch batch = LOCAL.get();
        if (batch.busy) return null;
        batch.right.set(1,0,0).rotate(camera);
        batch.up.set(0,1,0).rotate(camera);
        batch.normal.set(0,0,1).rotate(camera);
        if (!batch.mask.begin(view.clip, batch.right, batch.up, batch.normal, range)) return null;
        batch.ox = (float)view.origin.x;
        batch.oy = (float)view.origin.y;
        batch.oz = (float)view.origin.z;
        batch.count = 0;
        batch.busy = true;
        Arrays.fill(batch.bins, -1);
        return batch;
    }

    boolean add(float x, float y, float z, float radius, float rotation,
            int red, int green, int blue, float alpha, int packedLight) {
        if (count == MAX) return false;
        float px = ox + x, py = oy + y, pz = oz + z;
        float d = (float)Math.sqrt(px * px + py * py + pz * pz);
        int bin = Math.min(LIMIT, (int)d);
        int k = count * STRIDE;
        cards[k] = x;
        cards[k+1] = y;
        cards[k+2] = z;
        cards[k+3] = radius;
        cards[k+4] = rotation;
        cards[k+5] = right.dot(px,py,pz);
        cards[k+6] = up.dot(px,py,pz);
        cards[k+7] = -normal.dot(px,py,pz);
        colour[count] = pack(red, green, blue, alpha);
        light[count] = packedLight;
        next[count] = bins[bin];
        bins[bin] = count++;
        return true;
    }

    @Override public void close() { busy = false; }

    static int pack(int red, int green, int blue, float alpha) {
        return Mth.clamp((int)(alpha * 255), 0, 255) << 24
            | (red & 255) << 16 | (green & 255) << 8 | (blue & 255);
    }

    void finish(PoseStack.Pose pose, VertexConsumer target) {
        int skipped = 0;
        // Minecraft uses radial centroid distance. Only earlier *complete*
        // metre bins contribute, with a guard bin for roundoff and ties.
        for (int bin = 0; bin <= LIMIT; bin++) {
            if (bin >= 2) for (int i = bins[bin-2]; i >= 0; i = next[i]) {
                int k = i * STRIDE;
                mask.cover(cards[k+5], cards[k+6], cards[k+7], cards[k+3], colour[i] >>> 24);
            }
            if (mask.closedCells() == 0) continue;
            for (int i = bins[bin]; i >= 0; i = next[i]) {
                int k = i * STRIDE;
                if (mask.hidden(cards[k+5], cards[k+6], cards[k+7], cards[k+3])) {
                    cards[k+3] = 0;
                    skipped++;
                }
            }
        }
        // Preserve stable input order for the final sort and leave all
        // temperature, lifetime, motion and emission data untouched.
        for (int i = 0; i < count; i++) {
            int k = i * STRIDE;
            float r = cards[k+3];
            if (r <= 0) continue;
            emit(pose, target, cards[k], cards[k+1], cards[k+2], r, cards[k+4],
                colour[i], light[i], right, up, normal);
        }
        if (TRACE && frames++ % 30 == 0) com.andye.warmod.WarMod.LOGGER.info(
            "Cloud opacity: {} of {} cards hidden in {} tiles", skipped, count, mask.closedCells());
    }

    // One vertex path for unbatched, capacity overflow and surviving quads.
    static void emit(PoseStack.Pose pose, VertexConsumer target, float x, float y, float z,
            float radius, float rotation, int argb, int light, Vector3f right, Vector3f up, Vector3f normal) {
        float c = Mth.cos(rotation), s = Mth.sin(rotation);
        for (int v = 0; v < 4; v++) {
            int u = (v == 1 || v == 2) ? 1 : 0;
            float a = u == 1 ? radius : -radius, b = v < 2 ? -radius : radius;
            float horizontal = a * c - b * s, vertical = a * s + b * c;
            target.addVertex(pose, x + (right.x * horizontal + up.x * vertical),
                y + (right.y * horizontal + up.y * vertical),
                z + (right.z * horizontal + up.z * vertical))
                .setColor(argb).setUv(WarheadRenderPipelines.blastU(u, 2), v < 2 ? 1 : 0)
                .setOverlay(0x000A0000).setLight(light)
                .setNormal(pose, normal.x, normal.y, normal.z);
        }
    }
}
