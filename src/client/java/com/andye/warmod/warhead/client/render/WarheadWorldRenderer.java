package com.andye.warmod.warhead.client.render;

import com.andye.warmod.client.EffectClock;
import com.andye.warmod.fire.client.ClientFireLighting;
import com.andye.warmod.warhead.client.WarheadVisualTiming;
import com.andye.warmod.warhead.client.BlastGust;
import com.andye.warmod.warhead.client.FalloutDrift;
import com.andye.warmod.client.model.BlockbenchModelRenderType;
import com.andye.warmod.icbm.client.IcbmTrailSample;
import com.andye.warmod.icbm.client.render.IcbmExhaustRenderer;
import com.andye.warmod.icbm.client.render.IcbmLongRangeRenderContext;
import com.andye.warmod.icbm.client.render.IcbmLongRangeTransform;
import com.andye.warmod.icbm.client.render.IcbmMissileMesh;
import com.andye.warmod.icbm.client.render.IcbmRenderPipelines;
import com.andye.warmod.icbm.client.render.IcbmSmokeTrailRenderer;
import com.andye.warmod.warhead.WarheadConstants;
import com.andye.warmod.warhead.NuclearCloudDynamics;
import com.andye.warmod.warhead.WarheadDeliveryMode;
import com.andye.warmod.warhead.WarheadEffectProfile;
import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.warhead.WarheadVisualMath;
import com.andye.warmod.warhead.WarheadYieldScaling;
import com.andye.warmod.warhead.WarheadYield;
import com.andye.warmod.warhead.client.ClientDebrisBatchManager;
import com.andye.warmod.warhead.client.ClientWarheadVisualManager;
import com.andye.warmod.warhead.client.ImpactVisualState;
import com.andye.warmod.warhead.client.TerrainShockfrontNode;
import com.andye.warmod.warhead.client.TerrainShockfrontSpoke;
import com.andye.warmod.warhead.client.WarheadClientVisualProfile;
import com.andye.warmod.warhead.client.WarheadVisualState;
import com.andye.warmod.warhead.client.WarheadEffectPreview;
import com.andye.warmod.particle.gpu.GpuParticleEngine;
import com.andye.warmod.particle.WorldEffectParticles;
import com.andye.warmod.particle.gpu.GpuParticleEngine.EffectClass;
import com.andye.warmod.particle.gpu.GpuParticleEngine.EffectHandle;
import com.andye.warmod.particle.gpu.GpuParticleEngine.EmitterCommand;
import com.andye.warmod.particle.gpu.GpuParticleEngine.ParticleType;
import com.andye.warmod.particle.gpu.GpuParticleEngine.VisualLayer;
import com.andye.warmod.diagnostics.client.ClientPerformanceTelemetry;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.Map;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Active War Mod world render submission path. */
public final class WarheadWorldRenderer {
    private static final double NEAR_DISTANCE = 192.0;
    private static final double MEDIUM_DISTANCE = 640.0;
    private static final double MAX_DISTANCE = WarheadConstants.VISUAL_RANGE_BLOCKS;
    private static volatile RenderFrame currentFrame = RenderFrame.EMPTY;
    private static boolean registered;
    private static long lastDebugTick = Long.MIN_VALUE;

    private WarheadWorldRenderer() { }

    public static void register() {
        if (registered) return;
        LevelExtractionEvents.END_EXTRACTION.register(WarheadWorldRenderer::extract);
        LevelRenderEvents.COLLECT_SUBMITS.register(WarheadWorldRenderer::collectSubmits);
        registered = true;
        if (SharedConstants.IS_RUNNING_IN_IDE) {
            com.andye.warmod.WarMod.LOGGER.info("Warhead renderer loaded; backend={}",
                debugSnapshot().activeRenderBackend());
        }
    }

    private static final WastelandHaze HAZE = new WastelandHaze();

    private static void extract(final LevelExtractionContext context) {
        long extractionStarted = System.nanoTime();
        ClientLevel level = context.level();
        CameraRenderState camera = context.levelState().cameraRenderState;
        if (level == null || camera == null || camera.pos == null) {
            BlastSkyLight.clear();
            BlastWaterSurface.clear();
            currentFrame = RenderFrame.EMPTY;
            NuclearParticleCloudRenderer.retainFields(Set.of());
            ConventionalBlastParticleRenderer.clearLevel();
            ClientPerformanceTelemetry.recordExplosionNanos(
                Math.max(0L, System.nanoTime() - extractionStarted));
            return;
        }
        Vec3 cameraPosition = camera.pos;
        Quaternionf cameraOrientation = camera.orientation == null
            ? new Quaternionf() : new Quaternionf(camera.orientation);
        double clock = EffectClock.now(level);
        long gameTime = (long) clock;
        double partialTick = clock - gameTime;
        ClientWarheadVisualManager.Snapshot snapshot =
            ClientWarheadVisualManager.INSTANCE.snapshot(level);

        List<WarheadFrame> warheads = new ArrayList<>();
        for (WarheadVisualState state : snapshot.warheads()) {
            if (state.isExpired(gameTime, partialTick)) continue;
            Vec3 position = state.positionAt(gameTime, partialTick);
            Vec3 velocity = state.velocityAt(gameTime, partialTick);
            double distance = cameraPosition.distanceTo(position);
            if (!position.isFinite() || !velocity.isFinite() || !Double.isFinite(distance)
                || distance > MAX_DISTANCE || !visibleSphere(cameraPosition, cameraOrientation,
                    position, 50.0)) continue;
            double elapsed = state.elapsedTicks(gameTime, partialTick);
            // An ICBM's retained contrail has already tapered off above this leg.
            // Keep the local condensation cone without drawing a second line to the ground.
            List<IcbmTrailSample> wake = state.inheritedVelocity().lengthSqr() == 0 && distance > 450
                ? state.terminalTrail(elapsed) : List.of();
            warheads.add(new WarheadFrame(position, velocity, wake,
                state.inheritedVelocity().lengthSqr() > 1.0E-8, position.y - state.intendedTarget().y,
                (float) state.progressAt(gameTime, partialTick), (float) elapsed,
                (float) Math.max(0.0, state.flightTicks() - elapsed), state.flightTicks(),
                state.visualSeed(), state.yield(), state.deliveryMode(), state.clusterIndex(),
                state.clusterCount(), lod(distance), sampledLight(level, position)));
        }

        float brightest = 0;
        Vec3 lightSource = null;
        var waves = new GroundRippleRenderer.Wave[GroundRippleRenderer.MAX_FRONTS];
        BlastWaterSurface.Pulse water = null;
        List<ImpactFrame> impacts = new ArrayList<>();
        Set<Long> activeNuclearCloudSeeds = new HashSet<>();
        Set<Long> activeConventionalFieldSeeds = new HashSet<>();
        List<ImpactVisualState> visibleImpacts = new ArrayList<>(snapshot.impacts());
        WarheadEffectPreview.Sample preview = WarheadEffectPreview.sample(level, gameTime, partialTick);
        if (preview != null) visibleImpacts.add(preview.state());
        var view = new BlastView(new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix));
        var heat = new GroundRippleRenderer.Heat[GroundRippleRenderer.MAX_HEAT];
        boolean air = camera.fogType == net.minecraft.world.level.material.FogType.NONE;
        if (air) for (var fire : ClientFireLighting.heatSources(level)) {
            float strength = fire.emission() / 15.0F;
            Vec3 center = Vec3.atCenterOf(fire.position()).add(0, 1.45 * strength, 0);
            GroundRippleRenderer.collectHeat(heat, view, center.subtract(cameraPosition),
                1.24F * strength, strength * 0.65F, (float)((gameTime % 65536 + partialTick) * 0.11));
        }
        var clouds = cloudGroups(visibleImpacts, preview, gameTime, partialTick);
        var overlap = new BlastOverlap();
        for (ImpactVisualState state : visibleImpacts) {
            boolean rehearsal = preview != null && state == preview.state();
            double age = rehearsal ? preview.age()
                : WarheadVisualTiming.age(state.payloadType(), state.ageTicks(gameTime, partialTick));
            if (!rehearsal && state.isExpired(gameTime, partialTick)) continue;
            activeConventionalFieldSeeds.add(state.visualSeed());
            if (state.payloadType() == WarheadPayloadType.NUCLEAR) {
                activeNuclearCloudSeeds.add(state.visualSeed());
            }
            double distance = cameraPosition.distanceTo(state.impactPosition());
            if (!Double.isFinite(distance) || distance > MAX_DISTANCE) continue;
            // One dominant light. Local conventional flashes fade much
            // faster than the distant nuclear sky and exclude interceptions.
            float light = state.payloadType() == WarheadPayloadType.NUCLEAR
                ? WarheadVisualMath.nuclearRadiance(age, distance, state.visualScale())
                : groundEffects(state.effectProfile())
                    ? BlastRadiance.conventionalSky(age, distance, state.visualScale()) : 0;
            if (light > brightest) {
                brightest = light;
                lightSource = state.impactPosition().subtract(cameraPosition);
            }
            float yieldRadiusScale = WarheadYieldScaling.radiusScale(
                state.payloadType(), state.visualScale());
            double rawGroundDistance = WarheadVisualMath.groundShockwaveDistance(age,
                yieldRadiusScale);
            double groundDistance = visualGroundDistance(state.payloadType(),
                state.visualScale(), rawGroundDistance);
            boolean nuclear = state.payloadType() == WarheadPayloadType.NUCLEAR;
            double reach = WarheadVisualMath.airReach(nuclear, state.visualScale());
            if (air && groundEffects(state.effectProfile())) {
                GroundRippleRenderer.blastHeat(heat, view, state.impactPosition().subtract(cameraPosition),
                    age, nuclear, state.visualScale());
            }
            if (groundEffects(state.effectProfile()) && air && distance < reach + BlastWaterSurface.SIZE) {
                var pulse = BlastWaterSurface.pulse(state.impactPosition().subtract(cameraPosition),
                    age, yieldRadiusScale, reach, nuclear);
                if (pulse != null && (water == null || pulse.strength() > water.strength())) water = pulse;
            }
            if (groundEffects(state.effectProfile()) && groundDistance > 0 && groundDistance < reach) {
                float shell = visualRangeFade(state.payloadType(), state.visualScale(), rawGroundDistance)
                    * (float)(WarheadVisualMath.airShockwaveAlpha(age, yieldRadiusScale) / 0.56);
                GroundRippleRenderer.collect(waves, state.impactPosition().subtract(cameraPosition),
                    (float)groundDistance, (float)reach, yieldRadiusScale, nuclear, shell);
            }
            double cloudRadius = state.payloadType() == WarheadPayloadType.NUCLEAR
                ? NuclearCloudDynamics.capHeight(age, state.visualScale())
                    + NuclearCloudDynamics.capRadius(age, state.visualScale()) * 1.8 + 80.0
                : 20.0 + state.visualScale() * 22.0;
            if (state.payloadType() == WarheadPayloadType.NUCLEAR && age < WarheadVisualMath.FLASH_TICKS) {
                cloudRadius = Math.max(cloudRadius,
                    1.45 * WarheadVisualMath.flashRadius(age, distance, state.visualScale()));
            }
            CloudCluster group = clouds.get(state.warheadId());
            if (group != null && group.sources().size() > 1) {
                cloudRadius = Math.max(cloudRadius, NuclearCloudDynamics.capHeight(age, group.visualScale())
                    + NuclearCloudDynamics.capRadius(age, group.visualScale()) * 1.8 + 240);
            }
            boolean nearWake = nuclear && GroundDustFrontRenderer.nearWake(distance, age, yieldRadiusScale);
            double visibleRadius = Math.max(cloudRadius,
                groundDistance > 0.0 && age < WarheadVisualMath.airShockwaveDurationTicks(yieldRadiusScale)
                    ? groundDistance : 0.0);
            boolean dust = groundEffects(state.effectProfile()) && BlastDustField.active(age, nuclear, reach);
            if (dust) visibleRadius = Math.max(visibleRadius, Math.min(reach, groundDistance) * 1.18);
            if (!nearWake && !visibleSphere(cameraPosition, cameraOrientation,
                state.impactPosition(), visibleRadius)) continue;

            BlastView local = view.at(state.impactPosition().subtract(cameraPosition));
            var slice = nuclear && !rehearsal && groundEffects(state.effectProfile())
                ? overlap.add(state.impactPosition(), age, yieldRadiusScale, state.visualSeed())
                : BlastOverlap.Slice.FULL;
            WarheadMesh.Lod impactLod = lod(distance);
            int dustLimit = nuclear
                ? impactLod == WarheadMesh.Lod.NEAR ? 512
                    : impactLod == WarheadMesh.Lod.MEDIUM ? 384 : 256
                : impactLod == WarheadMesh.Lod.NEAR ? 384
                    : impactLod == WarheadMesh.Lod.MEDIUM ? 256 : 128;
            long dustSelectionStarted = System.nanoTime();
            List<TerrainShockfrontNode> dustNodes = !rehearsal && groundDistance < 640.0
                && groundEffects(state.effectProfile())
                ? state.terrainShockfrontField().activeDustNodes(groundDistance,
                    Math.max(1, frontierSpokeCount(impactLod) / slice.stride()),
                    dustLimit / slice.stride(), gameTime)
                : List.of();
            ClientPerformanceTelemetry.recordDustNodeSelectionNanos(
                Math.max(0L, System.nanoTime() - dustSelectionStarted));
            for (TerrainShockfrontNode node : dustNodes) {
                if (node.state() == TerrainShockfrontNode.State.READY) {
                    state.terrainShockfrontField().markEmitted(node, gameTime);
                }
            }
            impacts.add(new ImpactFrame(state.warheadId(), state.impactPosition(), age,
                state.visualScale(), state.visualSeed(), state.payloadType(),
                state.effectProfile(), rehearsal || ClientWarheadVisualManager.INSTANCE
                    .shouldRenderVolumetrics(state.warheadId()), group, state.profile(), impactLod,
                local, slice, state.terrainShockfrontField().snapshotSpokes(), dustNodes,
                nuclear ? GroundDustFrontRenderer.cloud(level, state.impactPosition(), cameraPosition,
                    state.visualSeed(), state.visualScale(), age, yieldRadiusScale, slice) : List.of(),
                dust ? BlastDustField.extract(level, state.impactPosition(), cameraPosition,
                    state.visualSeed(), age, nuclear, state.visualScale(), yieldRadiusScale, reach, state.ambientWind(),
                    cameraOrientation, slice, local) : List.of(),
                state.ambientWind(), gameTime,
                rawGroundDistance, groundDistance,
                age < 180 ? state.terminalWake(distance) : List.of()));
            if (!rehearsal) submitGpuImpact(state.warheadId(), state.impactPosition(), age, state.visualScale(),
                state.visualSeed(), state.payloadType(), state.effectProfile(), state.profile(),
                state.fireballLobes(), state.blastCloudLobes(), dustNodes,
                state.ambientWind());
        }
        BlastSkyLight.apply(context.levelState(), lightSource, brightest);
        GroundRippleRenderer.setFront(waves, water,
            water == null && !GroundRippleRenderer.needsSceneLight()
                ? null : BlastWaterSurface.sample(level, cameraPosition, gameTime),
            HAZE.sample(level, cameraPosition, gameTime + partialTick, camera.fogType), heat);
        /* Authoritative CPU fields remain warm even while verified GPU layers
           are selected, so a backend failure or runtime switch can recover on
           the next extraction frame without requiring another detonation. */
        NuclearParticleCloudRenderer.retainFields(activeNuclearCloudSeeds);
        ConventionalBlastParticleRenderer.retainFields(activeConventionalFieldSeeds);

        List<DebrisFrame> debris = new ArrayList<>();
        long debrisSnapshotStarted = System.nanoTime();
        List<ClientDebrisBatchManager.RenderSample> debrisSamples =
            ClientDebrisBatchManager.INSTANCE.snapshot(level, gameTime, partialTick,
                cameraPosition, cameraOrientation, MAX_DISTANCE);
        ClientPerformanceTelemetry.recordDebrisSnapshotNanos(
            Math.max(0L, System.nanoTime() - debrisSnapshotStarted));
        long movingBlockStateStarted = System.nanoTime();
        var models = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
        UUID lastBatch = null;
        Vec3 debrisWind = Vec3.ZERO;
        for (ClientDebrisBatchManager.RenderSample sample : debrisSamples) {
            if (!visibleSphere(cameraPosition, cameraOrientation, sample.position(),
                Math.max(4.0, sample.scale() * 4.0))) continue;
            BlockPos blockPosition = BlockPos.containing(sample.position());
            MovingBlockRenderState movingBlock = new MovingBlockRenderState();
            movingBlock.randomSeedPos = blockPosition;
            movingBlock.blockPos = blockPosition;
            movingBlock.blockState = sample.state();
            movingBlock.biome = level.hasChunkAt(blockPosition)
                ? level.getBiome(blockPosition) : null;
            movingBlock.cardinalLighting = CardinalLighting.DEFAULT;
            movingBlock.lightEngine = level.getLightEngine();
            if (!sample.batchId().equals(lastBatch)) {
                lastBatch = sample.batchId();
                debrisWind = Vec3.ZERO;
                for (ImpactVisualState impact : visibleImpacts) {
                    if (lastBatch.equals(impact.warheadId())) {
                        debrisWind = impact.ambientWind();
                        break;
                    }
                }
            }
            BlockStateModel model = models.get(sample.state());
            // Translucent blocks need normal depth ordering. Keep close-up
            // fragments on the full moving-block path for AO and modded models.
            boolean batch = cameraPosition.distanceToSqr(sample.position()) >= 48 * 48
                && !model.hasMaterialFlag(BakedQuad.FLAG_TRANSLUCENT);
            debris.add(new DebrisFrame(sample, movingBlock, debrisWind, batch ? model : null));
        }
        ClientPerformanceTelemetry.recordMovingBlockStateConstructionNanos(
            Math.max(0L, System.nanoTime() - movingBlockStateStarted));
        currentFrame = new RenderFrame(cameraPosition, cameraOrientation, camera.depthFar,
            List.copyOf(warheads), List.copyOf(impacts), List.copyOf(debris),
            BlastGust.sample(gameTime, partialTick), FalloutDrift.sample(gameTime, partialTick, cameraPosition));

        if (SharedConstants.IS_RUNNING_IN_IDE && gameTime != lastDebugTick
            && gameTime % 100L == 0L) {
            lastDebugTick = gameTime;
            DebugSnapshot debug = debugSnapshot();
            com.andye.warmod.WarMod.LOGGER.info(
                "Stage8 simulated={} represented={} spawned/tick={} culled={} debris={} backend={}",
                debug.activeParticles(), debug.representedParticles(), debug.spawnedParticlesPerTick(),
                debug.culledParticles(), debug.activeDebrisFragments(),
                debug.activeRenderBackend());
        }
        ClientPerformanceTelemetry.recordExplosionNanos(
            Math.max(0L, System.nanoTime() - extractionStarted));
    }

    private static void collectSubmits(final LevelRenderContext context) {
        RenderFrame frame = currentFrame;
        if (frame == RenderFrame.EMPTY || (frame.warheads().isEmpty()
            && frame.impacts().isEmpty() && frame.debris().isEmpty() && frame.gust() == null && frame.drift() == null)) return;
        PoseStack poseStack = context.poseStack();
        if (poseStack == null) return;
        if (!frame.impacts().isEmpty()) {
            GroundDustFrontRenderer.beginFrame();
        }
        for (WarheadFrame warhead : frame.warheads()) {
            renderWarhead(context, poseStack, frame, warhead);
        }
        WorldEffectParticles blastParticles = WorldEffectParticles.batch(frame.cameraOrientation(), frame.cameraPosition());
        for (ImpactFrame impact : frame.impacts()) {
            renderImpact(context, poseStack, frame, impact, blastParticles);
        }
        renderDebris(context, poseStack, frame, blastParticles);
        if (frame.drift() != null) {
            submitCloud(context, poseStack, blastParticles, WarheadRenderPipelines.NUCLEAR_SMOKE,
                (pose, buffer) -> BlastGustRenderer.drift(pose, buffer, frame.drift(),
                    frame.cameraPosition(), frame.cameraOrientation()));
        }
        if (frame.gust() != null) {
            submitCloud(context, poseStack, blastParticles, WarheadRenderPipelines.NUCLEAR_SMOKE,
                (pose, buffer) -> BlastGustRenderer.render(pose, buffer, frame.gust(),
                    frame.cameraPosition(), frame.cameraOrientation()));
        }
    }

    private static void renderWarhead(final LevelRenderContext context,
        final PoseStack poseStack, final RenderFrame frame, final WarheadFrame warhead) {
        Vec3 camera = frame.cameraPosition();
        var range = IcbmLongRangeRenderContext.create(camera, warhead.position(), frame.farPlane());
        var transform = range.transform();
        Vec3 relative = transform.renderedCenter().subtract(camera);
        if (!warhead.wake().isEmpty()) {
            poseStack.pushPose();
            poseStack.translate(-camera.x, -camera.y, -camera.z);
            context.submitNodeCollector().submitCustomGeometry(poseStack, IcbmRenderPipelines.trail(),
                (pose, buffer) -> IcbmSmokeTrailRenderer.render(pose, buffer, warhead.wake(),
                    range, frame.cameraOrientation()));
            poseStack.popPose();
        }
        double heat = WarheadVisualMath.descentHeat(warhead.heightAboveTarget(), warhead.velocity());
        double cone = coneActivation(warhead);
        if (transform.actualDistance() > 450) {
            poseStack.pushPose();
            poseStack.translate(relative.x, relative.y, relative.z);
            poseStack.mulPose(frame.cameraOrientation());
            context.submitNodeCollector().submitCustomGeometry(poseStack, IcbmRenderPipelines.glint(),
                (pose, buffer) -> IcbmExhaustRenderer.renderGlint(pose, buffer,
                    transform.actualDistance(), transform.compression(), false, heat, warhead.carried() ? cone : 0));
            poseStack.popPose();
        }
        poseStack.pushPose();
        poseStack.translate(relative.x, relative.y, relative.z);
        float compression = (float)transform.compression();
        poseStack.scale(compression, compression, compression);
        Quaternionf orientation = rotationToVelocity(warhead.velocity());
        poseStack.mulPose(orientation);
        poseStack.pushPose();
        float readability = transform.meshScale() / compression;
        poseStack.scale(readability, readability, readability);
        context.submitNodeCollector().submitCustomGeometry(poseStack,
            BlockbenchModelRenderType.SOLID,
            (pose, buffer) -> IcbmMissileMesh.renderWarhead(pose, buffer,
                warhead.yield(), warhead.deliveryMode(), warhead.clusterIndex(),
                warhead.clusterCount(), warhead.packedLight()));
        poseStack.popPose();
        if (warhead.carried()) {
            // The visible shock and plasma are one envelope. The cool
            // vapour bands are for unheated conventional payloads only.
            context.submitNodeCollector().submitCustomGeometry(poseStack, IcbmRenderPipelines.glint(),
                (pose, buffer) -> IcbmExhaustRenderer.renderBow(pose, buffer, heat,
                    cone, transform.actualDistance(), compression, relative, orientation,
                    warhead.elapsedTicks()));
            poseStack.popPose();
            return;
        }
        context.submitNodeCollector().submitCustomGeometry(poseStack,
            WarheadRenderPipelines.CONE,
            (pose, buffer) -> ShockConeMesh.render(pose,
                OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression), warhead.lod(),
                warhead.progress(), warhead.elapsedTicks(), warhead.remainingTicks(),
                warhead.visualSeed(), cone));
        context.submitNodeCollector().submitCustomGeometry(poseStack,
            WarheadRenderPipelines.VAPOR_BAND,
            (pose, buffer) -> VaporBandRenderer.render(pose,
                OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression), warhead.lod(),
                warhead.elapsedTicks(), warhead.visualSeed(), warhead.progress(),
                (float) cone,
                (float) WarheadVisualMath.coneFade(warhead.remainingTicks())));
        context.submitNodeCollector().submitCustomGeometry(poseStack,
            WarheadRenderPipelines.REENTRY_PLASMA,
            (pose, buffer) -> ReentryHeatingRenderer.renderBowShock(pose, buffer,
                warhead.lod(), warhead.progress(), warhead.elapsedTicks(),
                warhead.remainingTicks(), warhead.velocity(), warhead.visualSeed()));
        context.submitNodeCollector().submitCustomGeometry(poseStack,
            WarheadRenderPipelines.REENTRY_PLASMA,
            (pose, buffer) -> ReentryHeatingRenderer.renderGlow(pose, buffer,
                warhead.lod(), warhead.progress(), warhead.elapsedTicks(),
                warhead.remainingTicks(), warhead.velocity(), warhead.visualSeed()));
        context.submitNodeCollector().submitCustomGeometry(poseStack,
            WarheadRenderPipelines.REENTRY_PLASMA,
            (pose, buffer) -> ReentryHeatingRenderer.renderFilaments(pose, buffer,
                warhead.lod(), warhead.progress(), warhead.elapsedTicks(),
                warhead.remainingTicks(), warhead.velocity(), warhead.visualSeed()));
        poseStack.popPose();
    }

    private static void renderImpact(final LevelRenderContext context,
        final PoseStack poseStack, final RenderFrame frame, final ImpactFrame impact,
        final WorldEffectParticles blastParticles) {
        // Keep the final stretch of the arc in the sky after the missile is gone.
        if (!impact.wake().isEmpty()) {
            Vec3 camera = frame.cameraPosition();
            var range = IcbmLongRangeRenderContext.create(camera, impact.position(), frame.farPlane());
            float fade = (float) (1.0 - impact.ageTicks() / 180.0);
            poseStack.pushPose();
            poseStack.translate(-camera.x, -camera.y, -camera.z);
            context.submitNodeCollector().submitCustomGeometry(poseStack, IcbmRenderPipelines.trail(),
                (pose, buffer) -> IcbmSmokeTrailRenderer.render(pose,
                    OpticalEnvelopeVertexConsumer.scale(buffer, fade * fade),
                    impact.wake(), range, frame.cameraOrientation()));
            poseStack.popPose();
        }
        // Match the carrier projection for the remote cloud and flash. Keep
        // all propagation, listener-local terrain and sound in world space.
        var transform = IcbmLongRangeTransform.create(frame.cameraPosition(), impact.position(), frame.farPlane());
        Vec3 relative = transform.renderedCenter().subtract(frame.cameraPosition());
        float compression = (float)transform.compression();
        if (impact.effectProfile() == WarheadEffectProfile.ANTI_AIR_INTERCEPTION) {
            if (impact.ageTicks() < InterceptBurstRenderer.LIFETIME) {
                poseStack.pushPose();
                poseStack.translate(relative.x, relative.y, relative.z);
                poseStack.mulPose(frame.cameraOrientation());
                poseStack.scale(compression, compression, compression);
                context.submitNodeCollector().submitCustomGeometry(poseStack, IcbmRenderPipelines.glint(),
                    (pose, buffer) -> InterceptBurstRenderer.render(pose,
                        OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression), impact.ageTicks(),
                        impact.visualSeed(), transform.actualDistance()));
                poseStack.popPose();
            }
            return;
        }
        float yieldRadiusScale = WarheadYieldScaling.radiusScale(
            impact.payloadType(), impact.visualScale());
        float yieldThicknessScale = (float) Math.sqrt(yieldRadiusScale);
        float thicknessScale = (float) impact.profile().shockwaveThicknessScale()
            * yieldThicknessScale;
        float alphaScale = (float) impact.profile().shockwaveAlphaScale()
            * Mth.clamp(yieldThicknessScale, 0.72F, 1.28F);
        float rangeFade = visualRangeFade(impact.payloadType(), impact.visualScale(),
            impact.rawGroundDistance());
        float cpuFireballWeight = cpuImpactLayerWeight(impact,
            VisualLayer.FIREBALL);
        float cpuCloudSmokeWeight = cpuImpactLayerWeight(impact,
            VisualLayer.MUSHROOM_CLOUD);
        float cpuGroundDustWeight = cpuImpactLayerWeight(impact,
            VisualLayer.GROUND_DUST);
        float cpuSmokeShroudWeight = cpuImpactLayerWeight(impact,
            VisualLayer.SMOKE_SHROUD);
        boolean gpuFireball = cpuFireballWeight <= 0.001F;
        boolean gpuCloudSmoke = cpuCloudSmokeWeight <= 0.001F;
        boolean gpuGroundDust = cpuGroundDustWeight <= 0.001F;

        poseStack.pushPose();
        poseStack.translate(relative.x, relative.y, relative.z);
        poseStack.scale(compression, compression, compression);
        double rawAirRadius = WarheadVisualMath.airShockwaveRadius(
            impact.ageTicks(), yieldRadiusScale);
        double visualAirRadius = visualGroundDistance(impact.payloadType(),
            impact.visualScale(), rawAirRadius);
        // Inside the wave, the entire sphere can fall outside the
        // grazing-angle band. In that case all fragments would be transparent.
        if (rangeFade > 0.001F && PressureWaveSphereRenderer.visible(visualAirRadius,
                transform.actualDistance(), impact.ageTicks(), thicknessScale, yieldRadiusScale)) {
            context.submitNodeCollector().submitCustomGeometry(poseStack,
                WarheadRenderPipelines.PRESSURE_SHELL,
                (pose, buffer) -> PressureWaveSphereRenderer.render(pose,
                    OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression),
                    visualAirRadius, impact.ageTicks(), thicknessScale,
                    alphaScale * rangeFade, yieldRadiusScale, impact.lod()));
        }
        // The pressure shell and surface spray describe the same front.
        // Joining unrelated terrain samples with a fullbright ribbon drew
        // long white segments across gaps in the canopy and steep valleys.
        poseStack.popPose();

        CloudCluster cloud = impact.cloud();
        boolean renderCloud = impact.payloadType() == WarheadPayloadType.NUCLEAR
            ? cloud != null : impact.renderVolumetrics();

        poseStack.pushPose();
        Vec3 actual = impact.position().subtract(frame.cameraPosition());
        poseStack.translate(actual.x, actual.y, actual.z);
        if (groundEffects(impact.effectProfile()) && !gpuGroundDust) {
            submitCloud(context, poseStack, blastParticles, WarheadRenderPipelines.NUCLEAR_SMOKE,
                (pose, buffer) -> GroundDustFrontRenderer.render(pose,
                    OpticalEnvelopeVertexConsumer.scale(buffer, cpuGroundDustWeight),
                    impact.dustNodes(), impact.position(), impact.gameTime(), impact.lod(),
                    (float) impact.profile().shockwaveParticleDensityScale()
                        * yieldThicknessScale,
                    impact.payloadType() == WarheadPayloadType.NUCLEAR,
                    frame.cameraOrientation()));
        }

        if (!impact.crest().isEmpty()) {
            submitCloud(context, poseStack, blastParticles, WarheadRenderPipelines.NUCLEAR_SMOKE,
                (pose, buffer) -> GroundDustFrontRenderer.renderCrest(pose, buffer,
                    impact.crest(), frame.cameraOrientation()));
        }

        poseStack.popPose();
        poseStack.pushPose();
        poseStack.translate(relative.x, relative.y, relative.z);
        poseStack.scale(compression, compression, compression);
        if (!impact.dustField().isEmpty()) {
            submitCloud(context, poseStack, blastParticles, WarheadRenderPipelines.NUCLEAR_SMOKE,
                (pose, buffer) -> BlastDustField.render(pose,
                    OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression),
                    impact.dustField(), frame.cameraOrientation(), impact.view()));
        }
        if (renderCloud || impact.payloadType() == WarheadPayloadType.NUCLEAR) {
            submitCloud(context, poseStack, blastParticles,
                WarheadRenderPipelines.NUCLEAR_SMOKE,
                (pose, buffer) -> TerrainSettledSmokeRenderer.render(pose,
                    OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression),
                    impact.shockfrontSpokes(), impact.position(), impact.ageTicks(),
                    impact.visualScale(), impact.visualSeed(), impact.lod(),
                    impact.payloadType() == WarheadPayloadType.NUCLEAR,
                    frame.cameraOrientation(), impact.slice(), impact.view()));
        }

        if (impact.payloadType() == WarheadPayloadType.NUCLEAR) {
            if (renderCloud) {
                /* One translucent batch sorts fire and ash together. A separate
                   fire pass painted hot rear billows over foreground smoke and
                   submitted the same cooling particle more than once. */
                submitCloud(context, poseStack, blastParticles,
                    WarheadRenderPipelines.NUCLEAR_SMOKE,
                    (pose, buffer) -> {
                        buffer = OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression);
                        try (CloudBatch batch = CloudBatch.begin(impact.view(), frame.cameraOrientation(),
                                frame.cameraPosition().y, compression)) {
                            NuclearParticleCloudRenderer.renderCloud(pose, buffer,
                                cloud.ageTicks(), cloud.visualScale(), cloud.profile(),
                                cloud.visualSeed(), impact.lod(), cloud.sources(),
                                frame.cameraOrientation(), cloud.ambientWind(), impact.view(), batch);
                            NuclearCentralColumnRenderer.renderFire(pose, buffer,
                                cloud.ageTicks(), cloud.visualScale(), cloud.visualSeed(),
                                impact.lod(), true, frame.cameraOrientation(), impact.view(), batch);
                            NuclearCentralColumnRenderer.renderFire(pose, buffer,
                                cloud.ageTicks(), cloud.visualScale(), cloud.visualSeed(),
                                impact.lod(), false, frame.cameraOrientation(), impact.view(), batch);
                            NuclearCentralColumnRenderer.renderSmoke(pose, buffer,
                                cloud.ageTicks(), cloud.visualScale(), cloud.visualSeed(),
                                impact.lod(), frame.cameraOrientation(), impact.view(), batch);
                            if (batch != null) batch.finish(pose, buffer);
                        }
                    });
            }
            if (impact.ageTicks() < WarheadVisualMath.FLASH_TICKS && renderCloud) {
                double distance = transform.actualDistance();
                SubmitNodeCollector.CustomGeometryRenderer glare = (pose, buffer) ->
                    NuclearFlashRenderer.render(pose, buffer, impact.ageTicks(), distance,
                        impact.visualScale(), frame.cameraOrientation());
                if (WarheadRenderPipelines.compatibilityRendererActive()) {
                    // Iris sorts entity quads by their centre. Put the glare on
                    // the near face of the blast, preserving angular position.
                    double front = 1.0 - Math.min(0.32, 155 / Math.max(1, distance));
                    Vec3 offset = actual.scale(front - 1);
                    poseStack.pushPose();
                    poseStack.translate(offset.x, offset.y, offset.z);
                    poseStack.scale((float) front, (float) front, (float) front);
                    context.submitNodeCollector().submitCustomGeometry(poseStack,
                        WarheadRenderPipelines.NUCLEAR_SMOKE, (pose, buffer) -> glare.render(pose,
                            OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression * front)));
                    poseStack.popPose();
                } else {
                    blastParticles.add(poseStack.last(), WorldEffectParticles.GLARE, glare);
                }
            }
        } else if (renderCloud) {
            if (!gpuFireball) {
                submitCloud(context, poseStack, blastParticles,
                    WarheadRenderPipelines.NUCLEAR_SMOKE,
                    (pose, buffer) -> ConventionalBlastVisualV5.renderThermal(
                        pose, OpticalEnvelopeVertexConsumer.scale(
                            OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression), cpuFireballWeight),
                        impact.ageTicks(), impact.visualScale(),
                        impact.visualSeed(), impact.lod(), frame.cameraOrientation()));
            }
            if (!gpuCloudSmoke) {
                submitCloud(context, poseStack, blastParticles,
                    WarheadRenderPipelines.NUCLEAR_SMOKE,
                    (pose, buffer) -> ConventionalBlastVisualV5.renderSmokeCore(
                        pose, OpticalEnvelopeVertexConsumer.scale(
                            OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression), cpuCloudSmokeWeight),
                        impact.ageTicks(), impact.visualScale(), impact.profile(),
                        impact.visualSeed(), impact.lod(), frame.cameraOrientation()));
                submitCloud(context, poseStack, blastParticles,
                    WarheadRenderPipelines.NUCLEAR_SMOKE,
                    (pose, buffer) -> ConventionalBlastVisualV5.renderSmoke(
                        pose, OpticalEnvelopeVertexConsumer.scale(
                            OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression), cpuCloudSmokeWeight),
                        impact.ageTicks(), impact.visualScale(), impact.profile(),
                        impact.visualSeed(), impact.lod(), frame.cameraOrientation()));
            }
            if (cpuSmokeShroudWeight > 0.001F) {
                submitCloud(context, poseStack, blastParticles,
                    WarheadRenderPipelines.NUCLEAR_SMOKE,
                    (pose, buffer) -> ConventionalBlastVisualV5.renderSmokeShroud(
                        pose, OpticalEnvelopeVertexConsumer.scale(
                            OpticalEnvelopeVertexConsumer.worldDepth(buffer, compression), cpuSmokeShroudWeight),
                        impact.ageTicks(), impact.visualScale(), impact.visualSeed(),
                        impact.lod(), frame.cameraOrientation()));
            }
        }
        poseStack.popPose();
    }

    private static void submitCloud(final LevelRenderContext context, final PoseStack stack,
        final WorldEffectParticles particles, final RenderType irisType,
        final SubmitNodeCollector.CustomGeometryRenderer renderer) {
        if (WarheadRenderPipelines.compatibilityRendererActive()) {
            context.submitNodeCollector().submitCustomGeometry(stack, irisType, renderer);
        } else {
            particles.add(stack, renderer);
        }
    }

    /**
     * The persistent nuclear field and its column share a continuous flow and
     * thermal clock. Keep those layers together until the GPU emitters support
     * the same dynamics; pressure and terrain layers can route independently.
     */
    private static float cpuImpactLayerWeight(final ImpactFrame impact,
        final VisualLayer layer) {
        if (WarheadEffectPreview.isPreview(impact.id())) return 1.0F;
        if (impact.payloadType() == WarheadPayloadType.NUCLEAR
            && (layer == VisualLayer.STEM || layer == VisualLayer.MUSHROOM_CLOUD || layer == VisualLayer.FIREBALL))
            return 1.0F;
        return GpuParticleEngine.cpuOpticalWeight(layer);
    }

    private static boolean gpuImpactLayerRequested(final WarheadPayloadType payloadType,
        final VisualLayer layer) {
        if (!GpuParticleEngine.shouldSubmitGpu(layer)) return false;
        return payloadType != WarheadPayloadType.NUCLEAR
            || (layer != VisualLayer.STEM && layer != VisualLayer.MUSHROOM_CLOUD && layer != VisualLayer.FIREBALL);
    }

    private static void submitGpuImpact(final UUID warheadId, final Vec3 position,
        final double ageTicks,
        final float visualScale, final long seed, final WarheadPayloadType payloadType,
        final WarheadEffectProfile effect, final WarheadClientVisualProfile profile,
        final List<FireballLobe> fireballLobes, final List<BlastCloudLobe> cloudLobes,
        final List<TerrainShockfrontNode> dustNodes, final Vec3 ambientWind) {
        if (!GpuParticleEngine.isGpuReady()) return;
        boolean nuclear = payloadType == WarheadPayloadType.NUCLEAR;
        float scale = Math.max(0.15F, visualScale);
        int folded = (int) (seed ^ seed >>> 32);
        float bounds = nuclear ? 180.0F + scale * 96.0F : 38.0F + scale * 28.0F;
        float temporalImportance = ageTicks < (nuclear ? 80.0 : 28.0) ? 1.35F : 1.0F;
        EffectHandle vfx = GpuParticleEngine.beginEffect(
            nuclear ? EffectClass.NUCLEAR : EffectClass.CONVENTIONAL,
            GpuParticleEngine.stableId(warheadId), position, bounds, temporalImportance);
        if (gpuImpactLayerRequested(payloadType, VisualLayer.FIREBALL)
            && ageTicks < (nuclear ? 48.0 : 22.0)) {
            float fade = (float) Math.max(0.0,
                1.0 - ageTicks / (nuclear ? 48.0 : 22.0));
            vfx.submitLayer(VisualLayer.FIREBALL, new EmitterCommand(position,
                new Vec3(0.0, nuclear ? 3.8 : 2.2, 0.0), scale,
                nuclear ? 2.8F : 1.25F, 1.0F, nuclear ? 0.58F : 0.34F, 0.06F,
                nuclear ? 3.4F : 0.85F,
                (nuclear ? 5.0F : 1.8F) * scale,
                (nuclear ? 6.2F : 3.5F) * scale,
                Math.max(12, Math.round((nuclear ? 1_800.0F : 700.0F) * fade)),
                folded, ParticleType.EXPLOSION_FIRE, 0));
        }
        if (gpuImpactLayerRequested(payloadType, VisualLayer.FIREBALL)
            && profile != null && fireballLobes != null
            && ageTicks >= profile.fireballGrowthStartTick()
            && ageTicks < profile.fireballCoolingEndTick()) {
            int limit = Math.min(nuclear ? 128 : 48, fireballLobes.size());
            double rawGrowth = Mth.clamp((ageTicks - profile.fireballGrowthStartTick())
                / Math.max(1.0, profile.fireballGrowthEndTick()
                    - profile.fireballGrowthStartTick()), 0.0, 1.0);
            double growth = rawGrowth * rawGrowth * (3.0 - 2.0 * rawGrowth);
            float geometryScale = nuclear ? 1.0F : Mth.clamp(scale, 0.45F, 1.5F);
            List<EmitterCommand> structure = new ArrayList<>(limit);
            for (int visible = 0; visible < limit; visible++) {
                FireballLobe lobe = fireballLobes.get(
                    (int) ((long) visible * fireballLobes.size() / limit));
                if (ageTicks < lobe.spawnDelayTicks()) continue;
                Vec3 center = position.add(lobe.baseOffset().scale(growth * geometryScale));
                float radius = (float) Math.max(0.35, lobe.baseRadius()
                    * lobe.expansionMultiplier() * (0.18 + growth * 0.82) * geometryScale);
                float particleSize = nuclear ? Math.min(4.2F, radius * 0.28F)
                    : Math.min(1.8F, radius * 0.32F);
                structure.add(new EmitterCommand(center,
                    new Vec3(0.0, 1.4 + lobe.riseSpeed() * 0.45, 0.0),
                    scale, nuclear ? 2.8F : 1.4F, 1.0F, 0.52F, 0.05F,
                    particleSize, radius * 0.45F, radius * 0.20F,
                    nuclear ? 72 : 38, folded ^ visible * 0x632BE5AB,
                    ParticleType.EXPLOSION_FIRE, 0));
            }
            vfx.submitLayer(VisualLayer.FIREBALL, structure);
        }
        if (profile != null && cloudLobes != null && !cloudLobes.isEmpty()
            && ageTicks >= profile.smokeStartTick()
            && ageTicks < profile.cloudDissipationEndTick()) {
            int limit = Math.min(nuclear ? 192 : 72, cloudLobes.size());
            List<EmitterCommand> cap = new ArrayList<>();
            float geometryScale = nuclear ? 1.0F : Mth.clamp(scale, 0.55F, 1.45F);
            for (int visible = 0; visible < limit; visible++) {
                BlastCloudLobe lobe = cloudLobes.get(
                    (int) ((long) visible * cloudLobes.size() / limit));
                Vec3 local = BlastCloudRenderer.center(lobe, profile, ageTicks,
                    geometryScale, ambientWind);
                if (local == null || !local.isFinite()) continue;
                Vec3 center = position.add(local);
                boolean stemLayer = lobe.flowRole() == BlastCloudFlowRole.STEM;
                if (nuclear && stemLayer) continue;
                float radius = (float) Math.max(0.6, lobe.baseRadius() * geometryScale);
                Vec3 radial = new Vec3(local.x, 0.0, local.z);
                Vec3 windVelocity = ambientWind == null || !ambientWind.isFinite()
                    ? Vec3.ZERO : new Vec3(ambientWind.x, 0.0, ambientWind.z)
                        .scale(nuclear && !stemLayer ? 0.42 : 0.12);
                Vec3 velocity = (stemLayer ? new Vec3(0.0, 0.72, 0.0)
                    : (radial.lengthSqr() < 1.0E-6 ? Vec3.ZERO : radial.normalize())
                        .scale(nuclear ? 0.20 : 0.12).add(0.0,
                            nuclear ? 0.34 : 0.22, 0.0)).add(windVelocity);
                int colourRed = Mth.clamp(lobe.red(), 0, 255);
                int colourGreen = Mth.clamp(lobe.green(), 0, 255);
                int colourBlue = Mth.clamp(lobe.blue(), 0, 255);
                float fade = (float) Math.max(0.0, 1.0
                    - BlastCloudRenderer.dissipationProgress(profile, ageTicks));
                if (fade <= 0.015F) continue;
                float cardSize = nuclear ? Math.min(4.6F, radius * 0.30F)
                    : Math.min(2.2F, radius * 0.34F);
                EmitterCommand command = new EmitterCommand(center, velocity, scale,
                    nuclear ? 7.5F : 8.0F, colourRed / 255.0F,
                    colourGreen / 255.0F, colourBlue / 255.0F,
                    Math.max(0.05F, lobe.opacity() * fade), cardSize,
                    radius * (stemLayer ? 0.54F : 0.72F), radius * 0.16F,
                    Math.max(4, Math.round((nuclear ? 38 : 28) * fade)),
                    folded ^ visible * 0x9E3779B9,
                    ParticleType.EXPLOSION_SMOKE, 0, stemLayer ? 1.2F : 1.4F);
                cap.add(command);
            }
            if (gpuImpactLayerRequested(payloadType, VisualLayer.MUSHROOM_CLOUD))
                vfx.submitLayer(VisualLayer.MUSHROOM_CLOUD, cap);
        }
        if (!nuclear && gpuImpactLayerRequested(payloadType, VisualLayer.SMOKE_SHROUD)) {
            List<EmitterCommand> shroud = smokeShroudEmitters(position, ageTicks,
                scale, seed);
            if (!shroud.isEmpty()) vfx.submitLayer(VisualLayer.SMOKE_SHROUD, shroud);
        }
        if (!gpuImpactLayerRequested(payloadType, VisualLayer.GROUND_DUST)
            || !groundEffects(effect) || dustNodes.isEmpty()) return;
        int limit = Math.min(192, dustNodes.size());
        List<EmitterCommand> groundDetail = new ArrayList<>(limit + limit / 4);
        for (int visible = 0; visible < limit; visible++) {
            TerrainShockfrontNode node = dustNodes.get(
                (int) ((long) visible * dustNodes.size() / limit));
            long nodeSeed = seed ^ node.surfaceBlock().asLong();
            int tint = node.tintColor();
            float red = ((tint >> 16) & 255) / 255.0F;
            float green = ((tint >> 8) & 255) / 255.0F;
            float blue = (tint & 255) / 255.0F;
            Vec3 delta = node.position().subtract(position);
            Vec3 radial = new Vec3(delta.x, 0.0, delta.z);
            radial = radial.lengthSqr() < 1.0E-6 ? Vec3.ZERO : radial.normalize();
            int emitterSeed = (int) (nodeSeed ^ nodeSeed >>> 32);
            groundDetail.add(new EmitterCommand(node.position(),
                radial.scale(0.16).add(0.0, 0.32 + scale * 0.10, 0.0),
                scale, 3.2F, red, green, blue, 0.48F + scale * 0.12F,
                0.55F + scale * 0.28F, 0.72F, 0.24F, 2,
                emitterSeed, ParticleType.GROUND_DUST, 1, 1.0F,
                VisualLayer.GROUND_DUST, new Vec3(0.0, 1.0, 0.0), 1));
            if ((emitterSeed & 3) == 0) {
                groundDetail.add(new EmitterCommand(node.position().add(0.0, 0.12, 0.0),
                    radial.scale(0.42).add(0.0, 0.72 + scale * 0.18, 0.0),
                    scale, 1.4F, 1.0F, 0.72F, 0.24F, 0.78F,
                    0.24F + scale * 0.10F, 0.34F, 0.52F, 1,
                    emitterSeed ^ 0x45D9F3B, ParticleType.EXPLOSION_FIRE, 0, 1.1F,
                    VisualLayer.GROUND_DUST, radial, 2));
            }
        }
        vfx.submitLayer(VisualLayer.GROUND_DUST, groundDetail);
    }

    private static List<EmitterCommand> smokeShroudEmitters(final Vec3 position,
        final double ageTicks, final float scale, final long seed) {
        if (!ConventionalSmokeShroudPolicy.active(ageTicks)) return List.of();
        float weight = ConventionalSmokeShroudPolicy.coverage(ageTicks)
            * ConventionalSmokeShroudPolicy.systemFade(ageTicks);
        if (weight <= 0.01F) return List.of();
        float bodyRadius = (2.0F + 13.5F * scale) * 0.82F;
        int count = 32;
        ArrayList<EmitterCommand> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            long random = mix64(seed ^ 0x5348524F55445F47L
                ^ index * 0x9E3779B97F4A7C15L);
            double angle = (index + unit(random, 0)) / count * Math.PI * 2.0;
            double radius = bodyRadius * (0.66 + unit(random, 1) * 0.34);
            Vec3 radial = new Vec3(Math.cos(angle), 0.0, Math.sin(angle));
            Vec3 center = position.add(radial.scale(radius)).add(0.0,
                0.8 + unit(random, 2) * bodyRadius * 0.95, 0.0);
            float tone = 0.24F + unit(random, 3) * 0.30F;
            result.add(new EmitterCommand(center,
                radial.scale(0.05 + unit(random, 4) * 0.08)
                    .add(0.0, 0.05 + unit(random, 5) * 0.14, 0.0),
                scale, ConventionalSmokeShroudPolicy.individualLifetime(
                    unit(random, 6)) / 20.0F,
                tone, tone, Math.min(0.62F, tone + 0.025F),
                0.12F + weight * 0.12F, 0.75F + scale * 0.42F,
                bodyRadius * 0.18F, bodyRadius * 0.035F, 1,
                (int) (random ^ random >>> 32), ParticleType.EXPLOSION_SMOKE,
                0, 1.15F, VisualLayer.SMOKE_SHROUD, radial, 0));
        }
        return List.copyOf(result);
    }

    private static void renderDebris(final LevelRenderContext context,
        final PoseStack poseStack, final RenderFrame frame, final WorldEffectParticles blastParticles) {
        if (frame.debris().isEmpty()) return;
        submitCloud(context, poseStack, blastParticles, WarheadRenderPipelines.NUCLEAR_SMOKE,
            (pose, buffer) -> renderDebrisTrails(pose, buffer, frame.debris(),
                frame.cameraPosition(), frame.cameraOrientation()));
        boolean hasDistant = false;
        for (DebrisFrame debris : frame.debris()) {
            if (debris.distantModel() != null) {
                hasDistant = true;
                continue;
            }
            poseStack.pushPose();
            positionFragment(poseStack, debris.sample(), frame.cameraPosition());
            context.submitNodeCollector().submitMovingBlock(poseStack, debris.movingBlock(), 0);
            poseStack.popPose();
        }
        if (!hasDistant) return;

        // One atlas draw instead of resolving a separate render group for
        // every face of every tumbling block. Preserve baked geometry, tint,
        // lighting and rotation, including the holes in leaves and fences.
        var colors = Minecraft.getInstance().getBlockColors();
        context.submitNodeCollector().submitCustomGeometry(poseStack, RenderTypes.cutoutMovingBlock(),
            (pose, buffer) -> {
                var renderer = new ModelBlockRenderer(false, false, colors);
                var poses = new PoseStack();
                BlockQuadOutput output = (x, y, z, quad, instance) -> {
                    poses.pushPose();
                    poses.translate(x, y, z);
                    buffer.putBakedQuad(poses.last(), quad, instance);
                    poses.popPose();
                };
                for (DebrisFrame debris : frame.debris()) {
                    if (debris.distantModel() == null) continue;
                    poses.last().set(pose);
                    positionFragment(poses, debris.sample(), frame.cameraPosition());
                    var block = debris.movingBlock();
                    renderer.tesselateBlock(output, 0, 0, 0, block, block.blockPos, block.blockState,
                        debris.distantModel(), block.blockState.getSeed(block.randomSeedPos));
                }
            });
    }

    private static void positionFragment(PoseStack poses, ClientDebrisBatchManager.RenderSample sample,
        Vec3 camera) {
        poses.translate(sample.position().subtract(camera));
        poses.scale(sample.scale(), sample.scale(), sample.scale());
        poses.mulPose(new Quaternionf().rotationXYZ(
            (float) sample.spin().x * sample.age(),
            (float) sample.spin().y * sample.age(),
            (float) sample.spin().z * sample.age()));
        poses.translate(-0.5, -0.5, -0.5);
    }

    private static void renderDebrisTrails(final PoseStack.Pose pose,
        final com.mojang.blaze3d.vertex.VertexConsumer buffer,
        final List<DebrisFrame> debrisFrames, final Vec3 cameraPosition,
        final Quaternionf cameraOrientation) {
        for (DebrisFrame debris : debrisFrames) {
            DebrisTrailRendererV7.render(pose, buffer, debris.sample(),
                debris.wind(), cameraPosition, cameraOrientation);
        }
    }

    // Assign each source exactly once, before frustum culling. A chain A-B-C
    // must never count B twice or let one local leader hide another's sources.
    static Map<UUID, CloudCluster> cloudGroups(List<ImpactVisualState> impacts,
            WarheadEffectPreview.Sample preview, long gameTime, double partialTick) {
        var clouds = new HashMap<UUID, CloudCluster>();
        var slots = new ArrayList<CloudGroup>();
        for (ImpactVisualState impact : impacts) {
            if (impact.payloadType() != WarheadPayloadType.NUCLEAR) continue;
            boolean rehearsal = preview != null && impact == preview.state();
            if (!rehearsal && impact.isExpired(gameTime, partialTick)) continue;
            double age = rehearsal ? preview.age()
                : WarheadVisualTiming.age(impact.payloadType(), impact.ageTicks(gameTime, partialTick));
            var candidate = new CloudGroup(impact, age);
            CloudGroup leader = candidate;
            for (var slot : slots) {
                if (slot.accepts(candidate)) {
                    leader = slot;
                    break;
                }
            }
            if (leader == candidate) slots.add(leader);
            leader.add(impact, age);
        }
        for (var group : slots) clouds.put(group.anchor.warheadId(), group.cluster());
        return clouds;
    }

    private static final class CloudGroup {
        final ImpactVisualState anchor;
        final double age, radius;
        final ArrayList<NuclearCloudSource> sources = new ArrayList<>();
        double volume, largest;

        CloudGroup(ImpactVisualState anchor, double age) {
            this.anchor = anchor;
            this.age = age;
            radius = 82.0 * Math.max(0.55, WarheadYieldScaling.radiusScale(
                anchor.payloadType(), anchor.visualScale()));
        }

        boolean accepts(CloudGroup other) {
            return anchor.effectProfile() == other.anchor.effectProfile()
                && withinCloud(age, anchor.impactPosition(), radius,
                    other.age, other.anchor.impactPosition(), other.radius);
        }

        void add(ImpactVisualState source, double sourceAge) {
            double scale = Math.max(0.05, source.visualScale());
            volume += scale * scale * scale;
            largest = Math.max(scale, largest);
            sources.add(new NuclearCloudSource.Basic(source.impactPosition().subtract(anchor.impactPosition()),
                sourceAge, source.visualScale(), source.visualSeed()));
        }

        CloudCluster cluster() {
            return new CloudCluster(age, (float)Math.min(largest * 1.90, Math.cbrt(volume)),
                anchor.visualSeed(), anchor.profile(), anchor.ambientWind(), List.copyOf(sources));
        }
    }

    static boolean withinCloud(double age, Vec3 center, double radius,
                               double otherAge, Vec3 other, double otherRadius) {
        double reach = Math.max(radius, otherRadius);
        return Math.abs(age - otherAge) <= 180 && center.distanceToSqr(other) <= reach * reach;
    }

    public static DebugSnapshot debugSnapshot() {
        GpuParticleEngine.DebugSnapshot gpu = GpuParticleEngine.debugSnapshot();
        if (GpuParticleEngine.effectiveBackend()
            == GpuParticleEngine.EffectiveBackend.GPU) {
            return new DebugSnapshot((int) Math.min(Integer.MAX_VALUE, gpu.activeParticles()),
                (int) Math.min(Integer.MAX_VALUE, gpu.visibleParticles()), 0,
                (int) Math.min(Integer.MAX_VALUE, gpu.culledParticles()),
                ClientDebrisBatchManager.INSTANCE.activeFragmentCount(),
                "gpu_compute_simulation_indirect_draw");
        }
        ConventionalBlastVisualV5.DebugSnapshot conventional =
            ConventionalBlastVisualV5.debugSnapshot();
        ConventionalBlastParticleRenderer.DebugSnapshot returnFront =
            ConventionalBlastParticleRenderer.debugSnapshot();
        NuclearParticleCloudRenderer.DebugSnapshot nuclear =
            NuclearParticleCloudRenderer.debugSnapshot();
        return new DebugSnapshot(
            conventional.activeParticles() + returnFront.activeParticles()
                + nuclear.simulatedParticles(),
            conventional.activeParticles() + returnFront.activeParticles()
                + nuclear.representedParticles(),
            conventional.spawnedParticlesPerTick() + returnFront.spawnedParticlesPerTick()
                + nuclear.spawnedSimulatedParticlesPerTick(),
            conventional.culledParticles() + returnFront.culledParticles()
                + nuclear.culledSimulatedParticles(),
            ClientDebrisBatchManager.INSTANCE.activeFragmentCount(),
            WarheadRenderPipelines.compatibilityRendererActive()
                ? "cpu_simulation_fabric_draw"
                : "cpu_simulation_custom_gl_draw");
    }

    private static double visualGroundDistance(final WarheadPayloadType payloadType,
        final float visualScale, final double rawDistance) {
        if (payloadType == WarheadPayloadType.NUCLEAR) return rawDistance;
        return Math.min(rawDistance, WarheadVisualMath.airReach(false, visualScale));
    }

    private static float visualRangeFade(final WarheadPayloadType payloadType,
        final float visualScale, final double rawDistance) {
        if (payloadType == WarheadPayloadType.NUCLEAR) return 1.0F;
        double limit = WarheadVisualMath.airReach(false, visualScale);
        if (rawDistance <= limit - 24.0) return 1.0F;
        return Mth.clamp((float) ((limit + 12.0 - rawDistance) / 36.0), 0.0F, 1.0F);
    }

    private static boolean visibleSphere(final Vec3 cameraPosition,
        final Quaternionf cameraOrientation, final Vec3 center, final double radius) {
        Vec3 delta = center.subtract(cameraPosition);
        double distance = delta.length();
        if (!Double.isFinite(distance)) return false;
        if (distance <= radius * 1.25 + 16.0) return true;
        Vector3f forward = new Vector3f(0.0F, 0.0F, -1.0F)
            .rotate(cameraOrientation);
        if (forward.lengthSquared() < 1.0E-6F) return true;
        forward.normalize();
        double facing = (delta.x * forward.x + delta.y * forward.y
            + delta.z * forward.z) / Math.max(1.0E-6, distance);
        double angularAllowance = Math.min(0.74,
            radius * 1.35 / Math.max(1.0, distance));
        return facing + angularAllowance > 0.04;
    }

    private static boolean groundEffects(final WarheadEffectProfile effect) {
        return effect != WarheadEffectProfile.ANTI_AIR_INTERCEPTION
            && effect != WarheadEffectProfile.ANTI_AIR_SAFE_SELF_DESTRUCT;
    }

    private static double coneActivation(final WarheadFrame warhead) {
        if (warhead.carried()) return WarheadVisualMath.diveCone(warhead.velocity());
        double speed = WarheadVisualMath.normalizedSpeed(warhead.velocity(),
            WarheadConstants.TRAJECTORY_SPEED_BLOCKS_PER_TICK * 1.65);
        return WarheadVisualMath.coneActivation(speed)
            * WarheadVisualMath.coneAttack(
                warhead.elapsedTicks() - warhead.flightTicks() * 0.20);
    }

    private static int frontierSpokeCount(final WarheadMesh.Lod lod) {
        return lod == WarheadMesh.Lod.NEAR ? 256
            : lod == WarheadMesh.Lod.MEDIUM ? 160 : 96;
    }

    private static WarheadMesh.Lod lod(final double distance) {
        return distance < NEAR_DISTANCE ? WarheadMesh.Lod.NEAR
            : distance < MEDIUM_DISTANCE ? WarheadMesh.Lod.MEDIUM
            : WarheadMesh.Lod.FAR;
    }

    private static int sampledLight(final ClientLevel level, final Vec3 position) {
        BlockPos block = BlockPos.containing(position);
        if (block.getY() > level.getMaxY() && level.dimensionType().hasSkyLight()) return LightCoordsUtil.pack(5, 15);
        if (!level.hasChunkAt(block)) return LightCoordsUtil.pack(5, 5);
        int packed = LightCoordsUtil.getLightCoords(level, block);
        return LightCoordsUtil.pack(
            Math.max(5, LightCoordsUtil.block(packed)),
            Math.max(5, LightCoordsUtil.sky(packed)));
    }

    private static Quaternionf rotationToVelocity(final Vec3 velocity) {
        Vector3f direction = new Vector3f((float) velocity.x,
            (float) velocity.y, (float) velocity.z);
        if (!Float.isFinite(direction.x()) || !Float.isFinite(direction.y())
            || !Float.isFinite(direction.z())
            || direction.lengthSquared() < 1.0E-8F) return new Quaternionf();
        return new Quaternionf().rotationTo(
            new Vector3f(0.0F, 1.0F, 0.0F), direction.normalize());
    }

    private static long mix64(long value) {
        value ^= value >>> 30;
        value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27;
        value *= 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }

    private static float unit(final long value, final int lane) {
        long mixed = mix64(value + lane * 0x9E3779B97F4A7C15L);
        return (float) ((mixed >>> 40) * 0x1.0p-24);
    }

    public record DebugSnapshot(int activeParticles, int representedParticles,
        int spawnedParticlesPerTick,
        int culledParticles, int activeDebrisFragments, String activeRenderBackend) { }

    private record WarheadFrame(Vec3 position, Vec3 velocity, List<IcbmTrailSample> wake,
        boolean carried, double heightAboveTarget, float progress,
        float elapsedTicks, float remainingTicks, int flightTicks, long visualSeed,
        WarheadYield yield, WarheadDeliveryMode deliveryMode, int clusterIndex,
        int clusterCount,
        WarheadMesh.Lod lod, int packedLight) { }

    private record ImpactFrame(UUID id, Vec3 position, double ageTicks,
        float visualScale, long visualSeed, WarheadPayloadType payloadType,
        WarheadEffectProfile effectProfile, boolean renderVolumetrics, CloudCluster cloud,
        WarheadClientVisualProfile profile, WarheadMesh.Lod lod,
        BlastView view, BlastOverlap.Slice slice, List<TerrainShockfrontSpoke> shockfrontSpokes,
        List<TerrainShockfrontNode> dustNodes, List<GroundDustFrontRenderer.Crest> crest,
        List<BlastDustField.Parcel> dustField, Vec3 ambientWind, long gameTime,
        double rawGroundDistance, double groundDistance, List<IcbmTrailSample> wake) { }

    record CloudCluster(double ageTicks, float visualScale,
        long visualSeed, WarheadClientVisualProfile profile,
        Vec3 ambientWind, List<NuclearCloudSource> sources) { }

    private record DebrisFrame(ClientDebrisBatchManager.RenderSample sample,
        MovingBlockRenderState movingBlock, Vec3 wind, BlockStateModel distantModel) { }

    private record RenderFrame(Vec3 cameraPosition, Quaternionf cameraOrientation, double farPlane,
        List<WarheadFrame> warheads, List<ImpactFrame> impacts,
        List<DebrisFrame> debris, BlastGust.Frame gust, FalloutDrift.Frame drift) {
        private static final RenderFrame EMPTY = new RenderFrame(Vec3.ZERO,
            new Quaternionf(), 1024, List.of(), List.of(), List.of(), null, null);
    }
}
