package com.andye.warmod.defence;

import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.DataSlot;
import org.jspecify.annotations.Nullable;

public final class DefenceOwnershipPermissions {
    private DefenceOwnershipPermissions() { }

    public static boolean canTakeOwnership(final ServerPlayer actor) {
        var server = actor.level().getServer();
        return canTakeOwnership(
            actor.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER),
            server.isSingleplayer() && server.isSingleplayerOwner(new NameAndId(actor.getGameProfile())),
            actor.isCreative());
    }

    static boolean canTakeOwnership(boolean operator, boolean singleplayerHost, boolean creative) {
        return operator || (singleplayerHost && creative);
    }

    public static boolean canClaim(final @Nullable UUID owner, final ServerPlayer actor) {
        return canClaim(owner, actor.getUUID(), canTakeOwnership(actor));
    }

    static boolean canClaim(@Nullable UUID owner, UUID actor, boolean canTakeOwnership) {
        // Repeated Claim packets must not clear an existing owner's ally list.
        return !actor.equals(owner) && (owner == null || canTakeOwnership);
    }

    /** Per-viewer permission, refreshed by normal menu synchronization (including op/game-mode changes). */
    public static DataSlot takeoverPermission(final Player viewer) {
        if (!(viewer instanceof ServerPlayer actor)) return DataSlot.standalone();
        return new DataSlot() {
            @Override public int get() { return canTakeOwnership(actor) ? 1 : 0; }
            @Override public void set(int value) { }
        };
    }
}
