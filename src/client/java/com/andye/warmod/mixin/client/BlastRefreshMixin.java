package com.andye.warmod.mixin.client;

import com.andye.warmod.warhead.client.BlastRefresh;
import com.llamalad7.mixinextras.injector.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ClientLevel.class)
public abstract class BlastRefreshMixin implements BlastRefresh.LightQueue {
    @Unique private final LongOpenHashSet war_mod$lightDirty = new LongOpenHashSet();
    @Unique private boolean war_mod$polling;

    @Override public LongOpenHashSet war_mod$dirtyLights() {
        return war_mod$polling ? war_mod$lightDirty : null;
    }

    @WrapMethod(method = "pollLightUpdates")
    private void warMod$pollLights(Operation<Void> original) {
        if (war_mod$polling) {
            original.call();
            return;
        }
        war_mod$polling = true;
        try {
            original.call();
        } finally {
            war_mod$polling = false;
            if (!war_mod$lightDirty.isEmpty())
                BlastRefresh.submitLights((ClientLevel)(Object)this, war_mod$lightDirty);
        }
    }

    @WrapWithCondition(method = "setBlocksDirty", at = @org.spongepowered.asm.mixin.injection.At(
        value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;setBlockDirty(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V"))
    private boolean warMod$dirty(LevelExtractor renderer, BlockPos pos, BlockState before, BlockState after) {
        return !BlastRefresh.collect((ClientLevel)(Object)this, pos);
    }

    @WrapWithCondition(method = "sendBlockUpdated", at = @org.spongepowered.asm.mixin.injection.At(
        value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;blockChanged(Lnet/minecraft/core/BlockPos;I)V"))
    private boolean warMod$changed(LevelExtractor renderer, BlockPos pos, int flags) {
        return (flags & Block.UPDATE_IMMEDIATE) != 0 || !BlastRefresh.collect((ClientLevel)(Object)this, pos);
    }
}
