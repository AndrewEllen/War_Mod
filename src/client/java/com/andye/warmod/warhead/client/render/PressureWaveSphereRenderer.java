package com.andye.warmod.warhead.client.render;

import com.andye.warmod.warhead.WarheadVisualMath;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;

/** Three-layer translucent atmospheric pressure shell. */
public final class PressureWaveSphereRenderer {
	static boolean visible(double radius, double distance, double age, float thicknessScale, float scale) {
		if (WarheadRenderPipelines.compatibilityRendererActive() && !WarheadRenderPipelines.hasBlastMaterials()) {
			return true;
		}
		// For an interior eye the smallest |N.V| is sqrt(1 - (d/r)^2).
		// Both material paths have fully faded by 0.62. Allow for faceting.
		double inner = WarheadRenderPipelines.hasBlastMaterials() ? radius
			: radius - 3.2 * WarheadVisualMath.airShockwaveThickness(age, thicknessScale, scale);
		return inner <= 1.45 * distance + 1;
	}

	private PressureWaveSphereRenderer() {
	}

	public static void render(final PoseStack.Pose pose, final VertexConsumer buffer,
		final double physicalRadius, final double ageTicks, final float thicknessScale,
		final float alphaScale, final WarheadMesh.Lod lod) {
		render(pose, buffer, physicalRadius, ageTicks, thicknessScale, alphaScale, 1.0F, lod);
	}

	public static void render(final PoseStack.Pose pose, final VertexConsumer buffer,
		final double physicalRadius, final double ageTicks, final float thicknessScale,
		final float alphaScale, final float radiusScale, final WarheadMesh.Lod lod) {
		double alpha = Mth.clamp(
			WarheadVisualMath.airShockwaveAlpha(ageTicks, radiusScale) * alphaScale,
			0.0,
			1.0
		);
		if (alpha <= 0.0 || !Double.isFinite(physicalRadius)) return;
		float radius = (float) physicalRadius;
		float thickness = (float) WarheadVisualMath.airShockwaveThickness(
			ageTicks,
			thicknessScale,
			radiusScale
		);
		// A distant explosion can still fill the view when the shell arrives.
		int longitudes = lod == WarheadMesh.Lod.NEAR ? 72 : 56;
		int latitudes = longitudes / 2;
		renderShell(pose, buffer, radius + thickness * 0.18F, longitudes, latitudes,
			230, 244, 255, (float) alpha, 0.0F, 1.0F);
		// The companion material has a continuous scattering profile of its own.
		if (WarheadRenderPipelines.hasBlastMaterials()) return;
		renderShell(pose, buffer, Math.max(0.0F, radius - thickness * 1.6F), longitudes, latitudes,
			214, 234, 250, (float) (alpha * 0.56), 0.08F, 0.90F);
		renderShell(pose, buffer, Math.max(0.0F, radius - thickness * 3.2F), longitudes, latitudes,
			195, 220, 242, (float) (alpha * 0.28), 0.18F, 0.72F);
	}

	private static void renderShell(final PoseStack.Pose pose, final VertexConsumer buffer,
		final float radius, final int longitudes, final int latitudes, final int red,
		final int green, final int blue, final float alpha, final float vOffset,
		final float vScale) {
		int alphaByte = Mth.clamp((int) (alpha * 255.0F), 0, 255);
		if (alphaByte <= 0) return;
		for (int latitude = 0; latitude < latitudes; latitude++) {
			float theta0 = (float) (Math.PI * latitude / latitudes);
			float theta1 = (float) (Math.PI * (latitude + 1) / latitudes);
			for (int longitude = 0; longitude < longitudes; longitude++) {
				float phi0 = Mth.TWO_PI * longitude / longitudes;
				float phi1 = Mth.TWO_PI * (longitude + 1) / longitudes;
				vertex(pose, buffer, radius, theta0, phi0, red, green, blue, alphaByte,
					(float) longitude / longitudes, vOffset + vScale * latitude / latitudes);
				vertex(pose, buffer, radius, theta0, phi1, red, green, blue, alphaByte,
					(float) (longitude + 1) / longitudes, vOffset + vScale * latitude / latitudes);
				vertex(pose, buffer, radius, theta1, phi1, red, green, blue, alphaByte,
					(float) (longitude + 1) / longitudes, vOffset + vScale * (latitude + 1) / latitudes);
				vertex(pose, buffer, radius, theta1, phi0, red, green, blue, alphaByte,
					(float) longitude / longitudes, vOffset + vScale * (latitude + 1) / latitudes);
			}
		}
	}

	private static void vertex(final PoseStack.Pose pose, final VertexConsumer buffer,
		final float radius, final float theta, final float phi, final int red,
		final int green, final int blue, final int alpha, final float u, final float v) {
		float sinTheta = Mth.sin(theta);
		float nx = sinTheta * Mth.cos(phi);
		float ny = Mth.cos(theta);
		float nz = sinTheta * Mth.sin(phi);
		// Iris can replace vertex normals with flat face normals. Preserve
		// the radial vector in the unused tint channels of the tagged shell.
		boolean radial = WarheadRenderPipelines.hasBlastMaterials();
		buffer.addVertex(pose, radius * nx, radius * ny, radius * nz)
			.setColor(radial ? Math.round(127.5F * (nx + 1)) : red,
				radial ? Math.round(127.5F * (ny + 1)) : green,
				radial ? Math.round(127.5F * (nz + 1)) : blue, alpha)
			.setUv(WarheadRenderPipelines.blastU(u, 5), v)
			.setOverlay(0x000A0000)
			.setLight(0xF000F0)
			.setNormal(pose, nx, ny, nz);
	}
}
