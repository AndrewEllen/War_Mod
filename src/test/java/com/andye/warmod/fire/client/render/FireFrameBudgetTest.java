package com.andye.warmod.fire.client.render;

import static org.junit.jupiter.api.Assertions.*;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

final class FireFrameBudgetTest {
    @Test void surfaceCombustionDoesNotCullTheRisingGasThatJoinsIt() {
        var budget = budget();
        for (int i = 0; i < 6; i++) assertTrue(budget.acceptRectangle(0, 0, 1, 1,
            FireFrameBudget.Material.FLAME, 1, 0.60F, true));
        assertFalse(budget.acceptRectangle(0, 0, 1, 1,
            FireFrameBudget.Material.FLAME, 1, 0.60F, true));
        for (int i = 0; i < 12; i++) assertTrue(budget.acceptRectangle(0, 0, 1, 1,
            FireFrameBudget.Material.FLAME, 1, 0.55F, false));
        assertFalse(budget.acceptRectangle(0, 0, 1, 1,
            FireFrameBudget.Material.FLAME, 1, 0.55F, false));
        assertEquals(18, budget.stats().flames());
        budget.reset();
        assertTrue(budget.acceptRectangle(0, 0, 1, 1,
            FireFrameBudget.Material.FLAME, 1, 0.60F, true));
        budget.reset();
        for (int i = 0; i < 4096; i++) assertTrue(budget.acceptRectangle(
            0.5F, 0.5F, 0.500001F, 0.500001F, FireFrameBudget.Material.FLAME,
            1, 0.55F, i % 2 == 0));
        assertFalse(budget.acceptRectangle(0.5F, 0.5F, 0.500001F, 0.500001F,
            FireFrameBudget.Material.FLAME, 1, 0.60F, true));
    }

    private FireFrameBudget budget() {
        return new FireFrameBudget(new Matrix4f().perspective((float)Math.toRadians(70),
            16F / 9F, 0.05F, 1000F), new Matrix4f(), 1);
    }
    @Test void rejectedParticlesCannotCauseUnboundedPreparationWork() {
        var budget = budget();
        int prepared = 0;
        while (budget.prepare(FireFrameBudget.Material.FLAME)) {
            assertFalse(budget.acceptRectangle(2, 2, 3, 3, FireFrameBudget.Material.FLAME));
            assertTrue(++prepared < 20000, "offscreen/rejected particles must not keep doing expensive motion work");
        }
        assertEquals(0, budget.stats().flames());
        budget.reset();
        assertTrue(budget.prepare(FireFrameBudget.Material.FLAME));
    }
    @Test void closeFullscreenFlamesCannotGrowWithoutBound() {
        var budget = budget();
        int accepted = 0;
        for (int index = 0; index < 10000; index++)
            if (budget.acceptRectangle(-2, -2, 3, 3, FireFrameBudget.Material.FLAME)) accepted++;
        assertEquals(15, accepted);
        assertEquals(9985, budget.stats().overdrawRejected());
    }
    @Test void smokeAndFlamesHaveIndependentCoverageAndResetEachFrame() {
        var budget = budget();
        for (int index = 0; index < 7; index++)
            assertTrue(budget.acceptRectangle(0, 0, 1, 1, FireFrameBudget.Material.FLAME));
        for (int index = 0; index < 4; index++)
            assertTrue(budget.acceptRectangle(0, 0, 1, 1, FireFrameBudget.Material.SMOKE));
        assertFalse(budget.acceptRectangle(0, 0, 1, 1, FireFrameBudget.Material.SMOKE));
        budget.reset();
        assertTrue(budget.acceptRectangle(0, 0, 1, 1, FireFrameBudget.Material.FLAME));
        assertEquals(1, budget.stats().flames());
        assertEquals(0, budget.stats().smoke());
    }
    @Test void aSmallFlameMayStraddleTheEdgeOfASaturatedTileButNotPileUp() {
        var budget = budget();
        for (int i = 0; i < 8; i++) {
            assertTrue(budget.acceptRectangle(0, 0, 1F / 32, 1F / 18,
                FireFrameBudget.Material.FLAME, 1, 0.5F, true));
        }
        assertTrue(budget.acceptRectangle(0.9F / 32, 0, 1.9F / 32, 1F / 18,
            FireFrameBudget.Material.FLAME, 1, 0.5F, true));
        assertFalse(budget.acceptRectangle(0, 0, 1F / 32, 1F / 18,
            FireFrameBudget.Material.FLAME, 1, 0.5F, true));
    }

    @Test void tinyCardsStillHaveAHardGeometryLimit() {
        var budget = budget();
        int accepted = 0;
        for (int index = 0; index < 10000; index++)
            if (budget.acceptRectangle(0.5F, 0.5F, 0.50001F, 0.50001F,
                FireFrameBudget.Material.FLAME)) accepted++;
        assertEquals(4096, accepted);
    }
    @Test void joinedTonguesReserveBothSegmentsWithoutDoubleChargingTheirSilhouette() {
        var budget = budget();
        for (int i = 0; i < 15; i++) assertTrue(budget.acceptRectangle(0, 0, 1, 1,
            FireFrameBudget.Material.FLAME, 2, 0.45F));
        assertEquals(30, budget.stats().flames());
        assertFalse(budget.acceptRectangle(0, 0, 1, 1, FireFrameBudget.Material.FLAME, 2, 0.45F));
        budget.reset();
        for (int i = 0; i < 4095; i++) assertTrue(budget.acceptRectangle(0.5F, 0.5F, 0.50001F,
            0.50001F, FireFrameBudget.Material.FLAME));
        assertFalse(budget.acceptRectangle(0.5F, 0.5F, 0.50001F, 0.50001F,
            FireFrameBudget.Material.FLAME, 2, 0.45F));
        assertEquals(4095, budget.stats().flames());
        assertTrue(budget.acceptRectangle(0.5F, 0.5F, 0.50001F, 0.50001F, FireFrameBudget.Material.FLAME));
        assertEquals(4096, budget.stats().flames());
    }
    @Test void clippingCountsOnlyTheVisiblePartOfACard() {
        var budget = budget();
        for (int index = 0; index < 7; index++)
            assertTrue(budget.acceptRectangle(-100, -100, 0.5F, 0.5F,
                FireFrameBudget.Material.FLAME));
        assertTrue(budget.acceptRectangle(0.5F, 0.5F, 1, 1, FireFrameBudget.Material.FLAME));
        assertFalse(budget.acceptRectangle(Float.NaN, 0, 1, 1, FireFrameBudget.Material.FLAME));
    }
    @Test void cameraFacingCardsBehindTheEyeOrOutsideTheViewAreRejected() {
        var budget = budget();
        assertTrue(budget.accept(0, 0, -3, 0.3F, 2, FireFrameBudget.Material.FLAME));
        assertFalse(budget.accept(0, 0, 3, 0.3F, 2, FireFrameBudget.Material.FLAME));
        assertFalse(budget.accept(100, 0, -3, 0.3F, 2, FireFrameBudget.Material.FLAME));
        assertEquals(2, budget.stats().offscreen());
    }
}
