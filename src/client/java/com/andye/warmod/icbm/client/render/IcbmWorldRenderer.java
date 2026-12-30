package com.andye.warmod.icbm.client.render;

import com.andye.warmod.client.EffectClock;
import com.andye.warmod.WarMod;
import com.andye.warmod.client.model.BlockbenchModelRenderType;
import com.andye.warmod.icbm.IcbmTrajectory;
import com.andye.warmod.icbm.client.ClientIcbmVisualManager;
import com.andye.warmod.icbm.client.IcbmLaunchGroundSmokeManager;
import com.andye.warmod.icbm.client.IcbmTrailSample;
import com.andye.warmod.icbm.client.IcbmVisualState;
import com.andye.warmod.icbm.client.SpentIcbmStageState;
import com.andye.warmod.warhead.WarheadDeliveryMode;
import com.andye.warmod.warhead.WarheadYield;
import com.andye.warmod.warhead.WarheadVisualMath;
import com.andye.warmod.warhead.client.render.WarheadRenderPipelines;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class IcbmWorldRenderer {
	private static final Set<UUID> LOGGED_LONG_RANGE = new HashSet<>();
	private static volatile Frame frame = Frame.EMPTY;
	private static boolean registered;
	private IcbmWorldRenderer() { }

	public static void register() {
		if (registered) return;
		LevelExtractionEvents.END_EXTRACTION.register(IcbmWorldRenderer::extract);
		LevelRenderEvents.COLLECT_SUBMITS.register(IcbmWorldRenderer::render);
		registered = true;
	}

	private static void extract(final LevelExtractionContext context) {
		ClientLevel level = context.level();
		CameraRenderState camera = context.levelState().cameraRenderState;
		if (level == null || camera == null || camera.pos == null) { frame = Frame.EMPTY; return; }
		Vec3 cameraPos = camera.pos;
		Quaternionf orientation = camera.orientation == null ? new Quaternionf() : new Quaternionf(camera.orientation);
		double flightTime = EffectClock.now(level);
		long time = (long) flightTime;
		double partial = flightTime - time;
		ClientIcbmVisualManager.Snapshot snapshot = ClientIcbmVisualManager.INSTANCE.snapshot(level);
		IcbmLaunchGroundSmokeManager.Snapshot cloudSnapshot =
			IcbmLaunchGroundSmokeManager.INSTANCE.snapshot(level);
		List<LaunchCloudFrame> launchClouds = new ArrayList<>();
		for (IcbmLaunchGroundSmokeManager.LaunchCloud cloud : cloudSnapshot.clouds()) {
			BlockPos anchor = BlockPos.containing(cloud.position());
			if (!level.hasChunkAt(anchor) || cameraPos.distanceToSqr(cloud.position()) > camera.depthFar * camera.depthFar)
				continue;
			launchClouds.add(new LaunchCloudFrame(cloud));
		}
		launchClouds.sort(java.util.Comparator.comparingDouble(
			(LaunchCloudFrame cloud) -> cameraPos.distanceToSqr(cloud.cloud().position())).reversed());
		List<MissileFrame> missiles = new ArrayList<>();
		for (IcbmVisualState state : snapshot.missiles()) {
			Vec3 position = state.position(time, partial);
			Vec3 velocity = state.velocity(time, partial);
			if (!position.isFinite() || !velocity.isFinite()) continue;
			IcbmLongRangeRenderContext renderContext = IcbmLongRangeRenderContext.create(cameraPos, position, camera.depthFar);
			logLongRangeOnce(state.flightPlan().missileId(), renderContext.transform());
			double elapsed = state.elapsed(time, partial);
			double clearance = Double.POSITIVE_INFINITY;
			for (var cloud : cloudSnapshot.clouds()) {
				if (cloud.id().equals(state.flightPlan().missileId())) {
					clearance = Math.max(0, position.y - cloud.position().y - 2.55);
					break;
				}
			}
			missiles.add(new MissileFrame(position, velocity, clearance, IcbmTrajectory.thrustActive(state.flightPlan(), elapsed),
				WarheadVisualMath.descentHeat(position.y - state.flightPlan().intendedTarget().y, velocity),
				elapsed, elapsed - state.flightPlan().burnoutTick(), elapsed - state.flightPlan().stageReleaseTick(),
				state.flightPlan().visualSeed(), state.yield(), state.deliveryMode(),
				renderContext, light(level, position), state.trail(time, partial)));
		}
		List<StageFrame> stages = new ArrayList<>();
		for (SpentIcbmStageState state : snapshot.spentStages()) {
			if (time < state.separationGameTime()) continue;
			Vec3 position = state.position(time, partial);
			if (!position.isFinite()) continue;
			IcbmLongRangeRenderContext renderContext = IcbmLongRangeRenderContext.create(cameraPos, position, camera.depthFar);
			stages.add(new StageFrame(position, state.age(time, partial), state.orientationVelocity(), state.rollDrift(),
				state.alpha(time, partial), state.yield(), state.deliveryMode(), renderContext, light(level, position)));
		}
		List<TrailFrame> trails = new ArrayList<>();
		for (ClientIcbmVisualManager.RetainedTrail trail : snapshot.trails()) {
			IcbmVisualState state = trail.state();
			Vec3 center = IcbmTrajectory.position(state.flightPlan(), trail.emissionEnd());
			trails.add(new TrailFrame(state.trail(time, partial, trail.emissionEnd()),
				IcbmLongRangeRenderContext.create(cameraPos, center, camera.depthFar)));
		}
		frame = new Frame(cameraPos, orientation, List.copyOf(missiles), List.copyOf(stages),
			List.copyOf(trails),
			List.copyOf(launchClouds), cloudSnapshot.visualTime());
	}

	private static void render(final LevelRenderContext context) {
		Frame current = frame;
		if (current == Frame.EMPTY) return;
		PoseStack stack = context.poseStack();
		if (stack == null) return;
		for (MissileFrame missile : current.missiles()) {
			IcbmLongRangeTransform transform = missile.renderContext().transform();
			stack.pushPose();
			Vec3 relative = transform.renderedCenter().subtract(current.camera());
			stack.translate(relative.x, relative.y, relative.z);
			Quaternionf orientation = rotation(missile.velocity());
			stack.mulPose(orientation);
			float meshScale = transform.meshScale();
			stack.scale(meshScale, meshScale, meshScale);
			if (missile.releaseAge() < 0) {
				context.submitNodeCollector().submitCustomGeometry(stack, BlockbenchModelRenderType.SOLID,
					(pose, buffer) -> IcbmMissileMesh.render(pose, buffer, missile.yield(), missile.deliveryMode(),
						missile.renderContext().lod(), missile.light()));
				if (missile.coastAge() < 10) {
					renderExhaust(context, stack, missile, transform, orientation, current.orientation());
				}
			} else {
				// The separated mesh is centred on its nose section. Preserve
				// that section's world position on the frame the booster drops.
				stack.translate(0, IcbmMissileMesh.noseOffset(missile.yield())
					* Math.exp(-missile.releaseAge() * missile.releaseAge() / 4800.0), 0);
				context.submitNodeCollector().submitCustomGeometry(stack, BlockbenchModelRenderType.SOLID,
					(pose, buffer) -> IcbmMissileMesh.renderWarhead(pose, buffer,
						missile.yield(), missile.deliveryMode(), missile.light()));
				if (missile.heat() > 0.012 && transform.actualDistance() < 830) {
					context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.glint(),
						(pose, buffer) -> IcbmExhaustRenderer.renderBow(pose, buffer, missile.heat(),
							com.andye.warmod.warhead.WarheadVisualMath.diveCone(missile.velocity()),
							transform.actualDistance(), transform.compression(), relative, orientation,
							missile.elapsed()));
				}
			}
			stack.popPose();
			if (transform.actualDistance() > 450.0) {
				stack.pushPose();
				stack.translate(relative.x, relative.y, relative.z);
				stack.mulPose(current.orientation());
				context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.glint(),
					(pose, buffer) -> IcbmExhaustRenderer.renderGlint(pose, buffer,
						transform.actualDistance(), transform.compression(), missile.thrust(), missile.heat(), 0));
				stack.popPose();
			}
			if (!missile.trail().isEmpty()) {
				stack.pushPose();
				stack.translate(-current.camera().x, -current.camera().y, -current.camera().z);
				context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.trail(),
					(pose, buffer) -> IcbmSmokeTrailRenderer.render(pose, buffer, missile.trail(),
						missile.renderContext(), current.orientation()));
				stack.popPose();
			}
		}
		for (TrailFrame trail : current.trails()) {
			if (trail.samples().isEmpty()) continue;
			stack.pushPose();
			stack.translate(-current.camera().x, -current.camera().y, -current.camera().z);
			context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.trail(),
				(pose, buffer) -> IcbmSmokeTrailRenderer.render(pose, buffer, trail.samples(),
					trail.context(), current.orientation()));
			stack.popPose();
		}
		if (WarheadRenderPipelines.hasBlastMaterials()) {
			// Join the trail and the jet in the same sorted, non-depth-writing pass.
			for (LaunchCloudFrame cloud : current.launchClouds()) {
				context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.trail(),
					(pose, buffer) -> IcbmLaunchGroundSmokeRenderer.renderTagged(pose, buffer, cloud.cloud(),
						cloud.cloud().elapsed(current.visualTime()), current.camera(), current.orientation()));
			}
		} else if (!current.launchClouds().isEmpty()) {
			QuadParticleRenderState particles = new QuadParticleRenderState();
			for (LaunchCloudFrame cloud : current.launchClouds()) {
				IcbmLaunchGroundSmokeRenderer.append(particles, cloud.cloud(),
					cloud.cloud().elapsed(current.visualTime()), current.camera(), current.orientation());
			}
			// The native translucent-particle phase runs after water terrain and
			// uses the appropriate particle framebuffer in Fabulous rendering.
			context.submitNodeCollector().submitQuadParticleGroup(particles);
		}
		for (StageFrame stage : current.stages()) {
			IcbmLongRangeTransform transform = stage.renderContext().transform();
			stack.pushPose();
			Vec3 relative = transform.renderedCenter().subtract(current.camera());
			stack.translate(relative.x, relative.y, relative.z);
			Quaternionf heading = rotation(stage.orientationVelocity());
			stack.mulPose(heading);
			if (stage.age() < 28 && transform.actualDistance() < 580) {
				float scale = transform.meshScale();
				stack.pushPose();
				stack.scale(scale, scale, scale);
				Quaternionf view = new Quaternionf(heading).conjugate().mul(current.orientation());
				float joint = IcbmMissileMesh.jointOffset(stage.yield()) - IcbmMissileMesh.boosterOffset(stage.yield());
				context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.trail(),
					(pose, buffer) -> IcbmExhaustRenderer.renderRelease(pose, buffer, view,
						joint, stage.age(), stage.rollDrift(), transform.compression()));
				stack.popPose();
			}
			float spin = (float)(stage.age() * stage.rollDrift());
			stack.mulPose(new Quaternionf().rotateZ(spin).rotateX(spin * 0.37F));
			float meshScale = transform.meshScale();
			stack.scale(meshScale, meshScale, meshScale);
			context.submitNodeCollector().submitCustomGeometry(stack,
				stage.alpha() >= 1.0F ? BlockbenchModelRenderType.SOLID : BlockbenchModelRenderType.TRANSLUCENT,
				(pose, buffer) -> SpentIcbmStageRenderer.render(pose, buffer,
					stage.yield(), stage.deliveryMode(), stage.light(), stage.alpha()));
			stack.popPose();
		}
	}

	private static void renderExhaust(LevelRenderContext context, PoseStack stack,
		MissileFrame missile, IcbmLongRangeTransform transform, Quaternionf orientation,
		Quaternionf camera) {
		// Stop the jet at the cached ground or water surface. Scale about the
		// nozzle so the throat stays attached while the vehicle lifts.
		float jetScale = IcbmExhaustRenderer.clearanceScale(missile.clearance(), missile.renderContext().lod());
		Quaternionf localCamera = new Quaternionf(orientation).conjugate().mul(camera);
		if (jetScale > .001F) {
			context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.trail(),
				(pose, buffer) -> IcbmExhaustRenderer.renderPlume(pose, buffer, localCamera,
					missile.seed(), missile.elapsed(), missile.coastAge(), missile.renderContext().lod(),
					transform.compression(), jetScale));
		}
		stack.translate(0, -2.48, 0);
		float power = IcbmExhaustRenderer.throatPower(missile.coastAge(), missile.elapsed());
		if (power <= 0.001F) return;
		stack.scale((float) Math.sqrt(power), jetScale * power, (float) Math.sqrt(power));
		stack.translate(0, 2.48, 0);
		if (WarheadRenderPipelines.hasBlastMaterials() && jetScale > .001F) {
			context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.trail(),
				(pose, buffer) -> IcbmExhaustRenderer.renderJet(pose, buffer, missile.seed(),
					missile.elapsed(), missile.renderContext().lod(), transform.compression()));
		} else if (jetScale > .001F) {
			context.submitNodeCollector().submitCustomGeometry(stack, IcbmRenderPipelines.EXHAUST_CORE,
				(pose, buffer) -> IcbmExhaustRenderer.renderCore(pose, buffer, missile.seed(),
					missile.elapsed(), missile.renderContext().lod()));
		}
	}

	private static void logLongRangeOnce(final UUID id, final IcbmLongRangeTransform transform) {
		if (!transform.compressed() || !SharedConstants.IS_RUNNING_IN_IDE) return;
		synchronized (LOGGED_LONG_RANGE) {
			if (!LOGGED_LONG_RANGE.add(id)) return;
		}
		WarMod.LOGGER.info("ICBM {} long-range render active: actualDistance={}, transformedDistance={}, mode=compressed",
			id, transform.actualDistance(), transform.renderedDistance());
	}

	private static int light(final ClientLevel level, final Vec3 position) {
		BlockPos block = BlockPos.containing(position);
		if (block.getY() > level.getMaxY() && level.dimensionType().hasSkyLight()) return LightCoordsUtil.pack(5, 15);
		if (!level.hasChunkAt(block)) return LightCoordsUtil.pack(5, 5);
		int light = LightCoordsUtil.getLightCoords(level, block);
		return LightCoordsUtil.pack(Math.max(5, LightCoordsUtil.block(light)), Math.max(5, LightCoordsUtil.sky(light)));
	}

	private static Quaternionf rotation(final Vec3 velocity) {
		Vector3f direction = new Vector3f((float) velocity.x, (float) velocity.y, (float) velocity.z);
		return direction.lengthSquared() < 1.0E-8F ? new Quaternionf()
			: new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), direction.normalize());
	}

	private record MissileFrame(Vec3 position, Vec3 velocity, double clearance, boolean thrust, double heat, double elapsed, double coastAge, double releaseAge, long seed,
		WarheadYield yield, WarheadDeliveryMode deliveryMode,
		IcbmLongRangeRenderContext renderContext, int light,
		List<IcbmTrailSample> trail) { }
	private record StageFrame(Vec3 position, double age, Vec3 orientationVelocity,
		float rollDrift, float alpha, WarheadYield yield, WarheadDeliveryMode deliveryMode,
		IcbmLongRangeRenderContext renderContext, int light) { }
	private record LaunchCloudFrame(IcbmLaunchGroundSmokeManager.LaunchCloud cloud) { }
	private record TrailFrame(List<IcbmTrailSample> samples, IcbmLongRangeRenderContext context) { }
	private record Frame(Vec3 camera, Quaternionf orientation, List<MissileFrame> missiles,
		List<StageFrame> stages, List<TrailFrame> trails, List<LaunchCloudFrame> launchClouds, double visualTime) {
		private static final Frame EMPTY = new Frame(Vec3.ZERO, new Quaternionf(), List.of(), List.of(),
			List.of(), List.of(), 0.0);
	}
}
