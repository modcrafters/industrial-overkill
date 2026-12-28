package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;

public final class TreeTapBlock extends Block implements EntityBlock {
    static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    static final IntegerProperty FILL = IntegerProperty.create("fill", 0, 4);
    public static final BooleanProperty DRY = BooleanProperty.create("dry");
    private static DeferredHolder<BlockEntityType<?>, BlockEntityType<TreeTapEntity>> TYPE;
    static DeferredBlock<TreeTapBlock> BLOCK;

    public static BlockEntityType<TreeTapEntity> entityType() { return TYPE.get(); }

    public static void register(IEventBus bus) {
        var blocks = DeferredRegister.createBlocks(IndustrialOverkill.MOD_ID);
        var items = DeferredRegister.createItems(IndustrialOverkill.MOD_ID);
        var types = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, IndustrialOverkill.MOD_ID);
        BLOCK = blocks.register("tree_tap", () -> new TreeTapBlock(
            Properties.of().strength(.6f).sound(SoundType.COPPER).noOcclusion()));
        items.registerSimpleBlockItem(BLOCK);
        TYPE = types.register("tree_tap", () -> BlockEntityType.Builder.of(TreeTapEntity::new, BLOCK.get()).build(null));
        blocks.register(bus);
        items.register(bus);
        types.register(bus);
    }

    private TreeTapBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(FILL, 0).setValue(DRY, false));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, FILL, DRY);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var face = context.getClickedFace();
        if (!face.getAxis().isHorizontal()) return null;
        var state = defaultBlockState().setValue(FACING, face);
        var support = support(context.getLevel(), context.getClickedPos(), state);
        if (support == null) return null;
        return state.setValue(DRY, context.getLevel() instanceof ServerLevel server
            && SapReserves.remaining(server, support.root()) == 0);
    }

    // The stump is the first log above the soil. Check at most one more log down.
    record Support(BlockPos root, int interval) {}

    static Support support(LevelReader level, BlockPos pos, BlockState state) {
        var log = pos.relative(state.getValue(FACING).getOpposite());
        if (!level.hasChunkAt(log)) return null;
        var wood = level.getBlockState(log);
        var rate = wood.getBlockHolder().getData(TreeProducts.TAP_TICKS_PER_MB);
        if (rate == null || level instanceof ServerLevel server && SapReserves.placedLog(server, log)) return null;
        var below = level.getBlockState(log.below());
        if (below.is(wood.getBlock()) || below.is(Blocks.MANGROVE_ROOTS) && wood.is(Blocks.MANGROVE_LOG))
            log = log.below();
        if (level instanceof ServerLevel server && SapReserves.placedLog(server, log)) return null;
        return level.getBlockState(log.below()).is(BlockTags.DIRT) ? new Support(log, rate) : null;
    }

    @Override protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return support(level, pos, state) != null;
    }

    @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
            LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (side == state.getValue(FACING).getOpposite() && neighbor.getBlockHolder().getData(TreeProducts.TAP_TICKS_PER_MB) == null)
            return Blocks.AIR.defaultBlockState();
        return super.updateShape(state, side, neighbor, level, pos, neighborPos);
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return switch (state.getValue(FACING)) {
            case NORTH -> box(3, 1, 3, 13, 15, 16);
            case SOUTH -> box(3, 1, 0, 13, 15, 13);
            case WEST -> box(3, 1, 3, 16, 15, 13);
            case EAST -> box(0, 1, 3, 13, 15, 13);
            default -> throw new IllegalStateException();
        };
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TreeTapEntity(pos, state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (!(level instanceof ServerLevel server) || type != TYPE.get()) return null;
        return (world, pos, block, entity) -> ((TreeTapEntity) entity).tick(server, block);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof TreeTapEntity tap) {
            int remaining = tap.remainingSap(server);
            player.displayClientMessage(Component.translatable("tree_tap.amount", tap.amount(), TreeTapEntity.CAPACITY,
                remaining < 0 ? "?" : String.valueOf(remaining)), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("tree_tap.placement"));
        lines.add(Component.translatable("tree_tap.collection"));
        lines.add(Component.translatable("tree_tap.warning"));
    }
}
