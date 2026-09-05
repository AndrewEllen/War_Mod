package com.andye.warmod.block;

import com.andye.warmod.block.entity.ModBlockEntities;
import com.andye.warmod.block.entity.WirelessRedstoneBlockEntity;
import com.andye.warmod.civildefence.WirelessNetworking;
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
    private static final VoxelShape SHAPE = net.minecraft.world.phys.shapes.Shapes.or(
        box(0, 0, 0, 16, 2, 16), box(5, 2, 6, 11, 12.2, 11));
    public WirelessRedstoneBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(RECEIVER, false).setValue(POWER, 0).setValue(FACING, Direction.NORTH));
    }
    @Override protected MapCodec<? extends WirelessRedstoneBlock> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(RECEIVER, POWER, FACING); }
    @Override protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return SHAPE; }
    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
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
