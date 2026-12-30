package com.andye.warmod.acoustics.physics;

import static org.junit.jupiter.api.Assertions.*;
import com.andye.warmod.acoustics.AcousticSounds;
import com.andye.warmod.warhead.WarheadVisualMath;
import org.junit.jupiter.api.Test;

final class BlastPropagationTimingTest {
    @Test
    void highInterceptionsArriveAfterTheFlashAndFadeOutBeyondGroundBlastRange() {
        double speed = AcousticSounds.propagationSpeed(AcousticSounds.INTERCEPTION_ID);
        assertEquals(107, AcousticPropagation.delayTicks(1829, speed));
        assertEquals(1.0, AcousticAttenuation.interceptionFade(1536, 2304));
        assertTrue(AcousticAttenuation.interceptionFade(1829, 2304) > 0.5);
        assertEquals(0.5, AcousticAttenuation.interceptionFade(1920, 2304), 1.0e-8);
        assertEquals(0.0, AcousticAttenuation.interceptionFade(2304, 2304));
    }

    @Test
    void explosionAndImpactAudioArriveOnTheVisibleFrontForBothClocks() {
        for (boolean nuclear : new boolean[]{false, true}) {
            double clock = nuclear ? WarheadVisualMath.NUCLEAR_TIME_SCALE : 1;
            double speed = AcousticSounds.propagationSpeed(nuclear
                ? AcousticSounds.NUCLEAR_EXPLOSION_ID : AcousticSounds.LARGE_EXPLOSION_ID);
            double thudSpeed = AcousticSounds.propagationSpeed(nuclear
                ? AcousticSounds.NUCLEAR_IMPACT_THUD_ID : AcousticSounds.WARHEAD_IMPACT_THUD_ID);
            assertEquals(speed, thudSpeed, 0.000001);
            assertEquals(343, speed);
            for (double distance : new double[]{10, 150, 480, 1000}) {
                long arrival = AcousticPropagation.delayTicks(distance, speed);
                assertTrue(WarheadVisualMath.airShockwaveRadius(arrival * clock) >= distance);
                assertTrue(WarheadVisualMath.airShockwaveRadius((arrival - 1) * clock) < distance);
                long echo = AcousticPropagation.reflectedDelayTicks(distance, distance + 600, speed);
                assertEquals(AcousticPropagation.delayTicks(600, speed), echo);
            }
        }
        assertEquals(343, AcousticSounds.propagationSpeed(AcousticSounds.RIFLE_FIRE_ID));
    }
}
