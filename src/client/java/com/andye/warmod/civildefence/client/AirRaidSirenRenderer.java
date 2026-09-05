package com.andye.warmod.civildefence.client;

import com.andye.warmod.block.AirRaidSirenBlock;
import com.andye.warmod.block.entity.AirRaidSirenBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class AirRaidSirenRenderer implements BlockEntityRenderer<AirRaidSirenBlockEntity, AirRaidSirenRenderer.State> {
    private static final RenderType MATERIAL = RenderType.create("war_mod_siren_rotor",
        RenderSetup.builder(RenderPipelines.ENTITY_CUTOUT)
            .withTexture("Sampler0", Identifier.fromNamespaceAndPath("war_mod", "textures/block/civil_defence.png"))
            .useLightmap().useOverlay().createRenderSetup());
    public static final class State extends BlockEntityRenderState { public float angle, yaw; }
    public AirRaidSirenRenderer(BlockEntityRendererProvider.Context context) { }
    @Override public State createRenderState() { return new State(); }
    @Override public void extractRenderState(AirRaidSirenBlockEntity entity, State state, float partialTick, Vec3 camera,
        ModelFeatureRenderer.@Nullable CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(entity, state, partialTick, camera, overlay);
        state.angle = entity.angle(partialTick);
        state.yaw = switch (entity.getBlockState().getValue(AirRaidSirenBlock.FACING)) {
            case EAST -> -90; case SOUTH -> 180; case WEST -> 90; default -> 0;
        };
    }
    @Override public void submit(State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
        stack.pushPose();
        stack.translate(.5, 9.0 / 16, .5);
        stack.mulPose(Axis.YP.rotationDegrees(state.yaw));
        stack.mulPose(Axis.XP.rotationDegrees(state.angle));
        collector.submitCustomGeometry(stack, MATERIAL, (pose, buffer) -> SirenRotorMesh.render(pose, buffer, state.lightCoords));
        stack.popPose();
    }
}
