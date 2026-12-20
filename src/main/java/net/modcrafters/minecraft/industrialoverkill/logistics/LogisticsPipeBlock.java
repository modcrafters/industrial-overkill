package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.machine.neoforge.MachinePorts;
import com.mojang.serialization.MapCodec;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import zone.moddev.mc.lib.gui.runtime.ScreenHost;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import zone.moddev.mc.lib.gui.runtime.MachineMenu;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;

public final class LogisticsPipeBlock extends Block implements EntityBlock {
    static DeferredItem<EnergyPipeItem> BASIC_ENERGY;
    static DeferredItem<PipeBlockerItem> BLOCKER;
    static DeferredHolder<BlockEntityType<?>, BlockEntityType<CollarEntity>> COLLAR;
    public static DeferredHolder<MenuType<?>, MenuType<MachineMenu>> MENU;
    private static final MapCodec<LogisticsPipeBlock> CODEC = simpleCodec(LogisticsPipeBlock::new);
    private static final Map<Direction, EnumProperty<Connection>> SIDES = new EnumMap<>(Direction.class);
    private static final VoxelShape CENTER = box(5.5, 5.5, 5.5, 10.5, 10.5, 10.5);
    private static final Map<Direction, VoxelShape> ARMS = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> COLLARS = new EnumMap<>(Direction.class);
    private final Map<BlockState, VoxelShape> shapes;

    public enum Connection implements StringRepresentable {
        // Keep the original boolean values readable in existing worlds.
        CLOSED("false"), PIPE("true"), MACHINE("machine"), DISABLED("disabled"), BLOCKED("blocked");

        boolean endpoint() { return this == MACHINE || this == DISABLED; }

        private final String name;

        Connection(String name) { this.name = name; }

        @Override
        public String getSerializedName() { return name; }
    }

    static {
        for (var side : Direction.values()) {
            SIDES.put(side, EnumProperty.create(side.getSerializedName(), Connection.class));
            ARMS.put(side, section(side, 10.5, 16, 5));
            COLLARS.put(side, Shapes.or(ARMS.get(side), section(side, 12, 13, 6),
                section(side, 13, 14.5, 7), section(side, 14.5, 16, 9)));
        }
    }

    private static VoxelShape section(Direction side, double start, double end, double width) {
        double min = 8 - width / 2;
        double max = 8 + width / 2;
        boolean positive = side.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        double from = positive ? start : 16 - end;
        double to = positive ? end : 16 - start;
        return switch (side.getAxis()) {
            case X -> box(from, min, min, to, max, max);
            case Y -> box(min, from, min, max, to, max);
            case Z -> box(min, min, from, max, max, to);
        };
    }

    public static void register(IEventBus bus) {
        CollarMenu.register();
        var blocks = DeferredRegister.createBlocks(IndustrialOverkill.MOD_ID);
        var items = DeferredRegister.createItems(IndustrialOverkill.MOD_ID);
        var pipe = blocks.register("logistics_pipe", () -> new LogisticsPipeBlock(
            Properties.of().strength(0.8F).sound(SoundType.COPPER).noOcclusion()));
        items.registerSimpleBlockItem(pipe);
        BASIC_ENERGY = items.registerItem("basic_energy_pipe", properties -> new EnergyPipeItem(pipe.get(), properties));
        items.registerSimpleItem("copper_nugget");
        BLOCKER = items.registerItem("pipe_blocker", PipeBlockerItem::new);
        // Keep pre-migration stacks and their configured channels readable.
        for (String resource : List.of("item", "fluid")) {
            for (String role : List.of("filter", "puller", "pusher")) {
                String path = "basic_" + resource + "_" + role;
                items.addAlias(ResourceLocation.fromNamespaceAndPath(IndustrialOverkill.MOD_ID, path),
                    ResourceLocation.fromNamespaceAndPath("mmdlib", path));
            }
        }
        PipeModule.register(items, bus);
        bus.addListener((RegisterCapabilitiesEvent event) -> PipeEndpoint.register(event));
        bus.addListener(PipeMotion::register);
        bus.addListener(StuckTanks::register);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(PipeNetwork::tick);
        var types = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, IndustrialOverkill.MOD_ID);
        var menus = DeferredRegister.create(Registries.MENU, IndustrialOverkill.MOD_ID);
        COLLAR = types.register("pipe_collar", () ->
            BlockEntityType.Builder.of(CollarEntity::new, pipe.get()).build(null));
        MENU = menus.register("pipe_collar", () -> IMenuTypeExtension.create(CollarMenu::new));
        blocks.register(bus);
        items.register(bus);
        types.register(bus);
        menus.register(bus);
    }

    private LogisticsPipeBlock(Properties properties) {
        super(properties);
        var state = stateDefinition.any();
        for (var property : SIDES.values()) {
            state = state.setValue(property, Connection.CLOSED);
        }
        registerDefaultState(state);
        var cache = new java.util.HashMap<BlockState, VoxelShape>();
        shapes = getShapeForEachState(candidate -> {
            for (var property : SIDES.values())
                if (candidate.getValue(property) == Connection.DISABLED || candidate.getValue(property) == Connection.BLOCKED)
                    candidate = candidate.setValue(property, Connection.CLOSED);
            return cache.computeIfAbsent(candidate, LogisticsPipeBlock::makeShape);
        });
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("io.pipe.transport"));
        lines.add(stack.is(BASIC_ENERGY.get()) ? Component.translatable("io.pipe.energy", EnergyTier.BASIC.rate)
            : Component.translatable("io.pipe.upgrade"));
        lines.add(Component.translatable("io.pipe.recover"));
    }

    @Override
    protected MapCodec<LogisticsPipeBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        SIDES.values().forEach(property -> builder.add(property));
    }

    public static Connection connection(BlockState state, Direction side) {
        return state.getValue(SIDES.get(side));
    }

    static BlockState visible(BlockState state, Direction side, boolean visible) {
        if (!connection(state, side).endpoint()) return state;
        return state.setValue(SIDES.get(side), visible ? Connection.MACHINE : Connection.DISABLED);
    }

    static boolean linked(Level level, BlockPos pos, Direction side) {
        var other = pos.relative(side);
        if (!level.hasChunkAt(other)) return false;
        var here = level.getBlockState(pos);
        var there = level.getBlockState(other);
        return here.getBlock() instanceof LogisticsPipeBlock && there.is(here.getBlock())
            && connection(here, side) == Connection.PIPE && connection(there, side.getOpposite()) == Connection.PIPE;
    }

    static boolean setLink(ServerLevel level, BlockPos pos, Direction side, boolean connect) {
        var other = pos.relative(side);
        if (!level.hasChunkAt(other)) return false;
        var here = level.getBlockState(pos);
        var there = level.getBlockState(other);
        if (!(here.getBlock() instanceof LogisticsPipeBlock) || !there.is(here.getBlock())
            || connection(here, side) == Connection.BLOCKED || connection(there, side.getOpposite()) == Connection.BLOCKED
            || linked(level, pos, side) == connect) return false;
        var value = connect ? Connection.PIPE : Connection.CLOSED;
        // Write both faces together without a neighbour shape update reopening the first half.
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        level.setBlock(pos, here.setValue(SIDES.get(side), value), flags);
        level.setBlock(other, there.setValue(SIDES.get(side.getOpposite()), value), flags);
        if (!connect) PipeNetwork.in(level).disconnected(level, pos, other);
        return true;
    }

    private static boolean hasEndpoint(BlockState state) {
        return state.getValues().containsValue(Connection.MACHINE) || state.getValues().containsValue(Connection.DISABLED);
    }

    @Override
    public CollarEntity newBlockEntity(BlockPos pos, BlockState state) {
        // A transit pipe may carry an energy tier even with no machine faces. Only endpoints tick.
        return new CollarEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (!(level instanceof ServerLevel server) || type != COLLAR.get() || !hasEndpoint(state)) return null;
        return (world, pos, block, entity) -> {
            if (world.getGameTime() % PipeModule.INTERVAL == 0)
                PipeNetwork.in(server).offer(pos);
        };
    }

    static Direction hitSide(BlockPos pos, Vec3 location, Direction face) {
        var offset = location.subtract(Vec3.atCenterOf(pos));
        var side = Direction.getNearest(offset.x, offset.y, offset.z);
        // On an arm, select the arm itself even when clicking its flank.
        return offset.dot(Vec3.atLowerCornerOf(side.getNormal())) > 5.0 / 32.0 ? side : face;
    }

    boolean setBlocked(ServerLevel level, BlockPos pos, Direction side, boolean blocked) {
        var state = level.getBlockState(pos);
        if (!state.is(this) || (connection(state, side) == Connection.BLOCKED) == blocked) return false;
        var other = pos.relative(side);
        var next = blocked || !level.hasChunkAt(other) ? Connection.CLOSED
            : connectionTo(level, side, other, level.getBlockState(other));
        if (!level.setBlockAndUpdate(pos, state.setValue(SIDES.get(side), blocked ? Connection.BLOCKED : next))) return false;
        if (blocked) PipeNetwork.in(level).disconnected(level, pos, other);
        return true;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
        Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.is(Items.REDSTONE) && level.getBlockEntity(pos) instanceof CollarEntity collar
            && collar.tier() == EnergyTier.NONE && player.mayBuild() && !player.isSpectator()) {
            if (level instanceof ServerLevel) {
                collar.upgrade(EnergyTier.BASIC);
                if (!player.isCreative()) stack.shrink(1);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if (stack.is(BLOCKER.get())) return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
        BlockHitResult hit) {
        var side = hitSide(pos, hit.getLocation(), hit.getDirection());
        if (connection(state, side) == Connection.BLOCKED && player.isShiftKeyDown() && player.getMainHandItem().isEmpty()) {
            if (!player.mayBuild() || player.isSpectator()) return InteractionResult.FAIL;
            if (level instanceof ServerLevel server && setBlocked(server, pos, side, false) && !player.isCreative()) {
                var stack = new ItemStack(BLOCKER.get());
                if (!player.getInventory().add(stack)) popResource(level, pos, stack);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (player instanceof ServerPlayer server && !player.isSpectator()) {
            CollarEntity.menuHost(level, pos).open(server, side);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected java.util.List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        var drops = super.getDrops(state, params);
        if (params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof CollarEntity collar
            && collar.tier() == EnergyTier.BASIC) {
            drops.replaceAll(stack -> stack.is(asItem()) ? new ItemStack(BASIC_ENERGY.get(), stack.getCount()) : stack);
        }
        return drops;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moved) {
        if (!next.is(this) && level instanceof ServerLevel server) PipeNetwork.in(server).broken(server, pos);
        if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof CollarEntity collar) {
            if (hasEndpoint(state)) collar.disconnect(next);
            if (collar.tier() != EnergyTier.NONE) PipeNetwork.in(server).energy.invalidate(pos);
        }
        super.onRemove(state, level, pos, next, moved);
    }

    private static VoxelShape makeShape(BlockState state) {
        var shape = CENTER;
        for (var side : SIDES.keySet()) {
            shape = switch (connection(state, side)) {
                case CLOSED, DISABLED, BLOCKED -> shape;
                case PIPE -> Shapes.or(shape, ARMS.get(side));
                case MACHINE -> Shapes.or(shape, COLLARS.get(side));
            };
        }
        return shape;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state);
    }

    private Connection connectionTo(LevelAccessor level, Direction side, BlockPos pos, BlockState neighbor) {
        if (neighbor.is(this)) return connection(neighbor, side.getOpposite()) == Connection.BLOCKED
            ? Connection.CLOSED : Connection.PIPE;
        if (neighbor.isAir() || !(level instanceof Level world)) return Connection.CLOSED;
        var face = side.getOpposite();
        var access = MachinePorts.at(world, pos);
        if (access != null) return CollarEntity.groups(access, side).isEmpty() ? Connection.CLOSED : Connection.MACHINE;
        // A disabled machine side may stop exposing its directional capabilities.
        if (world.getBlockEntity(pos) instanceof ScreenHost host) {
            var inventory = host.screenAutomation();
            if (inventory != null && !inventory.groups().isEmpty()) return Connection.MACHINE;
        }
        for (var resource : PipeResource.values())
            if (resource.handler(world, pos, face) != null) return Connection.MACHINE;
        return world.getCapability(Capabilities.EnergyStorage.BLOCK, pos, face) != null
            ? Connection.MACHINE : Connection.CLOSED;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        var state = defaultBlockState();
        var level = context.getLevel();
        for (var side : SIDES.keySet()) {
            var pos = context.getClickedPos().relative(side);
            state = state.setValue(SIDES.get(side), connectionTo(level, side, pos, level.getBlockState(pos)));
        }
        return state;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
        LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (connection(state, side) == Connection.BLOCKED) return state;
        var next = connectionTo(level, side, neighborPos, neighbor);
        // Two closed windows on existing adjacent pipes encode a disconnected link in the chunk.
        // A newly placed pipe computes its initial arms before it occupies its position.
        if (next == Connection.PIPE && connection(state, side) == Connection.CLOSED
            && connection(neighbor, side.getOpposite()) == Connection.CLOSED && level.getBlockState(pos).is(this))
            return state;
        if (next == Connection.MACHINE && connection(state, side) == Connection.DISABLED) return state;
        return state.setValue(SIDES.get(side), next);
    }
}
