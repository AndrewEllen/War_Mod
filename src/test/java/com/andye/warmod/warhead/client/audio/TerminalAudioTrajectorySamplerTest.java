package com.andye.warmod.warhead.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.andye.warmod.warhead.WarheadDeliveryMode;
import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.warhead.WarheadVisualMath;
import com.andye.warmod.warhead.WarheadYield;
import com.andye.warmod.warhead.client.WarheadVisualState;
import com.andye.warmod.warhead.network.ClientboundWarheadLaunchPayload;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class TerminalAudioTrajectorySamplerTest {
    private static final double SPEED = WarheadVisualMath.AIR_SHOCKWAVE_SPEED_BLOCKS_PER_TICK;
    private static final long LAUNCH = 1500000L;

    private static WarheadVisualState dive() {
        return WarheadVisualState.fromPayload(new ClientboundWarheadLaunchPayload(
            UUID.randomUUID(), 3807.5, 556, 1915.5, 3935.5, 76, 1920.5, LAUNCH, 31, 42L,
            WarheadPayloadType.NUCLEAR, WarheadYield.HEAVY_NUCLEAR, WarheadDeliveryMode.SINGLE,
            0, 1, new Vec3(4.8, -10.05, 0.18)));
    }

    @Test
    void flybySoundFollowsTheApproachAndDepartureWithoutStalling() {
        var state = dive();
        Vec3 listener = new Vec3(3905.5, 271.62, 1933.5);
        double previous = -1;
        for (int tick = 18; tick <= 42; tick++) {
            double now = LAUNCH + tick;
            var sample = TerminalAudioTrajectorySampler.sample(state, now, listener);
            assertTrue(sample.rushActive());
            assertEquals(now, sample.sourceTick() + sample.apparentDistance() / SPEED, 0.012);
            assertTrue(sample.elapsedTicks() > previous);
            previous = sample.elapsedTicks();
        }
    }

    @Test
    void theLastSoundCanArriveAfterImpactButCannotRepeat() {
        var state = dive();
        Vec3 listener = state.intendedTarget().add(900, 0, 0);
        double first = LAUNCH + listener.distanceTo(state.startPosition()) / SPEED;
        double last = LAUNCH + state.flightTicks() + listener.distanceTo(state.intendedTarget()) / SPEED;
        assertFalse(TerminalAudioTrajectorySampler.sample(state, first - .25, listener).rushActive());
        assertTrue(TerminalAudioTrajectorySampler.sample(state, first + 1, listener).rushActive());
        assertTrue(TerminalAudioTrajectorySampler.sample(state, last - .25, listener).rushActive());
        assertFalse(TerminalAudioTrajectorySampler.sample(state, last + .25, listener).rushActive());
    }
}
