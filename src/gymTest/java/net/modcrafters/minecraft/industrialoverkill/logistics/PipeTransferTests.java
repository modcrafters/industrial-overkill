package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AddonSpec;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.FilterControl;
import zone.moddev.mc.lib.api.automation.InventoryFilter;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.api.capabilities.SideConfig;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID)
@GameTestHolder(IndustrialOverkill.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PipeTransferTests {
    private static final ResourceLocation PIPE = ResourceLocation.parse("industrial_overkill:logistics_pipe");

    private static ItemStack module(AddonSpec spec) {
        return new ItemStack(BuiltInRegistries.ITEM.get(spec.type()));
    }

    @SubscribeEvent
    public static void filters(RegisterCapabilitiesEvent event) {
        // Two test-only filter stacks with disjoint allowlists.
        InventoryFilter rule = new InventoryFilter() {
            @Override public ResourceType<?> resource(ItemStack stack) { return ResourceType.ITEMS; }
            @Override public ResourceLocation editorType(ItemStack stack) { return PIPE; }
            @Override public FilterControl controls(ItemStack stack) {
                return new FilterControl.Samples("sample", 1, ResourceType.ITEMS);
            }
            @Override public boolean matches(ItemStack filter, Object value, HolderLookup.Provider registries) {
                return value instanceof ItemStack item && item.is(filter.is(Items.PAPER) ? Items.IRON_INGOT : Items.COAL);
            }
        };
        event.registerItem(AddonCapabilities.FILTER, (stack, context) -> rule, Items.PAPER, Items.MAP);
    }

    @GameTest(template = "gym_empty")
    public static void mixedInventoryFiltersAndBudgetsAreIndependent(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(PIPE).defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var mixed = (BarrelBlockEntity) level.getBlockEntity(pos.west());
        var passive = (BarrelBlockEntity) level.getBlockEntity(pos.east());
        mixed.setItem(0, new ItemStack(Items.GOLD_INGOT, 10));
        mixed.setItem(1, new ItemStack(Items.COAL, 10));
        passive.setItem(0, new ItemStack(Items.DIAMOND, 10));
        passive.setItem(1, new ItemStack(Items.IRON_INGOT, 10));
        var slots = ((CollarEntity) level.getBlockEntity(pos)).configuration(Direction.WEST).slots();
        h.assertTrue(slots.insertItem(0, module(TransferModules.ITEM_PUSHER), false).isEmpty()
            && slots.insertItem(2, module(TransferModules.ITEM_PULLER), false).isEmpty()
            && !slots.isItemValid(1, module(TransferModules.ITEM_PUSHER))
            && !slots.isItemValid(3, module(TransferModules.ITEM_PULLER)), "One module per direction");
        h.assertTrue(slots.insertItem(AutomationInventory.filterSlot(0, 0), new ItemStack(Items.MAP), false).isEmpty()
            && slots.insertItem(AutomationInventory.filterSlot(0, 2), new ItemStack(Items.PAPER), false).isEmpty(),
            "Each column accepts its own filter");
        var network = new PipeNetwork();
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 2, "Both directions can launch in one interval");
        network.advance(level);
        h.assertTrue(mixed.countItem(Items.IRON_INGOT) == 4 && mixed.countItem(Items.COAL) == 6
            && passive.countItem(Items.COAL) == 4 && passive.countItem(Items.IRON_INGOT) == 6
            && mixed.countItem(Items.GOLD_INGOT) == 10 && passive.countItem(Items.DIAMOND) == 10,
            "Only iron enters and only coal leaves the mixed inventory");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void transitNodeRecoversPooledFluids(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(PIPE).defaultBlockState());
        var collar = CollarEntity.menuHost(level, pos);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(pos.getX(), pos.getY(), pos.getZ());
        var menu = new CollarMenu(1, player.getInventory(), collar, Direction.UP, collar.endpoints(player), 1L);
        menu.broadcastChanges();
        h.assertTrue(menu.stillValid(player) && !menu.connected(Direction.UP)
            && !menu.configure(player, CollarMenu.HIGHER) && !menu.stuckSlot(0).mayPlace(new ItemStack(Items.BUCKET)),
            "A transit pipe exposes the recovery row without requiring a machine");

        var neighbor = pos.east();
        level.setBlockAndUpdate(neighbor, Block.updateFromNeighbourShapes(level.getBlockState(pos), level, neighbor));
        h.assertTrue(menu.linked(Direction.EAST), "The second pipe is part of the same network");
        var entries = new net.minecraft.nbt.ListTag();
        for (int i = 0; i < 9; i++) {
            var cargo = i == 1 || i == 7 ? new PipeCargo(new ItemStack(Items.COAL), FluidStack.EMPTY)
                : new PipeCargo(ItemStack.EMPTY, new FluidStack(i == 2 ? Fluids.LAVA : Fluids.WATER, 250));
            var entry = cargo.save(level.registryAccess());
            entry.putLongArray("path", new long[] {(i < 7 ? pos : neighbor).asLong()});
            entries.add(entry);
        }
        var data = new CompoundTag();
        data.put("shipments", entries);
        var network = PipeNetwork.load(data, level.registryAccess());
        var row = new PipeNetwork.StuckCargo[3];
        h.assertTrue(network.stuckCargo(pos, row) == 0 && row[0].fluid().getAmount() == 1250
            && row[1].stack().is(Items.COAL) && row[2].fluid().getAmount() == 250, "Mixed cargo keeps first-seen order");
        var bucket = new ItemStack(Items.BUCKET);
        var other = new PipeNetwork.StuckCargo[3];
        h.assertTrue(network.stuckCargo(neighbor, other) == 0 && other[0].stack().is(Items.COAL)
            && other[1].fluid().getAmount() == 250 && other[2] == null && !network.canTake(pos, other[0])
            && network.fillContainer(level, neighbor, row[0], bucket).isEmpty(),
            "Neither display nor extraction can pool cargo across connected nodes");
        h.assertTrue(network.fillContainer(level, pos, row[2], bucket).isEmpty()
            && network.fillContainer(level, pos, row[0], new ItemStack(Items.COAL)).isEmpty()
            && network.shipmentCount() == 9, "Rejected containers and insufficient fluid leave shipments untouched");
        h.assertTrue(network.fillContainer(level, pos, row[0], bucket).is(Items.WATER_BUCKET)
            && network.shipmentCount() == 5 && network.fillContainer(level, pos, row[0], bucket).isEmpty(),
            "A bucket consumes four fields exactly once");
        network.stuckCargo(pos, row);
        h.assertTrue(row[0].stack().is(Items.COAL) && row[1].fluid().getFluid() == Fluids.LAVA
            && row[2].fluid().getAmount() == 250, "The leftover water, lava and item are preserved");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void stuckSlotsAreTakeOnlyAndRejectStalePickups(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(PIPE).defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos.west());
        barrel.setItem(0, new ItemStack(Items.IRON_INGOT, 16));
        var source = collar.configuration(Direction.WEST);
        var target = collar.configuration(Direction.EAST);
        source.slots().insertItem(0, module(TransferModules.ITEM_PUSHER), false);
        for (var face : RelativeFace.values()) source.group(0).sides().set(face, IoMode.OUTPUT);
        var network = PipeNetwork.in(level);
        // Passive Both accepts a push, but does not request the stranded stacks on the next pulse.
        for (int i = 0; i < 4; i++) {
            for (var face : RelativeFace.values()) target.group(0).sides().set(face, IoMode.BOTH);
            network.offer(pos);
            network.dispatch(level);
            for (var face : RelativeFace.values()) target.group(0).sides().set(face, IoMode.DISABLED);
            network.advance(level);
        }
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(pos.getX(), pos.getY(), pos.getZ());
        var viewer = h.makeMockPlayer(GameType.SURVIVAL);
        viewer.setPos(pos.getX(), pos.getY(), pos.getZ());
        var menu = new CollarMenu(1, player.getInventory(), collar, Direction.WEST, collar.endpoints(player), 1L);
        var other = new CollarMenu(2, viewer.getInventory(), collar, Direction.EAST, collar.endpoints(viewer), 2L);
        var first = menu.stuckSlot(0);
        h.assertTrue(menu.moreStuck() == 1 && menu.stuckSlot(2).hasItem() && !first.mayPlace(new ItemStack(Items.COAL)),
            "Three slots show the oldest stacks and one more is waiting");
        menu.clicked(first.index, 1, ClickType.PICKUP, player);
        h.assertTrue(menu.getCarried().getCount() == 2 && first.getItem().getCount() == 2, "Half a stack stays stranded");
        other.clicked(other.stuckSlot(0).index, 0, ClickType.PICKUP, viewer);
        h.assertTrue(other.getCarried().isEmpty(), "A stale viewer cannot take the original stack");
        menu.clicked(first.index, 0, ClickType.PICKUP, player);
        h.assertTrue(menu.getCarried().getCount() == 4 && menu.moreStuck() == 0 && menu.stuckSlot(2).hasItem(),
            "Taking the remainder reveals the overflow stack");
        menu.setCarried(ItemStack.EMPTY);
        for (int i = 0; i < 3; i++) menu.quickMoveStack(player, first.index);
        h.assertTrue(player.getInventory().countItem(Items.IRON_INGOT) == 12 && !first.hasItem(),
            "Shift-click recovers the remaining three stacks exactly once");
        menu.setCarried(new ItemStack(Items.COAL));
        menu.clicked(first.index, 0, ClickType.PICKUP, player);
        h.assertTrue(menu.getCarried().is(Items.COAL) && !first.hasItem(), "An empty recovery slot rejects deposits");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void fieldsCrossCollarsAndTurnsWithoutGaps(GameTestHelper h) {
        var pipe = new BlockPos(3, 2, 3);
        var center = Vec3.atCenterOf(pipe);
        var item = new ItemStack(Items.IRON_INGOT);
        var first = new PipeMotion(1, pipe.west(), pipe, pipe.above(), item, FluidStack.EMPTY, false, 20);
        var last = new PipeMotion(1, pipe, pipe.above(), pipe.above().south(), item, FluidStack.EMPTY, true, 20);
        h.assertTrue(first.position(0).equals(center.add(-.5, 0, 0)) && first.position(10).equals(center)
            && first.position(20).equals(last.position(0)) && last.position(20).equals(center.add(0, 1, .5)),
            "Fields cross the source face, pipe centers and destination face without cutting corners");
        var playback = PipeMotion.Playback.receive(null, first, 0);
        var early = PipeMotion.Playback.receive(playback, last, 18);
        h.assertTrue(early.position(-2).equals(first.position(18)) && early.position(0).equals(last.position(0)),
            "An early packet finishes the previous segment before turning");
        var late = PipeMotion.Playback.receive(playback, last, 23);
        h.assertTrue(!playback.expired(23) && playback.position(23).equals(late.position(0))
            && playback.expired(25) && late.expired(20), "A delayed handoff holds the join but delivery leaves no ghost");
        var single = new PipeMotion(2, pipe.below(), pipe, pipe.east(), item, FluidStack.EMPTY, true, 20);
        h.assertTrue(single.position(0).equals(center.add(0, -.5, 0))
            && single.position(20).equals(center.add(.5, 0, 0)), "A single pipe crosses both collars");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void pushReservesSpaceAndRescuesInterruptedCargoFirst(GameTestHelper h) {
        var level = h.getLevel();
        var a = h.absolutePos(new BlockPos(2, 2, 2));
        var b = a.east(2);
        var pipe = BuiltInRegistries.BLOCK.get(PIPE);
        for (var pos : List.of(a, a.east(), b))
            level.setBlockAndUpdate(pos, Block.updateFromNeighbourShapes(pipe.defaultBlockState(), level, pos));
        level.setBlockAndUpdate(a.west(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(b.east(), Blocks.BARREL.defaultBlockState());
        var from = (BarrelBlockEntity) level.getBlockEntity(a.west());
        var to = (BarrelBlockEntity) level.getBlockEntity(b.east());
        from.setItem(0, new ItemStack(Items.IRON_INGOT, 24));
        var source = ((CollarEntity) level.getBlockEntity(a)).configuration(Direction.WEST);
        var target = ((CollarEntity) level.getBlockEntity(b)).configuration(Direction.EAST);
        for (var face : RelativeFace.values()) {
            source.group(0).sides().set(face, IoMode.OUTPUT);
            target.group(0).sides().set(face, IoMode.INPUT);
        }
        h.assertTrue(source.slots().insertItem(0, module(TransferModules.ITEM_PUSHER), false).isEmpty(), "Install item pusher");
        var network = new PipeNetwork();
        network.offer(a);
        network.offer(b);
        network.dispatch(level);
        h.assertTrue(from.getItem(0).getCount() == 20 && to.isEmpty() && network.shipmentCount() == 1,
            "One reserved batch is in flight");
        var middle = a.east();
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(middle.getX(), middle.getY(), middle.getZ());
        var host = CollarEntity.menuHost(level, middle);
        var menu = new CollarMenu(1, player.getInventory(), host, Direction.UP, host.endpoints(player), 1L);
        h.assertTrue(menu.setLink(player, Direction.EAST, false) && menu.linked(Direction.WEST)
            && !LogisticsPipeBlock.linked(level, b, Direction.WEST) && !menu.setLink(player, Direction.EAST, false),
            "Disconnecting from a transit node closes both ends once and keeps the other branch");
        network.disconnected(level, middle, b);
        var row = new PipeNetwork.StuckCargo[3];
        network.stuckCargo(a, row);
        h.assertTrue(row[0] != null && row[0].stack().getCount() == 4, "Cutting a later edge stops cargo where it is");
        level.setBlockAndUpdate(b.above(), Blocks.BARREL.defaultBlockState());
        network.offer(a);
        network.offer(b);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(!menu.linked(Direction.EAST) && network.canTake(a, row[0]) && from.getItem(0).getCount() == 20,
            "A neighbor update does not reopen the link or let a shipment cross");
        h.assertTrue(LogisticsPipeBlock.setLink(level, b, Direction.WEST, true) && menu.linked(Direction.EAST),
            "Either end can restore the link");
        level.setBlockAndUpdate(b.above(), Blocks.AIR.defaultBlockState());
        network.offer(a);
        network.offer(b);
        network.dispatch(level);
        h.assertTrue(!network.canTake(a, row[0]), "Reconnection makes stuck cargo available for routing again");
        level.setBlockAndUpdate(a.east(), Blocks.AIR.defaultBlockState());
        network.broken(level, a.east());
        network = PipeNetwork.load(network.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        network.offer(a);
        network.offer(b);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(network.shipmentCount() == 1 && from.getItem(0).getCount() == 20 && to.isEmpty(),
            "Disconnected cargo stays in the surviving pipe");
        level.setBlockAndUpdate(a.east(), Block.updateFromNeighbourShapes(pipe.defaultBlockState(), level, a.east()));
        network.offer(a);
        network.offer(b);
        network.dispatch(level);
        network.advance(level);
        network.advance(level);
        network.advance(level);
        h.assertTrue(network.shipmentCount() == 0 && from.getItem(0).getCount() == 20 && to.getItem(0).getCount() == 4,
            "The restored route takes stuck cargo first");

        // Leave six spaces for two fields on the three-pipe route.
        to.setItem(0, new ItemStack(Items.IRON_INGOT, 58));
        for (int i = 1; i < to.getContainerSize(); i++) to.setItem(i, new ItemStack(Items.STONE, 64));
        network.offer(a);
        network.offer(b);
        network.dispatch(level);
        network.advance(level);
        network.offer(a);
        network.offer(b);
        network.dispatch(level);
        h.assertTrue(TransferModules.INTERVAL == 20 && TransferModules.STEP == 20
            && network.shipmentCount() == 2 && to.countItem(Items.IRON_INGOT) == 58
            && from.countItem(Items.IRON_INGOT) == 14,
            "After one second four items have crossed one pipe and only two more can be sent");
        network.advance(level);
        h.assertTrue(to.countItem(Items.IRON_INGOT) == 58, "The final collar still has to be traversed");
        network.advance(level);
        h.assertTrue(to.countItem(Items.IRON_INGOT) == 62, "The first field arrives after three steps");
        network.advance(level);
        h.assertTrue(to.countItem(Items.IRON_INGOT) == 64 && network.shipmentCount() == 0,
            "The second field delivers the reserved remainder one second later");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void inputModulePullsIntoOnlyTheSelectedMachineGroup(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(PIPE).defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), OmnivorousGenerator.BLOCK.get().defaultBlockState());
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos.west());
        barrel.setItem(0, new ItemStack(Items.COAL, 16));
        var machine = ((CollarEntity) level.getBlockEntity(pos)).configuration(Direction.EAST);
        var slots = machine.slots();
        int output = AutomationInventory.addonSlot(1, 0);
        h.assertTrue(!slots.isItemValid(0, module(TransferModules.ITEM_PUSHER))
            && slots.insertItem(0, module(TransferModules.ITEM_PULLER), false).isEmpty()
            && slots.isItemValid(output, module(TransferModules.ITEM_PUSHER))
            && !slots.isItemValid(output, module(TransferModules.ITEM_PULLER))
            && !slots.isItemValid(output, module(TransferModules.FLUID_PUSHER)), "Item groups enforce direction and type");
        int catalyst = AutomationInventory.addonSlot(machine.index("catalyst"), 0);
        int byproduct = AutomationInventory.addonSlot(machine.index("byproduct"), 0);
        h.assertTrue(slots.isItemValid(catalyst, module(TransferModules.FLUID_PULLER))
            && !slots.isItemValid(catalyst, module(TransferModules.FLUID_PUSHER))
            && slots.isItemValid(byproduct, module(TransferModules.FLUID_PUSHER))
            && !slots.isItemValid(byproduct, module(TransferModules.FLUID_PULLER)), "Fluid groups enforce direction");
        var network = new PipeNetwork();
        network.offer(pos);
        network.dispatch(level);
        network.advance(level);
        var fuel = (net.neoforged.neoforge.items.IItemHandler) machine.group(0).port(Direction.WEST);
        h.assertTrue(fuel.getStackInSlot(0).getCount() == 4 && barrel.getItem(0).getCount() == 12,
            "An input module pulls from a passive barrel");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void fluidSimulationAndChangedCapacityConserveEveryMillibucket(GameTestHelper h) {
        var level = h.getLevel();
        var from = new FluidTank(1000);
        var to = new FluidTank(420);
        from.fill(new FluidStack(Fluids.WATER, 1000), IFluidHandler.FluidAction.EXECUTE);
        var group = new ResourceGroup<>("water", Component.literal("Water"), 0, ResourceType.FLUIDS,
            IoMode.BOTH, List.of(0), List.of(), new SideConfig(IoMode.BOTH));
        var source = new PipePort(new PipePort.Address(BlockPos.ZERO, Direction.EAST, "water"),
            group, from, 0, null, null);
        var target = new PipePort(new PipePort.Address(BlockPos.ZERO, Direction.WEST, "water"),
            group, to, 0, null, null);
        var first = PipeCargo.extract(level, source, target, null);
        h.assertTrue(first != null && first.fluid().getAmount() == 250, "A basic field carries 250 mB");
        var pending = new PipeCargo.Pending();
        pending.add(first);
        var cargo = PipeCargo.extract(level, source, target, pending);
        first.deliver(level, target);
        h.assertTrue(cargo != null && cargo.fluid().getAmount() == 170 && from.getFluidAmount() == 580,
            "Extraction is bounded by simulated destination capacity");
        to.fill(new FluidStack(Fluids.WATER, 70), IFluidHandler.FluidAction.EXECUTE);
        cargo = PipeCargo.load(cargo.save(level.registryAccess()), level.registryAccess());
        cargo.deliver(level, target);
        h.assertTrue(to.getFluidAmount() == 420 && cargo.fluid().getAmount() == 70
            && PipeCargo.extract(level, source, target, null) == null && from.getFluidAmount() == 580,
            "A partial arrival preserves the remainder and a full tank prevents extraction");
        h.succeed();
    }
}
