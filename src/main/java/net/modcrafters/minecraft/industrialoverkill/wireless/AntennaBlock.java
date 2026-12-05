package net.modcrafters.minecraft.industrialoverkill.wireless;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public abstract class AntennaBlock extends Block implements EntityBlock {
    public final WirelessTier tier;

    AntennaBlock(Properties properties, WirelessTier tier) {
        super(properties);
        this.tier = tier;
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return AntennaEntity.create(pos, state); }
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide || (type != WirelessPower.ANTENNA.get() && type != WirelessPower.RECEIVER_TYPE.get())) return null;
        return (world, pos, block, entity) -> ((AntennaEntity) entity).tick();
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return level.getBlockEntity(pos) instanceof AntennaEntity antenna
            && zone.moddev.mc.lib.gui.runtime.ScreenRuntime.open(player, antenna)
            ? InteractionResult.sidedSuccess(level.isClientSide) : InteractionResult.PASS;
    }

    @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moved) {
        if (!state.is(next.getBlock()) && !level.isClientSide && level.getBlockEntity(pos) instanceof ReceiverEntity receiver)
            receiver.dropLinks();
        super.onRemove(state, level, pos, next, moved);
    }

    @Override protected boolean isSignalSource(BlockState state) { return true; }
    @Override public boolean canConnectRedstone(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return level.getBlockEntity(pos) instanceof AntennaEntity antenna && antenna.screenRedstone().connects(side);
    }
    @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return level.getBlockEntity(pos) instanceof AntennaEntity antenna ? antenna.screenRedstone().signal(side) : 0;
    }

    static final class Emitter extends AntennaBlock {
        Emitter(Properties properties, WirelessTier tier) {
            super(properties, tier);
            registerDefaultState(defaultBlockState().setValue(BlockStateProperties.FACING, Direction.UP).setValue(BlockStateProperties.LIT, false));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(BlockStateProperties.FACING, BlockStateProperties.LIT);
        }
        @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(BlockStateProperties.FACING, context.getClickedFace());
        }
        @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            return !level.isEmptyBlock(pos.relative(state.getValue(BlockStateProperties.FACING).getOpposite()));
        }
        @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor, LevelAccessor level,
            BlockPos pos, BlockPos neighborPos) {
            if (side == state.getValue(BlockStateProperties.FACING).getOpposite() && neighbor.isAir()) return Blocks.AIR.defaultBlockState();
            return super.updateShape(state, side, neighbor, level, pos, neighborPos);
        }
        @Override protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(BlockStateProperties.FACING, rotation.rotate(state.getValue(BlockStateProperties.FACING)));
        }
        @Override protected BlockState mirror(BlockState state, Mirror mirror) {
            return rotate(state, mirror.getRotation(state.getValue(BlockStateProperties.FACING)));
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
            return switch (state.getValue(BlockStateProperties.FACING)) {
                case UP -> box(3.5, 0, 4, 12.5, 12.375, 15.375);
                case DOWN -> box(3.5, 3.625, 0.625, 12.5, 16, 12);
                case NORTH -> box(3.5, 4, 3.625, 12.5, 15.375, 16);
                case EAST -> box(0, 4, 3.5, 12.375, 15.375, 12.5);
                case SOUTH -> box(3.5, 4, 0, 12.5, 15.375, 12.375);
                case WEST -> box(3.625, 4, 3.5, 16, 15.375, 12.5);
            };
        }
    }

    static final class Receiver extends AntennaBlock {
        Receiver(Properties properties, WirelessTier tier) {
            super(properties, tier);
            var state = defaultBlockState();
            for (var wire : PipeBlock.PROPERTY_BY_DIRECTION.values()) state = state.setValue(wire, false);
            registerDefaultState(state.setValue(BlockStateProperties.LIT, false));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(BlockStateProperties.LIT);
            PipeBlock.PROPERTY_BY_DIRECTION.values().forEach(property -> builder.add(property));
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
            return box(4, 0, 4, 12, 14, 12);
        }
    }
}
