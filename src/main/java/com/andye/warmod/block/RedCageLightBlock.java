package com.andye.warmod.block;

import com.mojang.serialization.MapCodec;
import com.andye.warmod.civildefence.SurfaceMount;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

public final class RedCageLightBlock extends Block {
    public static final MapCodec<RedCageLightBlock> CODEC = simpleCodec(RedCageLightBlock::new);
    public static final BooleanProperty LIT = BlockStateProperties.LIT;
    public static final EnumProperty<AttachFace> FACE = BlockStateProperties.ATTACH_FACE;
    public static final Property<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    private static final SurfaceMount MOUNT = new SurfaceMount(box(3, 0, 3, 13, 11.64, 13));

    public RedCageLightBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(LIT, false).setValue(FACE, AttachFace.FLOOR).setValue(FACING, Direction.NORTH));
    }
    @Override public MapCodec<RedCageLightBlock> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(LIT, FACE, FACING); }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return MOUNT.shape(state.getValue(FACE), state.getValue(FACING)); }
    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return SurfaceMount.supported(level, pos, state.getValue(FACE), state.getValue(FACING));
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(LIT, context.getLevel().hasNeighborSignal(context.getClickedPos()))
            .setValue(FACE, SurfaceMount.attachment(context.getClickedFace()))
            .setValue(FACING, SurfaceMount.facing(context.getClickedFace(), context.getHorizontalDirection()));
    }
    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block,
        @Nullable Orientation orientation, boolean moved) {
        if (!level.isClientSide()) {
            if (!state.canSurvive(level, pos)) { level.destroyBlock(pos, true); return; }
            boolean powered = level.hasNeighborSignal(pos);
            if (state.getValue(LIT) != powered) level.setBlock(pos, state.setValue(LIT, powered), UPDATE_ALL);
        }
    }
}
