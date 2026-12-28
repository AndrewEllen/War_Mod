package com.andye.warmod.warhead.client.render;

import com.andye.warmod.WarMod;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector.CustomGeometryRenderer;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;

/**
 * For packs with no matching HDR stage, use Minecraft's resolved colour and
 * read-only world depth before the hand pass. Never send encoded UVs to a
 * third-party entity shader. Batches share one sorted draw and reuse storage.
 */
public final class PortableBlastRenderer {
    private static final Identifier NOISE = Identifier.fromNamespaceAndPath(WarMod.MOD_ID,
        "textures/effect/icbm_exhaust_fringe.png");
    private static final List<Draw> pending = new ArrayList<>();
    private static final int BYTES = 64 + 2 * 16;
    private static ByteBufferBuilder vertices, indices;
    private static GpuBuffer vertexBuffer, indexBuffer, parameters;
    private static RenderPipeline pipeline;
    private static boolean failed;

    private record Draw(PoseStack.Pose pose, CustomGeometryRenderer renderer) {}

    private PortableBlastRenderer() {}

    static boolean failed() { return failed; }

    public static void add(PoseStack.Pose pose, CustomGeometryRenderer renderer) {
        pending.add(new Draw(pose.copy(), renderer));
    }

    private static void setup() {
        var id = Identifier.fromNamespaceAndPath(WarMod.MOD_ID, "core/portable_blast");
        var device = RenderSystem.getDevice();
        pipeline = RenderPipeline.builder()
            .withLocation(id).withVertexShader(id).withFragmentShader(id)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            .withBindGroupLayout(BindGroupLayout.builder().withSampler("warModNoise")
                .withUniform("BlastInfo", UniformType.UNIFORM_BUFFER).build())
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withCull(false).build();
        if (!device.precompilePipeline(pipeline).isValid()) {
            throw new IllegalStateException("Portable blast shader did not compile");
        }
        vertices = new ByteBufferBuilder(1 << 18);
        indices = new ByteBufferBuilder(1 << 16);
        parameters = device.createBuffer(() -> "War Mod blast camera",
            GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, BYTES);
        WarMod.LOGGER.info("War Mod portable blast layer ready");
    }

    private static GpuBuffer upload(CommandEncoder commands, GpuBuffer target, int usage, ByteBuffer data) {
        if (target == null || target.size() < data.remaining()) {
            if (target != null) target.close();
            int capacity = Math.max(4096, Integer.highestOneBit(data.remaining() - 1) << 1);
            target = RenderSystem.getDevice().createBuffer(() -> "War Mod blast mesh",
                usage | GpuBuffer.USAGE_COPY_DST, capacity);
        }
        commands.writeToBuffer(target.slice(0, data.remaining()), data);
        return target;
    }

    public static void render(GameRenderer renderer) {
        if (pending.isEmpty()) return;
        try {
            if (failed || !WarheadRenderPipelines.portable()) return;
            var target = renderer.mainRenderTarget();
            if (target.getDepthTextureView() == null || target.getColorTextureView() == null) return;
            if (pipeline == null) setup();
            var batch = new BufferBuilder(vertices, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            for (Draw draw : pending) draw.renderer.render(draw.pose, batch);
            try (var mesh = batch.build()) {
                if (mesh == null) return;
                mesh.sortQuads(indices, VertexSorting.DISTANCE_TO_ORIGIN);
                var commands = RenderSystem.getDevice().createCommandEncoder();
                vertexBuffer = upload(commands, vertexBuffer, GpuBuffer.USAGE_VERTEX, mesh.vertexBuffer());
                indexBuffer = upload(commands, indexBuffer, GpuBuffer.USAGE_INDEX, mesh.indexBuffer());
                var state = renderer.gameRenderState().levelRenderState;
                var camera = state.cameraRenderState;
                try (var stack = MemoryStack.stackPush()) {
                    var bytes = stack.malloc(BYTES);
                    new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix).get(0, bytes);
                    BlastSkyLight.snapshot().get(64, bytes);
                    bytes.position(80);
                    bytes.putFloat((float)camera.pos.y).putFloat((float)Math.cos(state.skyRenderState.sunAngle))
                        .putFloat(0).putFloat(0);
                    commands.writeToBuffer(parameters.slice(), bytes.flip());
                }
                var noise = Minecraft.getInstance().getTextureManager().getTexture(NOISE).getTextureView();
                try (var pass = commands.createRenderPass(() -> "War Mod blast layer",
                        target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
                    pass.setPipeline(pipeline);
                    pass.setUniform("BlastInfo", parameters);
                    pass.bindTexture("warModNoise", noise, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                    pass.setVertexBuffer(0, vertexBuffer.slice());
                    pass.setIndexBuffer(indexBuffer, mesh.drawState().indexType());
                    pass.drawIndexed(mesh.drawState().indexCount(), 1, 0, 0, 0);
                }
            }
        } catch (RuntimeException problem) {
            failed = true;
            WarMod.LOGGER.warn("Using standard translucent materials after portable blast failure", problem);
        } finally {
            pending.clear();
        }
    }

    public static void close() {
        pending.clear();
        if (vertices != null) vertices.close();
        if (indices != null) indices.close();
        if (vertexBuffer != null) vertexBuffer.close();
        if (indexBuffer != null) indexBuffer.close();
        if (parameters != null) parameters.close();
        vertices = indices = null;
        vertexBuffer = indexBuffer = parameters = null;
        pipeline = null;
        failed = false;
    }
}
