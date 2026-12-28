package com.andye.warmod.icbm.client.render;

import com.andye.warmod.warhead.client.render.OpticalEnvelopeVertexConsumer;
import com.andye.warmod.warhead.client.render.WarheadRenderPipelines;
import net.minecraft.client.renderer.texture.OverlayTexture;
import com.andye.warmod.icbm.client.IcbmTrailSample;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Long-lived booster plume and a narrower, short-lived high altitude wake. */
public final class IcbmSmokeTrailRenderer {
    private static final double MAX_SEGMENT_DISTANCE = 512.0;
	private IcbmSmokeTrailRenderer() { }

	public static void render(final PoseStack.Pose pose, final VertexConsumer delegate,
		final List<IcbmTrailSample> samples, final IcbmLongRangeRenderContext context,
		final Quaternionf camera) {
		// The launch end of the arc can be several times farther away than
		// the nose. Project the whole trail using its farthest point, so the
		// far clip plane never peels the wake away as the payload approaches.
		var transform = context.transform();
		Vec3 eye = transform.cameraPosition();
		double farthest = transform.actualDistance();
		for (IcbmTrailSample sample : samples) {
			double distance = eye.distanceTo(sample.position());
			if (Double.isFinite(distance)) farthest = Math.max(farthest, distance);
		}
		double scale = transform.trailScale(farthest);
		VertexConsumer buffer = OpticalEnvelopeVertexConsumer.worldDepth(delegate, scale);
		IcbmLongRangeRenderContext.Lod lod = context.lod();
		int limit = lod == IcbmLongRangeRenderContext.Lod.NEAR ? 320
			: lod == IcbmLongRangeRenderContext.Lod.MEDIUM ? 224
			: lod == IcbmLongRangeRenderContext.Lod.FAR ? 160 : 112;
		int stride = Math.max(1, (int) Math.ceil(samples.size() / (double) limit));
		Vector3f right = new Vector3f(1.0F, 0.0F, 0.0F).rotate(camera);
		Vector3f up = new Vector3f(0.0F, 1.0F, 0.0F).rotate(camera);
		Vector3f normal = new Vector3f(0.0F, 0.0F, 1.0F).rotate(camera);
		Vec3 previous = null;
		float previousRadius = 0.0F;
		float previousAlpha = 0.0F;
		for (int index = 0; index < samples.size(); index = index == samples.size() - 1
			? samples.size() : Math.min(index + (index >= samples.size() - 9 ? 1 : stride), samples.size() - 1)) {
			IcbmTrailSample sample = samples.get(index);
			if (!sample.position().isFinite() || !sample.drift().isFinite() || !Double.isFinite(sample.ageTicks())) continue;
			Vec3 actual = sample.position().add(sample.drift().scale(sample.ageTicks()));
			if (!actual.isFinite()) continue;
			float alpha = sample.opacity();
			if (alpha <= .001F && previousAlpha <= .001F) {
				previous = null;
				continue;
			}
			float radius = (float) (sample.radius(actual.distanceTo(eye)) * scale);
			Vec3 center = eye.lerp(actual, scale);
			if (previous != null && previous.distanceTo(actual) <= MAX_SEGMENT_DISTANCE) {
				ribbon(pose, buffer, eye.lerp(previous, scale), center,
					previousRadius, radius, previousAlpha * 0.87F, alpha * 0.87F, normal);
			}
			previous = actual;
			previousRadius = radius;
			previousAlpha = alpha;
			// Condensation is a continuous filament. Only exhaust carries billows.
			float puff = alpha * sample.exhaust();
			if (puff <= .005F) continue;
			billboard(pose, buffer, center, radius, sample.rotation(), puff, right, up, normal);
			if (lod != IcbmLongRangeRenderContext.Lod.EXTREME) {
				billboard(pose, buffer, center.add(0.0, radius * 0.18, 0.0), radius * 0.74F,
					sample.rotation() + 0.73F, puff * 0.62F, right, up, normal);
				if ((index & 1) == 0) {
					billboard(pose, buffer, center.add(radius * 0.12, -radius * 0.08, -radius * 0.10),
						radius * 0.58F, sample.rotation() - 0.49F, puff * 0.42F, right, up, normal);
				}
			}
		}
	}

	private static void ribbon(final PoseStack.Pose pose, final VertexConsumer buffer,
		final Vec3 from, final Vec3 to, final float fromRadius, final float toRadius,
		final float fromAlpha, final float toAlpha, final Vector3f normal) {
		Vec3 tangent = to.subtract(from);
		Vec3 side = tangent.cross(new Vec3(normal.x, normal.y, normal.z));
		if (side.lengthSqr() < 1.0E-8 || Math.max(fromAlpha, toAlpha) <= 0.001F) return;
		side = side.normalize();
		ribbonVertex(pose, buffer, from.add(side.scale(-fromRadius)), 0, 1, fromAlpha, normal);
		ribbonVertex(pose, buffer, from.add(side.scale(fromRadius)), 0, 0, fromAlpha, normal);
		ribbonVertex(pose, buffer, to.add(side.scale(toRadius)), 1, 0, toAlpha, normal);
		ribbonVertex(pose, buffer, to.add(side.scale(-toRadius)), 1, 1, toAlpha, normal);
	}

	private static void ribbonVertex(final PoseStack.Pose pose, final VertexConsumer buffer,
		final Vec3 position, final float u, final float v, final float alpha, final Vector3f normal) {
		buffer.addVertex(pose, (float) position.x, (float) position.y, (float) position.z)
			.setColor(192, 196, 202, (int) (alpha * 255))
			.setUv(WarheadRenderPipelines.blastU(u, 7), v).setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(0xE000E0).setNormal(pose, normal.x, normal.y, normal.z);
	}

	private static void billboard(final PoseStack.Pose pose, final VertexConsumer buffer, final Vec3 center,
		final float radius, final float rotation, final float alpha,
		final Vector3f right, final Vector3f up, final Vector3f normal) {
		float cosine = Mth.cos(rotation), sine = Mth.sin(rotation);
		float ux = cosine * radius, uy = sine * radius;
		float vx = -sine * radius, vy = cosine * radius;
		vertex(pose, buffer, center, -ux - vx, -uy - vy, 0.0F, 1.0F, alpha, right, up, normal);
		vertex(pose, buffer, center, ux - vx, uy - vy, 1.0F, 1.0F, alpha, right, up, normal);
		vertex(pose, buffer, center, ux + vx, uy + vy, 1.0F, 0.0F, alpha, right, up, normal);
		vertex(pose, buffer, center, -ux + vx, -uy + vy, 0.0F, 0.0F, alpha, right, up, normal);
	}

	private static void vertex(final PoseStack.Pose pose, final VertexConsumer buffer, final Vec3 center,
		final float x, final float y, final float u, final float v, final float alpha,
		final Vector3f right, final Vector3f up, final Vector3f normal) {
		float ox = right.x * x + up.x * y;
		float oy = right.y * x + up.y * y;
		float oz = right.z * x + up.z * y;
		buffer.addVertex(pose, (float) center.x + ox, (float) center.y + oy, (float) center.z + oz)
			.setColor(194, 198, 204, (int) (alpha * 255.0F))
			.setUv(WarheadRenderPipelines.blastU(u, 6), v).setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(0xE000E0).setNormal(pose, normal.x, normal.y, normal.z);
	}
}
