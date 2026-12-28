package com.andye.warmod.acoustics.client;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public final class ExplosionShakeManager {
	public static final ExplosionShakeManager INSTANCE = new ExplosionShakeManager();
	private static final int MAX_IMPULSES = 96;
	private final List<ExplosionShakeImpulse> impulses = new ArrayList<>();
	private long currentTick;
	private double approach;

	public synchronized void setApproach(final double strength) {
		this.approach = clamp(strength, 0, 1);
	}

	private ExplosionShakeManager() {
	}

	public synchronized void tick(final long gameTime) {
		this.currentTick = gameTime;
		Iterator<ExplosionShakeImpulse> iterator = this.impulses.iterator();
		while (iterator.hasNext()) {
			ExplosionShakeImpulse impulse = iterator.next();
			if (gameTime >= impulse.startTick() + impulse.durationTicks()) iterator.remove();
		}
	}

	/** Existing acoustic shake entry point. */
	public synchronized void add(final long eventSeed, final double listenerDistance, final double gain) {
		double distanceFactor = 1.0 / (1.0 + Math.pow(listenerDistance / 90.0, 1.55));
		double gainFactor = Math.sqrt(clamp(gain, 0.0, 1.0));
		double closeBoost = 1.0 + 2.2 * (1.0 - clamp(listenerDistance / 160.0, 0.0, 1.0));
		double intensity = clamp(distanceFactor * gainFactor * closeBoost, 0.0, 2.4);
		if (intensity <= 0.001) return;
		addImpulse(eventSeed, listenerDistance, gain, intensity, duration(listenerDistance));
	}

	/**
	 * Yield-aware pressure hit for ground and airborne listeners.
	 * Its strength is independent of sound volume and ground contact.
	 */
	public synchronized void addVisualImpact(final long visualSeed, final double listenerDistance,
		final double radiusScale, final boolean nuclear) {
		addVisualImpact(visualSeed, listenerDistance, radiusScale, nuclear, 1.0);
	}

	public synchronized void addVisualImpact(final long visualSeed, final double listenerDistance,
		final double radiusScale, final boolean nuclear, final double exposure) {
		double safeScale = clamp(radiusScale, 0.22, 1.75);
		double reach = (nuclear ? 330.0 : 105.0) * Math.pow(safeScale, 0.82);
		double distanceFactor = 1.0 / (1.0 + Math.pow(listenerDistance / Math.max(24.0, reach), 1.42));
		double base = nuclear ? 2.35 : 0.72;
		double closeBoost = 1.0 + (nuclear ? 1.85 : 0.95)
			* (1.0 - clamp(listenerDistance / Math.max(40.0, reach * 1.35), 0.0, 1.0));
		double intensity = clamp(base * Math.pow(safeScale, 0.72) * distanceFactor * closeBoost,
			0.0, nuclear ? 4.8 : 1.8) * clamp(exposure, 0, 1);
		if (intensity <= 0.004) return;
		int duration = Math.max(nuclear ? 29 : 12, (int) Math.round(duration(listenerDistance)
			* (nuclear ? 1.28 : 0.82) * Math.pow(safeScale, 0.28)));
		addImpulse(visualSeed ^ 0x56495355414C5348L, listenerDistance, safeScale,
			intensity, duration);
	}

	/** A close Phalanx burst is felt, but never competes with an explosion shake. */
	public synchronized void addPhalanxRecoil(final long visualSeed, final double listenerDistance) {
		if (listenerDistance > 5.75) return;
		double proximity = 1.0 - clamp(listenerDistance / 5.75, 0.0, 1.0);
		// This maps to at most a few tenths of a degree for two client ticks.
		addImpulse(visualSeed ^ 0x5048414C414E5858L, listenerDistance, 0.0,
			0.010 + 0.012 * proximity, 2);
	}

	private void addImpulse(final long eventSeed, final double listenerDistance,
		final double gainMarker, final double intensity, final int duration) {
		long mixed = mix(eventSeed ^ Double.doubleToLongBits(listenerDistance)
			^ Double.doubleToLongBits(gainMarker));
		double pitchPhase = phase(mixed);
		double yawPhase = phase(mix(mixed ^ 0x594157L));
		double rollPhase = phase(mix(mixed ^ 0x524F4C4CL));
		while (this.impulses.size() >= MAX_IMPULSES) this.impulses.removeFirst();
		this.impulses.add(new ExplosionShakeImpulse(
			mixed,
			this.currentTick,
			duration,
			intensity,
			pitchPhase,
			yawPhase,
			rollPhase
		));
	}

	public synchronized ExplosionShakeSample sample(final double partialTick) {
		if (approach == 0 && impulses.isEmpty()) return ExplosionShakeSample.ZERO;
		double tick = this.currentTick + clamp(partialTick, 0.0, 1.0);
		// The low-frequency displacement starts through the ground. Keep
		// small, distant tremors visible between successive rendered frames.
		double tremor = Math.pow(approach, 0.76);
		double pitch = tremor * (0.83 * Math.sin(tick * 1.08) + 0.25 * Math.sin(tick * 2.46));
		double yaw = tremor * 0.48 * Math.sin(tick * 1.32);
		double roll = tremor * 0.32 * Math.cos(tick * 1.86);
		double lateral = 0.035 * yaw;
		double vertical = 0.075 * tremor * Math.sin(tick * 1.13 + 0.4);
		double forward = 0.0;
		for (ExplosionShakeImpulse impulse : this.impulses) {
			ExplosionShakeSample sample = impulse.sample(tick);
			pitch += sample.pitch();
			yaw += sample.yaw();
			roll += sample.roll();
			lateral += sample.lateral();
			vertical += sample.vertical();
			forward += sample.forward();
		}
		return new ExplosionShakeSample(
			(float) clamp(pitch, -22.0, 22.0),
			(float) clamp(yaw, -17.0, 17.0),
			(float) clamp(roll, -11.0, 11.0),
			(float) clamp(lateral, -0.34, 0.34),
			(float) clamp(vertical, -0.28, 0.28),
			(float) clamp(forward, -0.22, 0.22)
		);
	}

	public synchronized void clear() {
		this.impulses.clear();
		this.approach = 0;
		this.currentTick = 0L;
	}

	private static int duration(final double distance) {
		if (distance < 40.0) return (int) Math.round(44.0 - distance / 40.0 * 8.0);
		if (distance < 100.0) return (int) Math.round(36.0 - (distance - 40.0) / 60.0 * 8.0);
		if (distance < 300.0) return (int) Math.round(24.0 - (distance - 100.0) / 200.0 * 8.0);
		return Math.max(4, (int) Math.round(11.0
			- Math.min(700.0, distance - 300.0) / 700.0 * 7.0));
	}

	private static double phase(final long value) {
		return (value & 0xFFFFL) / 65536.0 * Math.PI * 2.0;
	}

	private static double clamp(final double value, final double minimum, final double maximum) {
		return Math.max(minimum, Math.min(maximum, value));
	}

	private static long mix(long value) {
		value ^= value >>> 30;
		value *= 0xBF58476D1CE4E5B9L;
		value ^= value >>> 27;
		value *= 0x94D049BB133111EBL;
		return value ^ value >>> 31;
	}
}
