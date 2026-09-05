package com.andye.warmod.block;

import com.andye.warmod.block.entity.ModBlockEntities;
import com.andye.warmod.block.entity.WirelessRedstoneBlockEntity;
import com.andye.warmod.civildefence.WirelessNetworking;
import com.andye.warmod.civildefence.SurfaceMount;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

public final class WirelessRedstoneBlock extends BaseEntityBlock {
    public static final MapCodec<WirelessRedstoneBlock> CODEC = simpleCodec(WirelessRedstoneBlock::new);
    public static final BooleanProperty RECEIVER = BooleanProperty.create("receiver");
    public static final IntegerProperty POWER = BlockStateProperties.POWER;
    public static final Property<Direction> FACING = HorizontalDirectionalBlock.FACING;
    public static final EnumProperty<AttachFace> FACE = BlockStateProperties.ATTACH_FACE;
    private static final SurfaceMount SENDER_MOUNT = new SurfaceMount(net.minecraft.world.phys.shapes.Shapes.or(
        box(0, 0, 0, 16, 2, 16), box(7, 2, 8, 9, 3.15, 10), box(7.6, 3.15, 8.6, 8.4, 12.15, 9.4),
        box(2.8, 2, 9.8, 4.2, 4.5, 11.2), box(11.8, 2, 9.8, 13.2, 4.5, 11.2)));
    private static final SurfaceMount RECEIVER_MOUNT = new SurfaceMount(net.minecraft.world.phys.shapes.Shapes.or(
        box(0, 0, 0, 16, 2, 16), box(5, 2, 6.5, 11, 9.65, 10.25),
        box(2.8, 2, 9.8, 4.2, 4.5, 11.2), box(11.8, 2, 9.8, 13.2, 4.5, 11.2)));
    public WirelessRedstoneBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(RECEIVER, false).setValue(POWER, 0).setValue(FACING, Direction.NORTH).setValue(FACE, AttachFace.FLOOR));
    }
    @Override protected MapCodec<? extends WirelessRedstoneBlock> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(RECEIVER, POWER, FACING, FACE); }
    @Override protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return (state.getValue(RECEIVER) ? RECEIVER_MOUNT : SENDER_MOUNT).shape(state.getValue(FACE), state.getValue(FACING));
    }
    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return SurfaceMount.supported(level, pos, state.getValue(FACE), state.getValue(FACING));
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACE, SurfaceMount.attachment(context.getClickedFace()))
            .setValue(FACING, SurfaceMount.facing(context.getClickedFace(), context.getHorizontalDirection()));
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new WirelessRedstoneBlockEntity(pos, state); }
    @Override public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide() ? null : createTickerHelper(type, ModBlockEntities.WIRELESS_REDSTONE, WirelessRedstoneBlockEntity::serverTick);
    }
    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        if (!player.mayBuild() || !(player instanceof ServerPlayer serverPlayer)
            || !(level.getBlockEntity(pos) instanceof WirelessRedstoneBlockEntity radio)) return InteractionResult.FAIL;
        if (player.isShiftKeyDown()) radio.toggleMode();
        else WirelessNetworking.open(serverPlayer, radio);
        return InteractionResult.SUCCESS_SERVER;
    }
    @Override protected boolean isSignalSource(BlockState state) { return true; }
    @Override protected int ownSignal(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getValue(RECEIVER) ? state.getValue(POWER) : 0;
    }
    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) { return ownSignal(state, level, pos); }
    @Override protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) { return ownSignal(state, level, pos); }
    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, @Nullable Orientation orientation, boolean moved) {
        if (!level.isClientSide() && !state.canSurvive(level, pos)) level.destroyBlock(pos, true);
    }
    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) { notifyOutputs(level, pos); }
    public static void notifyOutputs(Level level, BlockPos pos) {
        level.updateNeighborsAt(pos, ModBlocks.WIRELESS_REDSTONE);
        // Strong power must also reach redstone attached to every adjacent solid block.
        for (Direction direction : Direction.values()) level.updateNeighborsAt(pos.relative(direction), ModBlocks.WIRELESS_REDSTONE);
    }
}
