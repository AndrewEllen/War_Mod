package com.andye.warmod.defence;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class DefenceOwnershipPermissionsTest {
    private static final UUID OLD_ACCOUNT = UUID.randomUUID();
    private static final UUID CURRENT_ACCOUNT = UUID.randomUUID();

    @Test void operatorsCanTakeOwnershipInAnyGameMode() {
        for (boolean host : new boolean[]{false, true})
            for (boolean creative : new boolean[]{false, true})
                assertTrue(DefenceOwnershipPermissions.canTakeOwnership(true, host, creative));
    }

    @Test void creativeExceptionIsRestrictedToTheSingleplayerHost() {
        assertTrue(DefenceOwnershipPermissions.canTakeOwnership(false, true, true));
        assertFalse(DefenceOwnershipPermissions.canTakeOwnership(false, true, false));
        assertFalse(DefenceOwnershipPermissions.canTakeOwnership(false, false, true));
        assertFalse(DefenceOwnershipPermissions.canTakeOwnership(false, false, false));
    }

    @Test void takingAnOldAccountsPropertyRequiresTheOverride() {
        assertTrue(DefenceOwnershipPermissions.canClaim(OLD_ACCOUNT, CURRENT_ACCOUNT, true));
        assertFalse(DefenceOwnershipPermissions.canClaim(OLD_ACCOUNT, CURRENT_ACCOUNT, false));
        assertTrue(DefenceOwnershipPermissions.canClaim(null, CURRENT_ACCOUNT, false));
    }

    @Test void repeatedClaimCannotResetYourOwnAllies() {
        assertFalse(DefenceOwnershipPermissions.canClaim(CURRENT_ACCOUNT, CURRENT_ACCOUNT, true));
        assertFalse(DefenceOwnershipPermissions.canClaim(CURRENT_ACCOUNT, CURRENT_ACCOUNT, false));
    }
}
