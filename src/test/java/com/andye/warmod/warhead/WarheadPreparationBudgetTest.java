package com.andye.warmod.warhead;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

final class WarheadPreparationBudgetTest {
    @Test
    void overlappingCommitsLeaveHeadroomForRelighting() {
        assertEquals(12, WarheadPreparationLeaseManager.overlapBudget(0));
        assertEquals(3, WarheadPreparationLeaseManager.overlapBudget(69));
        assertEquals(0, WarheadPreparationLeaseManager.overlapBudget(72));
        assertEquals(0, WarheadPreparationLeaseManager.overlapBudget(240));
    }

    @Test
    void outerTerrainWaitsForCapacityAndCompletedLeasesStopScanning() {
        int limit = WarheadPreparationLeaseManager.MAX_OUTSTANDING_LOADS;
        assertEquals(48, WarheadPreparationLeaseManager.requestBudget(0, 2300));
        assertEquals(0, WarheadPreparationLeaseManager.requestBudget(limit, 2300));
        assertEquals(5, WarheadPreparationLeaseManager.requestBudget(limit - 5, 2300));
        assertEquals(3, WarheadPreparationLeaseManager.requestBudget(0, 3));
        assertEquals(0, WarheadPreparationLeaseManager.requestBudget(0, 0));
    }

    @Test
    void overlappingFootprintsCountEachOutstandingChunkOnce() {
        var counter = new WarheadLeaseReferenceCounter();
        counter.acquire(1);
        counter.acquire(1);
        counter.acquire(2);
        assertEquals(2, counter.distinctChunks());
        counter.release(1);
        assertEquals(2, counter.distinctChunks());
        counter.release(1);
        assertEquals(1, counter.distinctChunks());
    }
}
