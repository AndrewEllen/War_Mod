package com.andye.warmod.block.entity;

import com.andye.warmod.acoustics.AcousticEngine;
import com.andye.warmod.block.AirRaidSirenBlock;
import com.andye.warmod.civildefence.SirenAcoustics;
import com.andye.warmod.civildefence.SirenCycle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public final class AirRaidSirenBlockEntity extends BlockEntity {
    private final SirenCycle cycle = new SirenCycle();
    private int ticksUntilGrain;
    private float speed, clientSpeed;
    private float angle, previousAngle;
    public AirRaidSirenBlockEntity(BlockPos pos, BlockState state) { super(ModBlockEntities.AIR_RAID_SIREN, pos, state); }
    public static void tick(Level level, BlockPos pos, BlockState state, AirRaidSirenBlockEntity siren) {
        if (level.isClientSide()) {
            siren.previousAngle = siren.angle;
            siren.clientSpeed += (siren.speed - siren.clientSpeed) * .15F;
            siren.angle += siren.clientSpeed * 38;
            if (siren.angle >= 360) { siren.angle -= 360; siren.previousAngle -= 360; }
            return;
        }
        if (!(level instanceof ServerLevel server) || --siren.ticksUntilGrain > 0) return;
        siren.ticksUntilGrain = SirenCycle.GRAIN_TICKS;
        boolean powered = level.hasNeighborSignal(pos);
        if (state.getValue(AirRaidSirenBlock.POWERED) != powered)
            level.setBlock(pos, state.setValue(AirRaidSirenBlock.POWERED, powered), Block.UPDATE_ALL);
        int grain = siren.cycle.advance(powered);
        if (grain < 0) siren.ticksUntilGrain = 1;
        float oldSpeed = siren.speed;
        siren.speed = siren.cycle.speed();
        if (oldSpeed != siren.speed) level.sendBlockUpdated(pos, siren.getBlockState(), siren.getBlockState(), Block.UPDATE_CLIENTS);
        if (grain >= 0) AcousticEngine.playSound(server, net.minecraft.world.phys.Vec3.atCenterOf(pos), SirenAcoustics.grain(grain), SoundSource.BLOCKS, siren.cycle.volume(), 1);
    }
    public float angle(float partialTick) { return previousAngle + (angle - previousAngle) * partialTick; }
    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putFloat("rotor_speed", speed);
    }
    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        speed = Math.clamp(input.getFloatOr("rotor_speed", 0), 0, 1);
    }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) { return saveCustomOnly(registries); }
}
