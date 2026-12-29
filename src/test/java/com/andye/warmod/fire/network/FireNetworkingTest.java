package com.andye.warmod.fire.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.andye.warmod.fire.FirePhase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class FireNetworkingTest {
    private static final UUID ID = new UUID(1, 2);

    private static FireVisualCell cell(long id, float heat) {
        return new FireVisualCell(id, FireVisualBand.NEAR, 1, 0, 0, 0,
            Vec3.ZERO, new Vec3(0.5, 0.5, 0.5), 1L, 1, 1, heat, 1, 1, 1,
            Vec3.ZERO, 1, id, Direction.UP, FirePhase.FLAMING, 1L);
    }

    private static FireNetworking.ViewerSnapshot prepare(long now, FireNetworking.ViewerState previous,
            FireVisualCell... cells) {
        var view = new FireVisualRepresentationBuilder.Representation(List.of(cells),
            FireVisualBand.COMPLETE_MASK, cells.length, Map.of(), Map.of(), Map.of(), Map.of());
        return FireNetworking.prepare(ID, Vec3.ZERO, now, now, view, List.of(), previous);
    }

    @Test
    void discardedWorkerResultCannotChangeTheBaselineOrRepairDeadline() {
        var a = cell(1, 0.4f);
        var b = cell(2, 0.7f);
        var first = prepare(10, FireNetworking.baseline(null, ID), a, b);
        assertTrue(first.complete());
        assertEquals(2, first.pages().getFirst().cells().size());
        var dropped = prepare(20, first.next(), cell(1, 0.8f), cell(3, 0.6f));
        assertEquals(1, dropped.adds());
        assertEquals(1, dropped.updates());
        assertEquals(List.of(2L), dropped.pages().getFirst().removedCellIds());
        var unchanged = prepare(129, first.next(), a, b);
        assertFalse(unchanged.complete());
        assertTrue(unchanged.pages().getFirst().cells().isEmpty());
        assertEquals(0, unchanged.removals());
        var repair = prepare(130, unchanged.next(), a, b);
        assertTrue(repair.complete());
        assertEquals(first.pages().getFirst().cells(), repair.pages().getFirst().cells());
    }
}
