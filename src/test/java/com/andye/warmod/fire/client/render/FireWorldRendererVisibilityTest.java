package com.andye.warmod.fire.client.render;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;

final class FireWorldRendererVisibilityTest {
    static { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test
    void transparentAndPartialBlocksCannotHideAnEntireFlameVolume() {
        assertTrue(FireWorldRenderer.opaqueForFireCulling(Blocks.STONE.defaultBlockState()));
        assertFalse(FireWorldRenderer.opaqueForFireCulling(Blocks.GLASS.defaultBlockState()));
        assertFalse(FireWorldRenderer.opaqueForFireCulling(Blocks.OAK_LEAVES.defaultBlockState()));
        assertFalse(FireWorldRenderer.opaqueForFireCulling(Blocks.STONE_SLAB.defaultBlockState()));
    }
    @Test
    void terrainBoundaryUsesNegotiatedChunkDistanceRatherThanProjectionZoom() {
        assertTrue(FireWorldRenderer.supportWithinRenderDistance(0, 0, 255, 0, 0, 15));
        assertFalse(FireWorldRenderer.supportWithinRenderDistance(0, 0, 257, 0, 0, 15));
    }

    @Test
    void nearbyParentBoundsRemainEligibleAtTheTerrainEdge() {
        // An aggregate whose occupied support reaches the final rendered chunk
        // must not disappear merely because its centroid lies just outside it.
        assertTrue(FireWorldRenderer.supportWithinRenderDistance(0, 0, 264, 0, 8, 15));
        assertFalse(FireWorldRenderer.supportWithinRenderDistance(0, 0, 266, 0, 8, 15));
    }
}
