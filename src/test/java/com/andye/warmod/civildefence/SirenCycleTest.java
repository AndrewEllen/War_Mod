package com.andye.warmod.civildefence;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SirenCycleTest {
    @Test void idleDoesNotEmitAudio() { assertEquals(-1, new SirenCycle().advance(false)); }
    @Test void sustainedPowerRepeatsTheEntireRisingAndFallingWail() {
        var cycle = new SirenCycle();
        for (int i=0;i<120;i++) assertEquals(i%30, cycle.advance(true));
    }
    @Test void losingPowerPlaysEveryTailGrainAndStops() {
        var cycle = new SirenCycle();
        for (int i=0;i<13;i++) cycle.advance(true);
        float previous = 1;
        for (int i=13;i<30;i++) {
            assertEquals(i, cycle.advance(false));
            assertTrue(cycle.speed() <= previous);
            previous = cycle.speed();
        }
        assertEquals(-1, cycle.advance(false));
        assertEquals(0, cycle.speed());
        assertEquals(-1, cycle.advance(false));
    }
    @Test void earlyShutdownIsQuieterThanFullSpeed() {
        var cycle = new SirenCycle();
        cycle.advance(true);
        assertEquals(13, cycle.advance(false));
        assertTrue(cycle.volume() < .1F);
    }
    @Test void repoweringDuringDecayFinishesTheWailThenStartsOneNewCycle() {
        var cycle = new SirenCycle();
        for(int i=0;i<13;i++)cycle.advance(true);
        for(int i=0;i<8;i++)cycle.advance(false);
        int resumed = cycle.advance(true);
        assertEquals(21, resumed);
        for(int i=22;i<30;i++) assertEquals(i, cycle.advance(true));
        assertEquals(0, cycle.advance(true));
    }
    @Test void powerOffDuringNaturalDescentDoesNotJumpBackToThePeak() {
        var cycle = new SirenCycle();
        for(int i=0;i<22;i++)cycle.advance(true);
        assertEquals(22,cycle.advance(false));
        for(int i=23;i<30;i++)assertEquals(i,cycle.advance(false));
        assertEquals(-1,cycle.advance(false));
    }
}
