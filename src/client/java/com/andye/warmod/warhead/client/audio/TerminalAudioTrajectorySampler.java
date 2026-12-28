package com.andye.warmod.warhead.client.audio;

import com.andye.warmod.warhead.WarheadConstants;
import com.andye.warmod.warhead.WarheadTrajectory;
import com.andye.warmod.warhead.WarheadVisualMath;
import com.andye.warmod.warhead.client.WarheadVisualState;
import net.minecraft.world.phys.Vec3;

public final class TerminalAudioTrajectorySampler {
	private static final double SOUND_SPEED = WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;

	private TerminalAudioTrajectorySampler() { }

	public static Sample sample(final WarheadVisualState state, final double currentClientGameTime, final Vec3 listener) {
		double now = currentClientGameTime - state.launchGameTime();
		double startDelay = listener.distanceTo(state.startPosition()) / SOUND_SPEED;
		double endDelay = listener.distanceTo(state.intendedTarget()) / SOUND_SPEED;
		double elapsed;
		if (now < startDelay) {
			elapsed = now - startDelay;
		} else if (now >= state.flightTicks() + endDelay) {
			elapsed = now - endDelay;
		} else {
			// At sonic speed, iterating "now minus delay" can bounce between
			// approach and departure. Bracket an arrival in the flight instead.
			double lo = 0;
			double hi = state.flightTicks();
			for (int i = 0; i < 12; i++) {
				double mid = (lo + hi) * 0.5;
				double arrival = mid + listener.distanceTo(position(state, mid)) / SOUND_SPEED;
				if (arrival < now) lo = mid;
				else hi = mid;
			}
			elapsed = (lo + hi) * 0.5;
		}
		double sourceTick = state.launchGameTime() + elapsed;
		Vec3 position = position(state, elapsed);
		Vec3 velocity = WarheadTrajectory.velocity(state.startPosition(), state.intendedTarget(), elapsed,
			state.flightTicks(), state.clusterIndex(), state.clusterCount(), state.inheritedVelocity());
		double normalizedSpeed = WarheadVisualMath.normalizedSpeed(velocity,
			WarheadConstants.TRAJECTORY_SPEED_BLOCKS_PER_TICK * 1.65);
		return new Sample(sourceTick, elapsed, position, listener.distanceTo(position), normalizedSpeed,
			elapsed >= 0.0 && elapsed < state.flightTicks() && normalizedSpeed > 0.32);
	}

	private static Vec3 position(WarheadVisualState state, double elapsed) {
		return WarheadTrajectory.position(state.startPosition(), state.intendedTarget(), elapsed,
			state.flightTicks(), state.clusterIndex(), state.clusterCount(), state.inheritedVelocity());
	}

	public record Sample(double sourceTick,double elapsedTicks,Vec3 position,double apparentDistance,
		double normalizedSpeed,boolean rushActive) { }
}
