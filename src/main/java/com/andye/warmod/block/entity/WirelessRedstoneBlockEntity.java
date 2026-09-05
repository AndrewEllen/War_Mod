package com.andye.warmod.block.entity;

import com.andye.warmod.block.WirelessRedstoneBlock;
import com.andye.warmod.civildefence.WirelessFrequency;
import com.andye.warmod.civildefence.WirelessRedstoneNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public final class WirelessRedstoneBlockEntity extends BlockEntity {
    private String frequency = "";
    public WirelessRedstoneBlockEntity(BlockPos pos, BlockState state) { super(ModBlockEntities.WIRELESS_REDSTONE, pos, state); }
    public String frequency() { return frequency; }
    public boolean receiver() { return getBlockState().getValue(WirelessRedstoneBlock.RECEIVER); }
    public static void serverTick(Level level, BlockPos pos, BlockState state, WirelessRedstoneBlockEntity radio) {
        if (level instanceof ServerLevel server) WirelessRedstoneNetwork.visit(server, radio);
    }
    public void setFrequency(String value) {
        frequency = WirelessFrequency.normalize(value);
        setPower(0);
        sync();
    }
    public void toggleMode() {
        if (level == null) return;
        level.setBlock(worldPosition, getBlockState().cycle(WirelessRedstoneBlock.RECEIVER).setValue(WirelessRedstoneBlock.POWER, 0), Block.UPDATE_ALL);
        WirelessRedstoneBlock.notifyOutputs(level, worldPosition);
        sync();
    }
    public void setPower(int value) {
        if (level == null || getBlockState().getValue(WirelessRedstoneBlock.POWER) == value) return;
        level.setBlock(worldPosition, getBlockState().setValue(WirelessRedstoneBlock.POWER, value), Block.UPDATE_ALL);
        if (receiver()) WirelessRedstoneBlock.notifyOutputs(level, worldPosition);
    }
    private void sync() {
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }
    @Override protected void saveAdditional(ValueOutput output) { super.saveAdditional(output); output.putString("frequency", frequency); }
    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        try { frequency = WirelessFrequency.normalize(input.getStringOr("frequency", "")); }
        catch (IllegalArgumentException ignored) { frequency = ""; }
    }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) { return saveCustomOnly(registries); }
}
