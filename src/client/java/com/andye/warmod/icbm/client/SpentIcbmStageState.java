package com.andye.warmod.icbm.client;

import com.andye.warmod.icbm.IcbmConstants;
import com.andye.warmod.icbm.IcbmFlightPlan;
import com.andye.warmod.icbm.IcbmTrajectory;
import com.andye.warmod.icbm.client.render.IcbmMissileMesh;
import com.andye.warmod.warhead.WarheadDeliveryMode;
import com.andye.warmod.warhead.WarheadYield;
import java.util.SplittableRandom;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

public record SpentIcbmStageState(UUID missileId, Vec3 startPosition, Vec3 startVelocity, Vec3 orientationVelocity,
	long separationGameTime, long visualSeed, int lifetimeTicks, int fadeTicks, double drag, double gravity,
	float rollDrift, WarheadYield yield, WarheadDeliveryMode deliveryMode) {
	public static SpentIcbmStageState atRelease(IcbmFlightPlan plan, WarheadYield yield,
		WarheadDeliveryMode deliveryMode) {
		SplittableRandom random = new SplittableRandom(plan.visualSeed() ^ 0x5350454E54535447L);
		int release = plan.stageReleaseTick();
		Vec3 carrier = IcbmTrajectory.velocity(plan, release);
		double fall = carrier.y - IcbmTrajectory.velocity(plan, release + 1).y;
		Vec3 direction = carrier.normalize();
		Vec3 lateral = new Vec3(-direction.z, 0.0, direction.x).normalize();
		double sign = random.nextBoolean() ? 1 : -1;
		Vec3 velocity = carrier.subtract(direction.scale(0.125))
			.add(lateral.scale(sign * random.nextDouble(0.025, 0.06)));
		Vec3 center = IcbmTrajectory.position(plan, release).add(direction.scale(IcbmMissileMesh.boosterOffset(yield)));
		return new SpentIcbmStageState(plan.missileId(), center, velocity, carrier,
			plan.launchGameTime() + release, plan.visualSeed(),
			random.nextInt(IcbmConstants.SPENT_STAGE_MINIMUM_LIFETIME_TICKS,
				IcbmConstants.SPENT_STAGE_MAXIMUM_LIFETIME_TICKS + 1),
			52, random.nextDouble(0.99994, 0.99998), fall,
			(float)(sign * random.nextDouble(0.008, 0.014)), yield, deliveryMode);
	}
	public double age(final long gameTime, final double partialTick) {
		return Math.max(0.0, gameTime - this.separationGameTime) + Math.max(0.0, Math.min(1.0, partialTick));
	}
	public Vec3 position(final long gameTime, final double partialTick) {
		double age = this.age(gameTime, partialTick);
		double displacementScale = (1.0 - Math.pow(this.drag, age)) / (1.0 - this.drag);
		return this.startPosition.add(this.startVelocity.scale(displacementScale)).add(0.0, -0.5 * this.gravity * age * age, 0.0);
	}
	public boolean expired(final long gameTime) { return this.age(gameTime, 0.0) >= this.lifetimeTicks; }
	public float alpha(final long gameTime, final double partialTick) {
		double remaining = this.lifetimeTicks - this.age(gameTime, partialTick);
		return (float)Math.max(0.0, Math.min(1.0, remaining / this.fadeTicks));
	}
}
