package com.andye.warmod.icbm.client.render;

import com.andye.warmod.icbm.IcbmConstants;
import com.andye.warmod.warhead.client.render.OpticalEnvelopeVertexConsumer;
import com.andye.warmod.warhead.client.render.WarheadRenderPipelines;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Full-bright layered rocket exhaust using neutral alpha-mask textures. */
public final class IcbmExhaustRenderer {
	private IcbmExhaustRenderer() { }

	/** Keep the same apparent size and colour across the carrier handoff. */
	public static void renderGlint(final PoseStack.Pose pose, final VertexConsumer target,
		double distance, double compression, boolean powered, double heat, double shock) {
		VertexConsumer buffer = OpticalEnvelopeVertexConsumer.worldDepth(target, compression);
		double proximity = 1 - Mth.clamp((distance - 450) / 1900, 0, 1);
		float radius = (float) (distance * compression
			* (powered ? 0.005 : 0.0035 + heat * (0.003 + 0.0035 * proximity)));
		double fade = Mth.clamp((distance - 450.0) / 500.0, 0.0, 1.0);
		int alpha = (int) ((powered ? 205 : 216 + heat * 34) * fade);
		int red = powered ? 255 : (int) (249 + 6 * heat - 8 * shock);
		int green = powered ? 246 : (int) (252 - 93 * heat + 14 * shock);
		int blue = powered ? 224 : (int) (255 - 201 * heat * (1 - 0.10 * shock));
		float left = WarheadRenderPipelines.blastU(0, powered ? 8 : 13);
		float right = left + 1;
		vertex(pose, buffer, -radius, -radius, 0, left, 1, red, green, blue, alpha);
		vertex(pose, buffer, radius, -radius, 0, right, 1, red, green, blue, alpha);
		vertex(pose, buffer, radius, radius, 0, right, 0, red, green, blue, alpha);
		vertex(pose, buffer, -radius, radius, 0, left, 0, red, green, blue, alpha);
	}

	/** One layer follows the nose, rolls over the shoulders and thins into
	 * streaks. A denser rim leaves the silhouette and terrain visible through
	 * the wake. Calculated here so the effect also works without a shader pack. */
	public static void renderBow(PoseStack.Pose pose, VertexConsumer target, double heat,
		double shock, double distance, double compression, Vec3 relative, Quaternionf rotation,
		double age) {
		float energy = (float)(heat * (1 - Mth.clamp((distance - 310) / 520, 0, 1)));
		if (energy < 0.012F) return;
		VertexConsumer buffer = OpticalEnvelopeVertexConsumer.worldDepth(target, compression);
		Vector3f eye = new Vector3f((float)-relative.x, (float)-relative.y, (float)-relative.z);
		if (eye.lengthSquared() < 1.0E-6F) return;
		eye.normalize().rotate(new Quaternionf(rotation).conjugate());
		int segments = distance < 80 ? 28 : 12;
		int rings = distance < 80 ? 18 : 10;
		float stretch = (float)(3.5 + energy * (2.2 + 3.1 * shock));
		for (int j = 0; j < rings; j++) {
			float t = j / (float)rings, next = (j + 1) / (float)rings;
			for (int i = 0; i < segments; ++i) {
				float u = i / (float)segments, v = (i + 1) / (float)segments;
				bowVertex(pose, buffer, t, u, energy, stretch, eye, age);
				bowVertex(pose, buffer, t, v, energy, stretch, eye, age);
				bowVertex(pose, buffer, next, v, energy, stretch, eye, age);
				bowVertex(pose, buffer, next, u, energy, stretch, eye, age);
			}
		}
	}

	private static void bowVertex(PoseStack.Pose pose, VertexConsumer buffer, float t,
		float u, float energy, float stretch, Vector3f eye, double age) {
		float angle = u * Mth.TWO_PI;
		float dx = Mth.cos(angle), dz = Mth.sin(angle);
		float aft = t * t * stretch;
		float along = aft / (0.74F + aft);
		float roll = Mth.sin(7 * angle + 1.4F * aft - (float)(age * 0.31))
			+ 0.55F * Mth.sin(11 * angle - 0.73F * aft + (float)(age * 0.16));
		float root = Mth.sqrt(aft);
		float radius = 0.005F + root * 0.39F + aft * 0.15F + along * along * roll * 0.095F;
		float slope = 0.15F + 0.195F / Math.max(root, 0.02F);
		float grazing = Math.abs(dx * eye.x + dz * eye.z + slope * eye.y)
			/ Mth.sqrt(1 + slope * slope);
		float rim = Math.max(0, 1 - grazing * 2.2F);
		float front = 1 - along;
		float shimmer = 1 + along * roll * 0.46F;
		float density = (0.035F + 0.68F * front * front + 0.44F * rim * rim)
			* (1 - t * t) * (1 - t * t) * shimmer;
		int alpha = Math.min(237, (int)(energy * 255 * density));
		// Cool continuously from incandescent white through gold to copper.
		float brightness = 0.014F + along * (0.37F - 0.21F * rim);
		int green = (int)(102 + 148 * front);
		int blue = (int)(34 + 197 * front * front);
		vertex(pose, buffer, dx * radius, 0.84F - aft, dz * radius,
			WarheadRenderPipelines.blastU(brightness, 14), u, 255, green, blue, alpha);
	}

	static float clearanceScale(double clearance, IcbmLongRangeRenderContext.Lod lod) {
		// Leave the matrix invertible even when the bell sits flush against the pad.
		return (float) Math.clamp(clearance / (22 * distanceBoost(lod)), .001, 1);
	}

	/** The companion pack shades a continuous, depth-tested jet in the
	 * translucent world pass. A short throat keeps it rooted at the nozzle. */
	public static void renderJet(final PoseStack.Pose pose, final VertexConsumer target,
		long seed, double elapsed, IcbmLongRangeRenderContext.Lod lod, double compression) {
		VertexConsumer buffer = OpticalEnvelopeVertexConsumer.worldDepth(target, compression);
		float length = (float) (5.0 * flicker(seed, elapsed) * ignitionBuildup(elapsed) * distanceBoost(lod));
		float width = .58F * distanceBoost(lod);
		for (int i = 0; i < 4; ++i) {
			float angle = Mth.PI * i / 4;
			float x = Mth.cos(angle), z = Mth.sin(angle);
			jetSection(pose, buffer, x, z, -2.48F, 0.0F, 0.24F, 0.23F, width, length);
			jetSection(pose, buffer, x, z, -2.48F, 0.23F, width, 1.0F, width * 2.3F, length);
		}
	}

	private static void jetSection(PoseStack.Pose pose, VertexConsumer buffer, float x, float z,
		float top, float v0, float r0, float v1, float r1, float length) {
		float u = WarheadRenderPipelines.blastU(0, 11);
		vertex(pose, buffer, -x*r0, top-length*v0, -z*r0, u, v0, 255, 255, 255, 255);
		vertex(pose, buffer,  x*r0, top-length*v0,  z*r0, u+1, v0, 255, 255, 255, 255);
		vertex(pose, buffer,  x*r1, top-length*v1,  z*r1, u+1, v1, 255, 255, 255, 255);
		vertex(pose, buffer, -x*r1, top-length*v1, -z*r1, u, v1, 255, 255, 255, 255);
	}

	/** Seeded parcels advect through a widening column. Only the short inner
	 * throat is a continuous jet. The outer curls go from hot gas to grey
	 * smoke in the same sorted pass as the blast and the persistent wake. */
	static void renderPlume(PoseStack.Pose pose, VertexConsumer target, Quaternionf localCamera,
		long seed, double elapsed, double coastAge, IcbmLongRangeRenderContext.Lod lod,
		double compression, float clearance) {
		VertexConsumer buffer = OpticalEnvelopeVertexConsumer.worldDepth(target, compression);
		boolean tagged = WarheadRenderPipelines.hasBlastMaterials();
		float spread = (float) ignitionBuildup(elapsed) * distanceBoost(lod);
		float length = 16 * spread * clearance;
		int count = switch (lod) {
			case NEAR -> 88;
			case MEDIUM -> 56;
			case FAR -> 32;
			case EXTREME -> 20;
		};
		Vector3f corner = new Vector3f();
		Quaternionf basis = new Quaternionf();
		float left = WarheadRenderPipelines.blastU(0, 2);
		for (int i = 0; i < count; ++i) {
			double rate = .108 + .013 * (i % 3);
			double cycle = elapsed * rate + (i * .61803399) + (seed & 255) * .01;
			float t = (float) (cycle - Math.floor(cycle));
			// Sample the engine when this parcel left the nozzle. After cutoff
			// only older parcels travel on and cool. Don't respawn a new cycle.
			float pressure = parcelPressure(coastAge, t / rate);
			if (pressure <= .001F) continue;
			float u = t * (.56F + .44F * t);
			float phase = (float) (i * 2.39996 + Math.floor(cycle) * 1.81 + seed % 255);
			float turn = phase + t * 3.4F;
			float sin = Mth.sin(turn), cos = Mth.cos(turn);
			boolean outer = i % 3 == 1;
			float radius = (.32F + spread * (2.26F * u + .36F * t)) * (.91F + .18F * sin);
			radius *= .4F + .6F * pressure;
			float axial = length * u * (.68F + .32F * pressure);
			float curl = radius * (outer ? .89F : .29F) * (.86F + .22F * Mth.cos(phase + t * 6));
			float x = curl * cos, z = curl * sin;
			float heat = 1 - smooth((u - .23 + (outer ? .20 : 0) + .07 * Mth.sin(phase)) / .56);
			float opacity = smooth(t / .10) * (1 - smooth((t - .77) / .23))
				* (outer ? .58F : .87F) * smooth(clearance * 5);
			if (opacity < .006F) continue;
			opacity *= pressure;
			heat *= (.55F + .45F * pressure) * (1 - smooth(coastAge / 7));
			// The standard framebuffer clips additive layers to white. Keep a
			// bright inner stream and cooler, translucent edges in the same batch.
			if (!tagged) {
				heat = smooth((heat - (outer ? .38 : .13)) * 1.12);
				opacity *= outer ? .58F : .75F;
			}
			int red = (int) (182 + heat * 73);
			int green = (int) (182 + heat * (-240 + heat * 308));
			int blue = (int) (186 + heat * (-490 + heat * 474));
			if (!tagged) {
				red = (int) (137 + 118 * Math.min(1, 2.7 * heat));
				green = (int) (142 + heat * (-282 + heat * 337));
				blue = (int) (148 + heat * (-455 + heat * 370));
				if (!outer) {
					float core = 1 - smooth((u - .09) / .16);
					green += (int) ((248 - green) * core);
					blue += (int) ((201 - blue) * core);
				}
			}
			// Reuse the emissive, pixel-stepped fireball material and its cool ash edge.
			basis.set(localCamera).rotateZ(turn);
			for (int j = 0; j < 4; ++j) {
				float a = j == 1 || j == 2 ? 1 : 0;
				float b = j < 2 ? 1 : 0;
				corner.set(2*a-1, 1-2*b, 0).mul(radius).rotate(basis);
				float dy = Mth.clamp(axial - corner.y, 0, 21.6F * clearance * distanceBoost(lod));
				vertex(pose, buffer, x + corner.x, -2.49F - dy, z + corner.z, left+a, b,
					red, green, blue, (int) (opacity * (tagged ? 255 : 224)));
			}
		}
	}

	static float parcelPressure(double coastAge, double age) {
		double remaining = age - coastAge;
		return .68F * smooth(remaining / 32) + .32F * smooth(remaining / 5);
	}

	static float throatPower(double coastAge, double elapsed) {
		float cut = parcelPressure(coastAge, 0);
		return cut * (1 - (1 - cut) * .44F * smooth(Math.sin(elapsed * 2.77)));
	}

	/** Short jets at the actual joint, moving with the two sections as they
	 * drift apart. The last wisps are transparent well before the stage fades. */
	static void renderRelease(PoseStack.Pose pose, VertexConsumer target, Quaternionf camera,
		float joint, double age, float spin, double compression) {
		VertexConsumer buffer = OpticalEnvelopeVertexConsumer.worldDepth(target, compression);
		float left = WarheadRenderPipelines.blastU(0, 6);
		Vector3f v = new Vector3f();
		for (int i = 0; i < 42; ++i) {
			double t = age - (i % 7) * .52;
			if (t <= 0) continue;
			float drift = (float) -Math.expm1(-t / 10);
			float angle = (float) ((i % 3) * Mth.TWO_PI / 3 + spin * 43
				+ (.11 + drift * .35) * Math.sin(i * 5.43));
			float alpha = smooth(t / 1.8) * (1 - smooth(t / (15 + i % 10)));
			if (alpha <= .01F) continue;
			float r = .37F + drift * (1.38F + .24F * (i % 6));
			float size = .09F + (.41F + .095F * (i % 4)) * drift;
			float y = joint + (float) (age * .054 + drift * .41 * Math.sin(4.1 * i));
			for (int j = 0; j < 4; j++) {
				float a = j == 1 || j == 2 ? 1 : 0;
				float b = j < 2 ? 1 : 0;
				v.set(2*a-1, 1-2*b, 0).mul(size).rotate(camera);
				vertex(pose, buffer, r * Mth.cos(angle) + v.x, y + v.y, r * Mth.sin(angle) + v.z,
					left + a, b, 209, 224, 241, (int) (alpha * 207));
			}
		}
	}

	private static float smooth(double value) {
		float x = (float) Math.clamp(value, 0, 1);
		return x * x * (3 - 2 * x);
	}

	public static void renderCore(final PoseStack.Pose pose, final VertexConsumer buffer,
		final long seed, final double elapsed, final IcbmLongRangeRenderContext.Lod lod) {
		double flicker = flicker(seed, elapsed) * ignitionBuildup(elapsed);
		float boost = distanceBoost(lod);
		// Only a small pilot provides the additive highlight. Longer, overlapping
		// cones here would write a white stripe over the cooler parcels.
		plume(pose, buffer, -2.49F, .26F * boost, (float) (1.65 * flicker * boost),
			255, 219, 151, 185, 3, .48F);
	}

	private static double flicker(final long seed, final double elapsed) {
		double phase = elapsed * 2.15 + (seed & 255L) * 0.03125;
		return 0.91 + 0.065 * Math.sin(phase) + 0.025 * Math.sin(phase * 2.37 + 1.4);
	}

	private static float distanceBoost(final IcbmLongRangeRenderContext.Lod lod) {
		return switch (lod) {
			case NEAR -> 1.0F;
			case MEDIUM -> 1.12F;
			case FAR -> 1.75F;
			case EXTREME -> 2.70F;
		};
	}

	private static double ignitionBuildup(final double elapsed) {
		double progress = Mth.clamp(elapsed / IcbmConstants.IGNITION_TICKS, 0.0, 1.0);
		// Keep a short pilot flame at tick zero, then smoothly build chamber pressure.
		double smooth = progress * progress * (3.0 - 2.0 * progress);
		return 0.22 + 0.78 * smooth;
	}

	private static void plume(final PoseStack.Pose pose, final VertexConsumer buffer,
		final float top, final float radius, final float length,
		final int red, final int green, final int blue, final int alpha, final int quads, float startV) {
		for (int quad = 0; quad < quads; quad++) {
			float angle = quad * Mth.PI / quads;
			float cosine = Mth.cos(angle);
			float sine = Mth.sin(angle);
			vertex(pose, buffer, -cosine * radius, top, -sine * radius, 0.0F, startV, red, green, blue, alpha);
			vertex(pose, buffer, cosine * radius, top, sine * radius, 1.0F, startV, red, green, blue, alpha);
			vertex(pose, buffer, cosine * 0.035F, top - length, sine * 0.035F, 1.0F, 1.0F, red, green, blue, 0);
			vertex(pose, buffer, -cosine * 0.035F, top - length, -sine * 0.035F, 0.0F, 1.0F, red, green, blue, 0);
		}
	}

	private static void vertex(final PoseStack.Pose pose, final VertexConsumer buffer,
		final float x, final float y, final float z, final float u, final float v,
		final int red, final int green, final int blue, final int alpha) {
		buffer.addVertex(pose, x, y, z)
			.setColor(red, green, blue, alpha)
			.setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(0xF000F0)
			.setNormal(pose, 0.0F, 1.0F, 0.0F);
	}
}
