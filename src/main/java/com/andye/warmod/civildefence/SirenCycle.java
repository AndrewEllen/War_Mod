package com.andye.warmod.civildefence;

/** Half-second overlapping grains follow the source's real motor envelope. */
public final class SirenCycle {
    public static final int GRAIN_TICKS = 10;
    public static final int WIND_DOWN = 13;
    public static final int GRAIN_COUNT = 30;
    private int next = -1;
    private boolean shutdownRequested;
    private float stopGain = 1;
    private float speed;

    public int advance(boolean powered) {
        if (next < 0 || next >= GRAIN_COUNT) {
            if (!powered) { next = -1; speed = 0; return -1; }
            next = 0;
            shutdownRequested = false;
            stopGain = 1;
        }
        if (!powered && !shutdownRequested) {
            shutdownRequested = true;
            // Already descending: finish from this point instead of jumping back up.
            if (next < WIND_DOWN) {
                stopGain = Math.max(.05F, speed);
                next = WIND_DOWN;
            }
        }
        int grain = next++;
        speed = grain >= WIND_DOWN ? stopGain * Math.max(0, 1 - (grain - WIND_DOWN) / 17F) : Math.min(1, (grain + 1) / 13F);
        return grain;
    }
    public float volume() { return shutdownRequested ? stopGain : 1; }
    public float speed() { return speed; }
}
