package com.andye.warmod.phalanx.client;

import com.andye.warmod.phalanx.PhalanxBulletTrajectory;
import com.andye.warmod.warhead.client.render.WarheadRenderPipelines;
import com.andye.warmod.warhead.client.render.OpticalEnvelopeVertexConsumer;
import com.andye.warmod.icbm.client.render.IcbmLongRangeTransform;
import com.andye.warmod.icbm.client.render.IcbmRenderPipelines;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;

public final class PhalanxTracerRenderer {
    private static final double STREAK_TICKS = 1.65;
    private static final double MAX_VISUAL_AGE_TICKS = 180.0;
    private static final double TRACER_HALF_WIDTH = 0.085;

    private record Streak(Vec3 start, Vec3 end, float alpha) {}

    private record Frame(Vec3 camera, double farPlane, Quaternionf orientation, List<Streak> streaks) {
        private static final Frame EMPTY = new Frame(Vec3.ZERO, 0, new Quaternionf(), List.of());
    }

    private static volatile Frame frame = Frame.EMPTY;
    private static boolean registered;

    private PhalanxTracerRenderer() {}

    public static void register() {
        if (registered) return;
        LevelExtractionEvents.END_EXTRACTION.register(PhalanxTracerRenderer::extract);
        LevelRenderEvents.COLLECT_SUBMITS.register(PhalanxTracerRenderer::render);
        registered = true;
    }

    private static void extract(final LevelExtractionContext context) {
        CameraRenderState camera = context.levelState().cameraRenderState;
        if (context.level() == null || camera == null || camera.pos == null) {
            frame = Frame.EMPTY;
            return;
        }

        double now = (double)context.level().getGameTime()
            + context.deltaTracker().getGameTimeDeltaPartialTick(true);
        var tracers = PhalanxTracerManager.snapshot(now);
        if (tracers.isEmpty()) {
            frame = Frame.EMPTY;
            return;
        }
        var streaks = new ArrayList<Streak>(tracers.size());
        for (var tracer : tracers) {
            double age = Math.max(0, now - tracer.startTime());
            Vec3 end = PhalanxBulletTrajectory.position(tracer.origin(), tracer.velocity(), age);
            Vec3 start = PhalanxBulletTrajectory.position(tracer.origin(), tracer.velocity(),
                Math.max(0, age - STREAK_TICKS));
            if (!start.isFinite() || !end.isFinite()) continue;
            float alpha = (float)Math.clamp((MAX_VISUAL_AGE_TICKS - age) / 20, 0.12, 1);
            streaks.add(new Streak(start, end, alpha));
        }
        frame = new Frame(camera.pos, camera.depthFar, new Quaternionf(camera.orientation), List.copyOf(streaks));
    }

    private static void render(final LevelRenderContext context) {
        Frame current = frame;
        if (current.streaks().isEmpty() || context.poseStack() == null) return;
        var stack = context.poseStack();
        Vector3f right = new Vector3f(1, 0, 0).rotate(current.orientation());
        Vector3f up = new Vector3f(0, 1, 0).rotate(current.orientation());
        context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.glint(),
            (pose, buffer) -> {
                for (var streak : current.streaks()) renderStreak(pose, buffer, current, streak, right, up);
            });
    }

    private static void renderStreak(PoseStack.Pose pose, VertexConsumer delegate, Frame frame,
            Streak streak, Vector3f right, Vector3f up) {
        Vec3 eye = frame.camera();
        var transform = IcbmLongRangeTransform.create(eye, streak.end(), frame.farPlane());
        double scale = transform.compression();
        Vec3 head = transform.renderedCenter().subtract(eye);
        Vec3 tail = streak.start().subtract(eye).scale(scale);
        Vec3 direction = head.subtract(tail);
        double width = Math.clamp(transform.actualDistance() * 0.00105, TRACER_HALF_WIDTH, 2.8) * scale;
        Vec3 side = direction.cross(head).normalize().scale(width);
        var buffer = OpticalEnvelopeVertexConsumer.worldDepth(delegate, scale);
        // View-facing, tapered streak. A separate round head remains visible
        // along the flight axis, where a ribbon projects to a line.
        Vec3 thin = side.scale(0.18);
        vertex(pose, buffer, tail.subtract(thin), 0.18F, 0.5F, 255, 119, 29, 0);
        vertex(pose, buffer, head.subtract(side), 0.5F, 0.34F, 255, 227, 150, streak.alpha());
        vertex(pose, buffer, head.add(side), 0.5F, 0.66F, 255, 227, 150, streak.alpha());
        vertex(pose, buffer, tail.add(thin), 0.18F, 0.5F, 255, 119, 29, 0);
        Vec3 x = new Vec3(right.x, right.y, right.z).scale(width * 2.1);
        Vec3 y = new Vec3(up.x, up.y, up.z).scale(width * 2.1);
        vertex(pose, buffer, head.subtract(x).subtract(y), 0, 1, 255, 243, 182, streak.alpha());
        vertex(pose, buffer, head.add(x).subtract(y), 1, 1, 255, 243, 182, streak.alpha());
        vertex(pose, buffer, head.add(x).add(y), 1, 0, 255, 243, 182, streak.alpha());
        vertex(pose, buffer, head.subtract(x).add(y), 0, 0, 255, 243, 182, streak.alpha());
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, Vec3 p, float u, float v,
            int red, int green, int blue, float alpha) {
        buffer.addVertex(pose, (float)p.x, (float)p.y, (float)p.z)
            .setColor(red, green, blue, (int)(255 * alpha))
            .setUv(WarheadRenderPipelines.blastU(u, 13), v).setOverlay(0x000A0000)
            .setLight(0xF000F0).setNormal(pose, 0, 0, 1);
    }
}
