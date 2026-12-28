package com.andye.warmod.fire.client;

import static org.junit.jupiter.api.Assertions.*;

import com.andye.warmod.fire.client.ClientSmokeFlowField.SmokeFlow;
import org.junit.jupiter.api.Test;

class ClientSmokeFlowFieldTest {
    @Test
    void aLargeSealedRoomHasNoWindAndARealCeiling() {
        var room = ClientSmokeFlowField.probe(12, 74, 18, (x,y,z) -> y < 78
            && x > 8 && x < 18 && z > 13 && z < 21, (x,y,z) -> false);
        assertTrue(room.covered());
        assertFalse(room.vented());
        assertEquals(78, room.ceiling());
        assertEquals(9, room.minX());
        assertEquals(18, room.maxX());
        assertEquals(14, room.minZ());
        assertEquals(21, room.maxZ());
    }

    @Test
    void exposedSurfaceAndUndersideOfSameRoofDoNotShareWind() {
        ClientSmokeFlowField.Test air = (x,y,z) -> y != 65 || x >= 2;
        ClientSmokeFlowField.Test sky = (x,y,z) -> y > 65 || x >= 2;
        var under = ClientSmokeFlowField.probe(0, 64, 0, air, sky);
        assertTrue(under.covered());
        assertEquals(65, under.ceiling());
        assertEquals(2, under.exitX());
        assertEquals(0, under.exitZ());
        assertSame(SmokeFlow.OPEN, ClientSmokeFlowField.probe(0, 66, 0, air, sky));
        assertSame(SmokeFlow.BLOCKED, ClientSmokeFlowField.probe(0, 65, 0, air, sky));
    }

    @Test
    void smokeCanLeaveByANarrowOpeningAtTheTopOfTheRoom() {
        var room = ClientSmokeFlowField.probe(0, 32, 0,
            (x,y,z) -> y < 36 && (z != 3 || (x == 0 && y == 35)),
            (x,y,z) -> z > 3);
        assertEquals(3, room.maxZ());
        assertEquals(4, room.exitZ());
        var vent = room.outlet(new net.minecraft.world.phys.Vec3(0.5, 32, 0.5));
        assertEquals(35, vent.base());
        assertEquals(1, vent.maxX());
        assertEquals(5, vent.maxZ());
    }

    @Test
    void noDiagonalLeakOrVentThroughLowDoorway() {
        var room = ClientSmokeFlowField.probe(-1, 32, 0,
            (x,y,z) -> y < 36 && (x != 0 || y < 34) && !(x == -3 && z == 1),
            (x,y,z) -> x >= 1);
        assertFalse(room.vented());
        assertEquals(0, room.maxX());
        assertTrue(room.minX() > -3 || room.maxZ() <= 1);
    }

    @Test
    void fireAtExteriorWallKeepsWindButCannotPassThroughWall() {
        var wall = ClientSmokeFlowField.probe(0, 62, 0, (x,y,z) -> x != 1, (x,y,z) -> true);
        assertFalse(wall.covered());
        assertEquals(1, wall.maxX());
        assertEquals(Double.NEGATIVE_INFINITY, wall.minX());
    }
}
