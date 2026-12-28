package com.andye.warmod.particle;

import com.andye.warmod.warhead.client.render.IrisShaderState;
import com.andye.warmod.fire.client.ClientFireLighting;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.joml.Quaternionf;
import net.minecraft.world.phys.Vec3;

/** A single depth order for flames and every blast/surface smoke emitter. */
public final class WorldEffectParticles extends QuadParticleRenderState {
    public static final float BLAST = 0, FLAME = 2, SMOKE = 4, EMBER = 6, GLARE = 8;
    private static final SortedParticleQuads QUADS = new SortedParticleQuads();
    private static final RenderPipeline PIPELINE = RenderPipelines.register(
        RenderPipeline.builder(RenderPipelines.PARTICLE_SNIPPET)
            .withLocation("pipeline/war_mod_world_effects")
            .withFragmentShader(Identifier.fromNamespaceAndPath("war_mod", "core/world_effect_particle"))
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withCull(false).build());
    private static final SingleQuadParticle.Layer LAYER = new SingleQuadParticle.Layer(true,
        Identifier.fromNamespaceAndPath("war_mod", "textures/effect/smoke_lobe.png"), PIPELINE);
    private static WorldEffectParticles collecting;
    private final List<Emission> emissions = new ArrayList<>();
    private final Quaternionf camera;
    private final TextureAtlasSprite smokeSprite, fireSprite;
    private final SingleQuadParticle.Layer layer;
    private SortedParticleQuads.Lighting lighting;

    public WorldEffectParticles(final Quaternionf camera) {
        this.camera = new Quaternionf(camera);
        if (IrisShaderState.active()) {
            TextureAtlas atlas = Minecraft.getInstance().getAtlasManager()
                .getAtlasOrThrow(net.minecraft.data.AtlasIds.PARTICLES);
            smokeSprite = atlas.getSprite(Identifier.fromNamespaceAndPath("war_mod", "warhead_smoke_2"));
            fireSprite = atlas.getSprite(Identifier.withDefaultNamespace("flame"));
            layer = SingleQuadParticle.Layer.bySprite(smokeSprite);
        } else {
            smokeSprite = fireSprite = null;
            layer = LAYER;
        }
    }

    private WorldEffectParticles(final Quaternionf camera, final Vec3 cameraPosition) {
        this(camera);
        lighting = ClientFireLighting.particleLighting(cameraPosition);
    }

    /** Register before contributors; registerSubmission must follow them. */
    public static void registerCollection() {
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> collecting = null);
    }
    public static void registerSubmission() {
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            WorldEffectParticles frame = collecting;
            collecting = null;
            if (frame != null && !frame.isEmpty())
                context.submitNodeCollector().submitQuadParticleGroup(frame);
        });
    }
    public static WorldEffectParticles batch(final Quaternionf camera) {
        if (collecting == null) collecting = new WorldEffectParticles(camera);
        return collecting;
    }
    public static WorldEffectParticles batch(final Quaternionf camera, final Vec3 cameraPosition) {
        if (collecting == null) collecting = new WorldEffectParticles(camera, cameraPosition);
        return collecting;
    }
    public void add(final PoseStack.Pose pose, final float material,
        final SubmitNodeCollector.CustomGeometryRenderer renderer) {
        emissions.add(new Emission(pose.copy(), material, renderer));
    }
    public void add(final PoseStack stack, final SubmitNodeCollector.CustomGeometryRenderer renderer) {
        add(stack.last(), BLAST, renderer);
    }
    @Override public boolean isEmpty() { return emissions.isEmpty(); }
    @Override public Set<SingleQuadParticle.Layer> layers() { return Set.of(layer); }
    @Override public void buildLayer(final SingleQuadParticle.Layer requested, final VertexConsumer target) {
        QUADS.reset(camera);
        for (Emission emission : emissions) {
            QUADS.textureTile(emission.material());
            emission.renderer().render(emission.pose(), QUADS);
        }
        QUADS.writeTo(smokeSprite == null ? target : new AtlasConsumer(target, smokeSprite, fireSprite), lighting);
    }

    /** Shader packs consume vanilla atlas UVs, still in the same global order. */
    private static final class AtlasConsumer implements VertexConsumer {
        private final VertexConsumer target;
        private final TextureAtlasSprite smoke, fire;
        AtlasConsumer(VertexConsumer target, TextureAtlasSprite smoke, TextureAtlasSprite fire) {
            this.target = target; this.smoke = smoke; this.fire = fire;
        }
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            target.addVertex(x, y, z); return this;
        }
        @Override public VertexConsumer setUv(float u, float v) {
            int material = (int)(u * 0.5F);
            float local = u - material * 2.0F;
            if (material == 1 || material == 2)
                v -= (float)Math.floor(v * 0.5F) * 2.0F;
            TextureAtlasSprite sprite = material == 1 || material == 3 ? fire : smoke;
            if (material == 3) { local *= 0.5F; v *= 0.5F; }
            target.setUv(sprite.getU0() + local * (sprite.getU1() - sprite.getU0()),
                sprite.getV0() + v * (sprite.getV1() - sprite.getV0()));
            return this;
        }
        @Override public VertexConsumer setColor(int color) {
            target.setColor(color); return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            return setColor(a << 24 | r << 16 | g << 8 | b);
        }
        @Override public VertexConsumer setUv2(int u, int v) { target.setUv2(u, v); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
    private record Emission(PoseStack.Pose pose, float material,
        SubmitNodeCollector.CustomGeometryRenderer renderer) { }
}
