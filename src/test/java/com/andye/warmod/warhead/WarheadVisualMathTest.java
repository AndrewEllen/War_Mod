package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.andye.warmod.acoustics.AcousticSounds;
import com.andye.warmod.acoustics.physics.AcousticPropagation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class WarheadVisualMathTest {
	@Test
	void nightSkyPulseFollowsTheFlashAndFadesBackToTheOriginalSky() {
		float near = WarheadVisualMath.skyIllumination(2, 350, 3.55F);
		float far = WarheadVisualMath.skyIllumination(2, 2035, 3.55F);
		assertTrue(near > far && far > 0.50F);
		assertTrue(far > WarheadVisualMath.skyIllumination(2, 2035, 1.82F));
		assertEquals(0, WarheadVisualMath.skyIllumination(-1, 350, 3.55F));
		assertEquals(0, WarheadVisualMath.skyIllumination(0, 5000, 3.55F));
		assertTrue(WarheadVisualMath.skyIllumination(WarheadVisualMath.FLASH_TICKS, 350, 3.55F) > 0);
		for (int tick = 3; tick <= WarheadVisualMath.SKY_GLOW_TICKS; tick++) {
			float next = WarheadVisualMath.skyIllumination(tick, 350, 3.55F);
			assertTrue(next <= near && near - next < 0.04F);
			near = next;
		}
		assertEquals(0, near);
	}

	@Test
	void heavyFlashAddsRadianceThenRejoinsTheExistingSkyBeforeShorelineArrival() {
		double beach = 1196.75;
		float heavy = 3.55F;
		float peak = WarheadVisualMath.nuclearRadiance(8, beach, heavy);
		assertTrue(peak > 2 * WarheadVisualMath.skyIllumination(8, beach, heavy));
		assertTrue(peak > WarheadVisualMath.nuclearRadiance(8, 2050, heavy));
		assertEquals(0, WarheadVisualMath.nuclearRadiance(-1, beach, heavy));
		assertEquals(0, WarheadVisualMath.nuclearRadiance(1, 5000, heavy));
		for (int tick = 9; tick <= 64; tick++) {
			float next = WarheadVisualMath.nuclearRadiance(tick, beach, heavy);
			assertTrue(next <= peak && peak - next < 0.06F);
			peak = next;
		}
		for (int tick : new int[]{64, WarheadVisualMath.nuclearArrivalTick(beach), 114, 205}) {
			assertEquals(WarheadVisualMath.skyIllumination(tick, beach, heavy),
				WarheadVisualMath.nuclearRadiance(tick, beach, heavy));
		}
		for (float scale : new float[]{1.82F, 2.70F}) {
			assertEquals(WarheadVisualMath.skyIllumination(8, beach, scale),
				WarheadVisualMath.nuclearRadiance(8, beach, scale));
		}
	}

	@Test
	void risingCloudCoolsEvenWhenFreshParticlesEnterIt() {
		for (float scale : new float[] {1.82F, 2.70F, 3.55F}) {
			assertEquals(0.0F, NuclearCloudDynamics.cloudCooling(30, scale));
			float previous = 0.0F;
			for (int age = 31; age <= 340; age++) {
				float current = NuclearCloudDynamics.cloudCooling(age, scale);
				assertTrue(current >= previous && current - previous < 0.01F);
				previous = current;
			}
			assertEquals(1.0F, previous);
			assertEquals(previous, NuclearCloudDynamics.cloudCooling(1200, scale));
		}
		assertTrue(NuclearCloudDynamics.cloudCooling(120, 1.82F)
			> NuclearCloudDynamics.cloudCooling(120, 3.55F));
	}

	@Test
	void coneActivationIsZeroBelowThreshold() {
		assertEquals(0.0, WarheadVisualMath.coneActivation(0.20), 1.0E-9);
	}

	@Test
	void coneActivationRisesMonotonicallyThroughAttackRange() {
		double previous = 0.0;
		for (int index = 0; index <= 10; index++) {
			double current = WarheadVisualMath.coneActivation(0.32 + index * 0.023);
			assertTrue(current >= previous);
			previous = current;
		}
	}

	@Test
	void vaporBandPhaseRemainsBetweenZeroAndOne() {
		for (int tick = 0; tick < 100; tick++) {
			double phase = WarheadVisualMath.vaporBandPhase(tick + 0.25, 2, 4, 1234L);
			assertTrue(phase >= 0.0 && phase < 1.0);
		}
	}

	@Test
	void coneFadeReachesZeroAtImpact() {
		assertEquals(0.0, WarheadVisualMath.coneFade(0.0), 1.0E-9);
	}

	@Test
	void normalizedSpeedHandlesFiniteVelocity() {
		assertEquals(0.5, WarheadVisualMath.normalizedSpeed(new Vec3(3.0, 4.0, 0.0), 10.0), 1.0E-9);
	}

	@Test
	void nuclearWaveAndBothImpactSoundsReachTheListenerOnTheSameTick() {
		for (double distance : new double[] {15, 234, 500, 1120}) {
			int tick = WarheadVisualMath.nuclearArrivalTick(distance);
			for (var sound : new net.minecraft.resources.Identifier[] {
				AcousticSounds.NUCLEAR_EXPLOSION_ID, AcousticSounds.NUCLEAR_IMPACT_THUD_ID}) {
				assertEquals(tick, AcousticPropagation.delayTicks(distance, AcousticSounds.propagationSpeed(sound)));
			}
			double rate = WarheadVisualMath.NUCLEAR_TIME_SCALE;
			assertTrue(WarheadVisualMath.airShockwaveRadius((tick - 1) * rate) < distance);
			assertTrue(WarheadVisualMath.airShockwaveRadius(tick * rate) >= distance);
		}
	}

	@Test
	void flashIsBriefDirectionalAndLeavesTerrainVisible() {
		double peak = WarheadVisualMath.flashOpacity(0, 100, 1, 4.2F);
		assertTrue(peak > 0.30 && peak <= 0.52);
		assertTrue(WarheadVisualMath.flashOpacity(0, 100, 0, 4.2F) < peak * 0.25);
		assertTrue(WarheadVisualMath.flashOpacity(18, 100, 1, 4.2F) < peak * 0.40);
		assertEquals(0, WarheadVisualMath.flashOpacity(60, 100, 1, 4.2F));
	}

	@Test
	void heavyFireballGrowsUnderGlareAndCoolsIntoTheColumn() {
		float peak = WarheadVisualMath.fireballExpansion(37, 3.55F);
		assertTrue(peak > 0.95F);
		assertTrue(peak > WarheadVisualMath.fireballExpansion(1, 3.55F));
		assertTrue(peak > WarheadVisualMath.fireballExpansion(37, 1.82F));
		assertTrue(peak > WarheadVisualMath.fireballExpansion(175, 3.55F));
		assertTrue(WarheadVisualMath.fireballExpansion(112, 3.55F) > .95F);
		assertEquals(0, WarheadVisualMath.fireballExpansion(246, 3.55F));
	}

	@Test
	void detachedPayloadStaysCoolAboveTheAtmosphereAndBuildsABowWaveOnDescent() {
		var descent = new net.minecraft.world.phys.Vec3(3, -11, 0);
		var dive = new net.minecraft.world.phys.Vec3(3, -19, 0);
		assertEquals(0, WarheadVisualMath.descentHeat(1800, descent));
		assertEquals(0, WarheadVisualMath.descentHeat(200, descent.scale(-1)));
		double warming = WarheadVisualMath.descentHeat(480, descent);
		assertTrue(warming > 0 && warming < WarheadVisualMath.descentHeat(160, dive));
		assertEquals(0, WarheadVisualMath.diveCone(descent));
		assertEquals(1, WarheadVisualMath.diveCone(dive));
	}

	@Test
	void longRangeGlareCoversTheFireballButStaysBoundedAtTheShore() {
		double far = WarheadVisualMath.flashRadius(7, 2035, 3.55F);
		assertTrue(far > 580 && far < 620);
		assertTrue(far > WarheadVisualMath.flashRadius(7, 2035, 1.82F));
		assertTrue(WarheadVisualMath.flashRadius(7, 330, 3.55F) <= 180);
		assertTrue(WarheadVisualMath.flashRadius(60, 2035, 3.55F) > 580);
		assertEquals(0, WarheadVisualMath.flashRadius(WarheadVisualMath.FLASH_TICKS, 2035, 3.55F));
	}

	@Test
	void lowFlightTapersOnlyThePrecursorWhileTheAirPulseUsesSlantRange() {
		assertEquals(1, WarheadVisualMath.groundContact(0));
		assertTrue(WarheadVisualMath.groundContact(0.5) > WarheadVisualMath.groundContact(2));
		assertTrue(WarheadVisualMath.groundContact(2) > 0);
		assertEquals(0, WarheadVisualMath.groundContact(3));
		for (var yield : WarheadYield.values()) {
			double range = Math.hypot(60, 80);
			assertTrue(!WarheadVisualMath.pressureArrived(5, range, yield.nuclear(), yield.visualScale()));
			assertTrue(WarheadVisualMath.pressureArrived(6, range, yield.nuclear(), yield.visualScale()));
			assertTrue(!WarheadVisualMath.pressureArrived(500,
				WarheadVisualMath.airReach(yield.nuclear(), yield.visualScale()) + 1,
				yield.nuclear(), yield.visualScale()));
		}
	}

	@Test
	void groundSignalPrecedesPressureAndContinuesAlonePastItsReach() {
		for (var preset : WarheadYield.values()) {
			float scale = preset.visualScale();
			boolean nuclear = preset.nuclear();
			double reach = WarheadVisualMath.airReach(nuclear, scale);
			double arrival = reach / WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
			assertEquals(0, WarheadVisualMath.groundRumble(arrival * 0.2, reach, nuclear, scale));
			double mid = WarheadVisualMath.groundRumble(arrival * 0.6, reach, nuclear, scale);
			assertTrue(mid > 0 && mid < WarheadVisualMath.groundRumble(arrival, reach, nuclear, scale));
			assertTrue(WarheadVisualMath.groundRumble(arrival, reach * 1.3, nuclear, scale) > 0);
			assertEquals(0, WarheadVisualMath.groundRumble(arrival, reach * 2, nuclear, scale));
			assertEquals(0, WarheadVisualMath.groundRumble(arrival + 30, reach, nuclear, scale));
		}
		assertTrue(WarheadVisualMath.airReach(true, 3.55F) > 2000);
		assertTrue(WarheadVisualMath.airReach(true, 1.82F) < 1500);
	}

	@Test
	void smallerChargesHaveAnAudibleButWeakerGroundOnlyTail() {
		double small = WarheadVisualMath.groundRumble(9, 172, false, WarheadYield.HIGH_EXPLOSIVE.visualScale());
		double large = WarheadVisualMath.groundRumble(9, 172, false, WarheadYield.HEAVY_CONVENTIONAL.visualScale());
		assertTrue(small > 0 && small < large);
		assertEquals(0, WarheadVisualMath.groundRumbleVolume(0));
		assertTrue(WarheadVisualMath.groundRumbleVolume(small) > 0.02);
		assertTrue(WarheadVisualMath.groundRumbleVolume(small) < 0.05);
		assertEquals(0.46F, WarheadVisualMath.groundRumbleVolume(1));
	}

	@Test
	void returnCrossingIsContinuousAndFasterThanOutbound() {
		double start = WarheadVisualMath.nuclearReturnWaveStartTicks(1);
		for (double scale : new double[] {.68, 1, 3.55 / 2.70}) {
			double end = WarheadVisualMath.airShockwaveDurationTicks(scale);
			assertTrue(WarheadVisualMath.nuclearReturnWaveStartTicks(scale) > end);
			assertEquals(-1, WarheadVisualMath.nuclearReturnWaveRadius(end, scale));
			assertEquals(WarheadVisualMath.airShockwaveRadius(end, scale),
				WarheadVisualMath.nuclearReturnWaveMaximumRadius(scale), 1e-6);
		}
		assertEquals(WarheadVisualMath.airShockwaveRadius(start), WarheadVisualMath.nuclearReturnWaveRadius(start, 1), 1e-6);
		assertTrue(WarheadVisualMath.nuclearReturnWaveDurationTicks(1) < start);
		assertEquals(200, WarheadVisualMath.nuclearReturnWaveRadius(
			WarheadVisualMath.nuclearReturnWaveArrivalTicks(200, 1), 1), 1e-6);
	}

	@Test
	void heavierCanopyExpandsInWidthAndDepthWhileRising() {
		for (int age : new int[] {100, 300, 600, 1200}) {
			assertTrue(NuclearCloudDynamics.capRadius(age, 3.55F) > 1.7 * NuclearCloudDynamics.capRadius(age, 1.82F));
			assertTrue(NuclearCloudDynamics.capDepth(age, 3.55F) > 2.0 * NuclearCloudDynamics.capDepth(age, 1.82F));
			assertTrue(NuclearCloudDynamics.capHeight(age + 1, 3.55F) > NuclearCloudDynamics.capHeight(age, 3.55F));
		}
	}

	@Test
	void inwardShellKeepsItsPauseAndConvergesBeforeTheCanopyOpens() {
		for (var yield : new WarheadYield[]{WarheadYield.TACTICAL_NUCLEAR,
				WarheadYield.STRATEGIC_NUCLEAR, WarheadYield.HEAVY_NUCLEAR}) {
			float scale = WarheadYieldScaling.radiusScale(yield.payloadType(), yield.visualScale());
			double outward = WarheadVisualMath.airShockwaveDurationTicks(scale);
			double start = WarheadVisualMath.nuclearReturnWaveStartTicks(scale);
			double finish = NuclearCloudDynamics.collapseTick(yield.visualScale());
			assertEquals(outward + 8, start, 1e-5);
			assertEquals(outward * 0.265, finish - start, 1e-4);
			double reach = WarheadVisualMath.airReach(true, yield.visualScale());
			assertEquals(reach, WarheadVisualMath.nuclearReturnFront(start - 1, scale), 1e-5);
			for (int i = 1; i < 20; i++) {
				double r = reach * i / 20;
				double time = WarheadVisualMath.nuclearReturnWaveArrivalTicks(r, scale);
				assertEquals(r, WarheadVisualMath.nuclearReturnWaveRadius(time, scale), 1e-5);
				assertEquals(0, NuclearCloudDynamics.canopyRelease(time, yield.visualScale()));
			}
			assertEquals(0, WarheadVisualMath.nuclearReturnFront(finish + 1, scale));
			assertEquals(1, NuclearCloudDynamics.compression(finish, yield.visualScale()), 1e-5);
			assertEquals(0, NuclearCloudDynamics.canopyRelease(finish, yield.visualScale()));
			assertTrue(NuclearCloudDynamics.canopyRelease(finish + 45, yield.visualScale()) > 0);
			assertEquals(1, NuclearCloudDynamics.canopyRelease(finish + 90, yield.visualScale()));
		}
	}
}
