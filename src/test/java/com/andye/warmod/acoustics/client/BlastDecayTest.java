package com.andye.warmod.acoustics.client;

import static org.junit.jupiter.api.Assertions.*;

import com.andye.warmod.acoustics.ModSoundEvents;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

final class BlastDecayTest {
    static { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    private static final AcousticEnvironment PLAIN = new AcousticEnvironment(0, 0, true, 0, 0, 0, List.of());

    @Test
    void distanceAndCoverSelectFilteredRollsWithBoundedGain() {
        var shelter = new AcousticEnvironment(0.9, 6, false, 0.94, 0.3, 0.18, List.of());
        var close = BlastDecay.roll(true, 2.86, 0.7, 1, 60, PLAIN);
        var far = BlastDecay.roll(true, 2.86, 0.25, 1, 940, PLAIN);
        var covered = BlastDecay.roll(true, 2.86, 0.2, 1, 60, shelter);
        var small = BlastDecay.roll(false, 0.46, 0.5, 1, 60, PLAIN);
        assertEquals(ModSoundEvents.BLAST_DEEP_CLEAR_ID, close.sound());
        assertEquals(ModSoundEvents.BLAST_DEEP_DARK_ID, far.sound());
        assertEquals(far.sound(), covered.sound());
        assertTrue(far.gain() < close.gain() && covered.gain() < close.gain());
        assertTrue(close.delay() > small.delay() && small.delay() > 0);
        assertTrue(close.pitch() < small.pitch());
        assertTrue(BlastDecay.roll(true, 3, 5, 1, 8, shelter).gain() <= 0.62F);
    }

    @Test
    void cliffReflectionsSoftenWithExtraTravelAndDoNotReplayTheAttack() {
        var first = BlastDecay.reflection(80, 126, 0, 0.32, 1);
        var last = BlastDecay.reflection(80, 420, 0, 0.32, 1);
        assertEquals(ModSoundEvents.BLAST_RETURN_CLEAR_ID, first.sound());
        assertEquals(ModSoundEvents.BLAST_RETURN_DARK_ID, last.sound());
        assertTrue(last.gain() < first.gain());
        assertTrue(last.pitch() < first.pitch());
        assertEquals(last.sound(), BlastDecay.reflection(80, 126, 0.7, 0.32, 1).sound());
    }
}
