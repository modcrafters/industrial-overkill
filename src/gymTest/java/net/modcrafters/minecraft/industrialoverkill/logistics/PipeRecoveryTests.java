package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.common.item.BasicTransferModules;

import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.AutomationTransfers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.modcrafters.minecraft.industrialoverkill.test.TestGas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;

@GameTestHolder("industrial_overkill_pipe_recovery")
@PrefixGameTestTemplate(false)
public final class PipeRecoveryTests {
    private static final Block PIPE = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));

    private static void place(ServerLevel level, BlockPos pos) {
        level.setBlockAndUpdate(pos, Block.updateFromNeighbourShapes(PIPE.defaultBlockState(), level, pos));
    }

    @GameTest(template = "gym_empty")
    public static void matchingChannelsResumeTransfersBetweenMixedChests(GameTestHelper h) {
        var level = h.getLevel();
        var left = h.absolutePos(new BlockPos(2, 2, 3));
        var right = left.east(2);
        for (var pos : java.util.List.of(left, left.east(), right)) {
            place(level, pos);
            var collar = (CollarEntity) level.getBlockEntity(pos);
            collar.upgrade(EnergyTier.BASIC);
            collar.powered(true);
        }
        level.setBlockAndUpdate(left.west(), Blocks.CHEST.defaultBlockState());
        level.setBlockAndUpdate(right.east(), Blocks.CHEST.defaultBlockState());
        var from = (ChestBlockEntity) level.getBlockEntity(left.west());
        var to = (ChestBlockEntity) level.getBlockEntity(right.east());
        from.setItem(0, new ItemStack(Items.COAL, 4));
        to.setItem(0, new ItemStack(Items.IRON_INGOT, 4));
        var source = ((CollarEntity) level.getBlockEntity(left)).configuration(Direction.WEST);
        var target = ((CollarEntity) level.getBlockEntity(right)).configuration(Direction.EAST);
        for (var inventory : java.util.List.of(source, target)) {
            var push = new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.ITEM_PUSHER.type()));
            var pull = new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.ITEM_PULLER.type()));
            inventory.slots().setStackInSlot(0, push);
            inventory.slots().setStackInSlot(1, pull);
            inventory.slots().setStackInSlot(4, PipeTransferTests.colour(h, inventory == source ? DyeColor.GREEN : DyeColor.BLUE, ItemStack.EMPTY));
            inventory.slots().setStackInSlot(5, PipeTransferTests.colour(h, inventory == source ? DyeColor.RED : DyeColor.YELLOW, ItemStack.EMPTY));
        }
        var network = new PipeNetwork();
        network.offer(left);
        network.offer(right);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 0, "Mismatched modules cannot use a passive route");
        h.assertTrue(target.editAddon(0, 5, target.generation(0, 1), target.revision(0, 1),
            "channel", DyeColor.GREEN.getId(), "", ItemStack.EMPTY, level.registryAccess()), "Match the receiving puller to the green pusher");
        network.offer(left);
        network.offer(right);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 1, "Matching modules launch on default Both faces");
        for (int i = 0; i < 3; i++) network.advance(level);
        network.offer(left);
        network.offer(right);
        network.dispatch(level);
        h.assertTrue(from.isEmpty() && to.countItem(Items.COAL) == 4 && to.countItem(Items.IRON_INGOT) == 4
            && network.shipmentCount() == 0, "Only the matched direction transfers across the upgraded pipes");
        h.succeed();
    }

    private static String input(ServerLevel level, BlockPos end) {
        level.setBlockAndUpdate(end.east(), Blocks.BARREL.defaultBlockState());
        var group = ((CollarEntity) level.getBlockEntity(end)).configuration(Direction.EAST).group(0);
        for (var side : RelativeFace.values()) group.sides().set(side, IoMode.INPUT);
        return group.id();
    }

    private static CompoundTag shipment(ServerLevel level, PipeCargo<?, ?> cargo, String group, BlockPos... path) {
        var tag = cargo.save(level.registryAccess());
        tag.putLongArray("path", Arrays.stream(path).mapToLong(BlockPos::asLong).toArray());
        if (group != null) {
            tag.putString("side", "east");
            tag.putString("group", group);
        }
        return tag;
    }

    private static PipeNetwork network(ServerLevel level, CompoundTag... shipments) {
        var data = new CompoundTag();
        var list = new ListTag();
        list.addAll(Arrays.asList(shipments));
        data.put("shipments", list);
        return PipeNetwork.load(data, level.registryAccess());
    }

    @GameTest(template = "gym_empty")
    public static void machinePullerWaitsForArrival(GameTestHelper h) {
        PipeTransferTests.inputModulePullsIntoOnlyTheSelectedMachineGroup(h);
    }

    @GameTest(template = "gym_empty")
    public static void externalInsertionReservesWithoutExtractingTwice(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        place(level, pos);
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var source = collar.configuration(Direction.WEST);
        var target = collar.configuration(Direction.EAST);
        var handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.WEST);
        var stack = new ItemStack(Items.COAL, 8);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos.east());
        for (int i = 0; i < barrel.getContainerSize(); i++) barrel.setItem(i, new ItemStack(Items.STONE, 64));
        barrel.setItem(0, new ItemStack(Items.COAL, 61));
        h.assertTrue(handler.insertItem(0, stack, true).getCount() == 5
            && handler.insertItem(0, stack, true).getCount() == 5, "Default black simulation is repeatable");
        var green = PipeTransferTests.colour(h, DyeColor.GREEN, ItemStack.EMPTY);
        source.slots().setStackInSlot(0, green);
        h.assertTrue(handler.insertItem(0, stack, false).getCount() == 8, "A coloured connector cannot use black");
        target.slots().setStackInSlot(0, PipeTransferTests.colour(h, DyeColor.GREEN, new ItemStack(Items.COAL)));
        h.assertTrue(handler.insertItem(0, stack, false).getCount() == 5
            && handler.insertItem(0, stack, false).getCount() == 8 && stack.getCount() == 8
            && barrel.countItem(Items.COAL) == 61, "Only three in-flight items fit, and the caller owns its input");
        PipeNetwork.in(level).advance(level);
        h.assertTrue(barrel.countItem(Items.COAL) == 64, "Only the executed batch arrives");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void unfilteredMachineColumnYieldsOnlyWhileGreenHasSpace(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        place(level, pos);
        level.setBlockAndUpdate(pos.west(), OmnivorousGenerator.BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.north(), Blocks.BARREL.defaultBlockState());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var machine = collar.configuration(Direction.WEST);
        int group = machine.index("containers");
        var coal = new ItemStack(Items.COAL, 4);
        var green = PipeTransferTests.colour(h, DyeColor.GREEN, coal);
        var pusher = new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.ITEM_PUSHER.type()));
        machine.slots().setStackInSlot(AutomationInventory.addonSlot(group, 0), pusher);
        machine.slots().setStackInSlot(AutomationInventory.addonSlot(group, 1), pusher.copy());
        machine.slots().setStackInSlot(AutomationInventory.filterSlot(group, 1), green);
        collar.configuration(Direction.EAST).slots().setStackInSlot(0, green.copy());
        var endpoint = (zone.moddev.mc.lib.api.automation.AutomationTransfers.Endpoint)
            level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.WEST);
        var normal = (net.neoforged.neoforge.items.IItemHandler) endpoint.view(machine, group, 0, false);
        var specific = (net.neoforged.neoforge.items.IItemHandler) endpoint.view(machine, group, 1, false);
        h.assertTrue(normal.insertItem(0, coal, true).getCount() == 4 && specific.insertItem(0, coal, true).isEmpty()
            && normal.insertItem(0, new ItemStack(Items.DIRT), true).isEmpty(),
            "Black yields only for matching cargo, regardless of column tick order");
        var primary = (BarrelBlockEntity) level.getBlockEntity(pos.east());
        for (int i = 0; i < primary.getContainerSize(); i++) primary.setItem(i, new ItemStack(Items.STONE, 64));
        h.assertTrue(normal.insertItem(0, coal, true).isEmpty() && specific.insertItem(0, coal, true).getCount() == 4,
            "A full green destination leaves the black route available");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void externalFluidHandlerHonoursSimulation(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        place(level, pos);
        for (var end : java.util.List.of(pos.west(), pos.east()))
            level.setBlockAndUpdate(end, OmnivorousGenerator.BLOCK.get().defaultBlockState());
        var source = (GeneratorEntity) level.getBlockEntity(pos.west());
        var target = (GeneratorEntity) level.getBlockEntity(pos.east());
        var handler = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.WEST);
        var inventory = source.screenAutomation();
        int group = inventory.index("byproduct");
        inventory.slots().setStackInSlot(AutomationInventory.addonSlot(group, 0),
            new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.FLUID_PUSHER.type())));
        h.assertTrue(inventory.accepts(AutomationInventory.filterSlot(group, 0),
            PipeTransferTests.colour(h, DyeColor.BLUE, ItemStack.EMPTY)),
            "The colour-only attachment also works on a fluid module");
        var fluid = new FluidStack(Fluids.WATER, 250);
        var tank = target.screenFluids().tank(0);
        var allowed = target.screenAutomation().group(target.screenAutomation().index("catalyst")).port(Direction.WEST);
        int expected = ((IFluidHandler) allowed).fill(fluid, IFluidHandler.FluidAction.SIMULATE);
        h.assertTrue(expected == 250 && handler.fill(fluid, IFluidHandler.FluidAction.SIMULATE) == expected
            && handler.fill(fluid, IFluidHandler.FluidAction.EXECUTE) == expected
            && tank.getFluidAmount() == 0 && source.screenFluids().tank(1).getFluidAmount() == 0,
            "Simulation and commit respect the receiving machine's fluid rules");
        PipeNetwork.in(level).advance(level);
        h.assertTrue(tank.getFluidAmount() == expected, "Only committed fluid reaches the target");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void machinePusherHasOneBudgetAcrossChestAndPipe(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        place(level, pos);
        level.setBlockAndUpdate(pos.west(), OmnivorousGenerator.BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(pos.west(2), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var machine = (GeneratorEntity) level.getBlockEntity(pos.west());
        var inventory = machine.screenAutomation();
        machine.screenItems().setStackInSlot(1, new ItemStack(Items.COAL, 32));
        inventory.slots().setStackInSlot(AutomationInventory.addonSlot(inventory.index("containers"), 0),
            new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.ITEM_PUSHER.type())));
        var network = new PipeNetwork();
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 0 && machine.screenItems().getStackInSlot(1).getCount() == 32,
            "A collar cannot execute an adjacent machine's pusher");
        h.runAfterDelay(20, () -> {
            h.assertTrue(machine.screenItems().getStackInSlot(1).getCount() == 28,
                "One scheduled batch across direct and pipe faces");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty")
    public static void oppositeMachinePushersNeedAnExplicitDirection(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var left = new TestGas.Machine(pos.west());
        var right = new TestGas.Machine(pos.east());
        right.tank.units = 0;
        for (var machine : java.util.List.of(left, right)) {
            level.setBlockAndUpdate(machine.getBlockPos(), Blocks.BARREL.defaultBlockState());
            level.setBlockEntity(machine);
            machine.screenAutomation().slots().setStackInSlot(0, new ItemStack(Items.PRISMARINE_SHARD));
        }
        place(level, pos);
        var network = PipeNetwork.in(level);
        AutomationTransfers.tick(left.screenAutomation(), null);
        network.advance(level);
        h.assertTrue(left.tank.units == 40 && right.tank.units == 0,
            "Two unfiltered pushers on Both faces must not start a transfer loop");

        right.screenAutomation().slots().setStackInSlot(0, new ItemStack(Items.PRISMARINE_CRYSTALS));
        AutomationTransfers.tick(left.screenAutomation(), null);
        network.advance(level);
        AutomationTransfers.tick(right.screenAutomation(), null);
        h.assertTrue(left.tank.units == 25 && right.tank.units == 15,
            "An explicit receiving puller allows one batch through the same cached handler");

        right.screenAutomation().slots().setStackInSlot(0, new ItemStack(Items.PRISMARINE_SHARD));
        right.screenAutomation().slots().setStackInSlot(1, PipeTransferTests.colour(h, DyeColor.GREEN, ItemStack.EMPTY));
        AutomationTransfers.tick(left.screenAutomation(), null);
        network.advance(level);
        AutomationTransfers.tick(right.screenAutomation(), null);
        h.assertTrue(left.tank.units == 10 && right.tank.units == 30,
            "A green output cannot send gas back to a passive black input");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void customMachineModulesUseThePipeHandler(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var machine = new TestGas.Machine(pos.west());
        var tank = new TestGas.Tank(0, 80);
        TestGas.TANKS.put(pos.east(), tank);
        try {
            level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
            level.setBlockEntity(machine);
            level.setBlockAndUpdate(pos.east(), Blocks.LAPIS_BLOCK.defaultBlockState());
            place(level, pos);
            var inventory = machine.screenAutomation();
            var network = PipeNetwork.in(level);
            inventory.slots().setStackInSlot(0, new ItemStack(Items.PRISMARINE_SHARD));
            AutomationTransfers.tick(inventory, null);
            h.assertTrue(machine.tank.units == 25 && tank.units == 0, "One machine batch enters the pipe");
            network.advance(level);
            h.assertTrue(tank.units == 15, "Custom machine pusher supplies a passive tank");

            inventory.slots().setStackInSlot(0, new ItemStack(Items.PRISMARINE_CRYSTALS));
            AutomationTransfers.tick(inventory, null);
            network.advance(level);
            h.assertTrue(tank.units == 0 && machine.tank.units == 25, "Gas waits at the requesting machine");
            AutomationTransfers.tick(inventory, null);
            h.assertTrue(machine.tank.units == 40, "The machine scheduler collects the gas through its scoped handler");
        } finally {
            TestGas.TANKS.remove(pos.east());
        }
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void thirdPartyCargoReservesPersistsAndRecovers(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var source = new TestGas.Tank(80, 80);
        var target = new TestGas.Tank(0, 50);
        TestGas.TANKS.put(pos.west(), source);
        TestGas.TANKS.put(pos.east(), target);
        try {
            place(level, pos);
            level.setBlockAndUpdate(pos.west(), Blocks.LAPIS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(pos.east(), Blocks.LAPIS_BLOCK.defaultBlockState());
            var inventory = ((CollarEntity) level.getBlockEntity(pos)).configuration(Direction.WEST);
            h.assertTrue(inventory.group(0).type() == TestGas.GAS
                && inventory.slots().insertItem(0, new ItemStack(Items.GHAST_TEAR), false).isEmpty(),
                "A custom sided handler discovers its own collar group and pusher");
            var network = new PipeNetwork();
            network.offer(pos);
            network.dispatch(level);
            h.assertTrue(source.units == 40 && target.units == 0, "One pusher batch is in flight");
            network.offer(pos);
            network.dispatch(level);
            h.assertTrue(source.units == 30 && target.units == 0, "Existing reservations leave ten units free");
            var saved = network.save(new CompoundTag(), level.registryAccess());
            var restored = PipeNetwork.load(saved, level.registryAccess());
            target.capacity = 43;
            restored.advance(level);
            var row = new PipeNetwork.StuckCargo[1];
            restored.stuckCargo(level, pos, row);
            h.assertTrue(target.units == 43 && restored.canTake(pos, row[0])
                && row[0].stack().get(DataComponents.CUSTOM_DATA).copyTag().getInt("units") == 7,
                "The exact undelivered remainder is available in one recovery container");
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
            try {
                PipeMotion.CODEC.encode(buffer, new PipeMotion(1, pos, pos, pos, row[0].snapshot().visual(),
                    DyeColor.GREEN, true, 20));
                var sample = PipeMotion.CODEC.decode(buffer).sample();
                h.assertTrue(sample.resource() == TestGas.PIPE && sample.value().equals(7) && !buffer.isReadable(),
                    "The third-party stream codec supplies the renderer sample");
            } finally {
                buffer.release();
            }
            restored.taken(level, pos, row[0], 0);
            h.assertTrue(restored.shipmentCount() == 0 && !restored.canTake(pos, row[0]), "No duplicate recovery");
        } finally {
            TestGas.TANKS.remove(pos.west());
            TestGas.TANKS.remove(pos.east());
        }
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void legacyAndMissingResourcesSurviveMigration(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var item = new CompoundTag();
        item.putLongArray("path", new long[]{pos.asLong()});
        item.put("item", new ItemStack(Items.IRON_INGOT, 4).save(level.registryAccess()));
        var fluid = new CompoundTag();
        fluid.putLongArray("path", new long[]{pos.asLong()});
        fluid.put("fluid", new FluidStack(Fluids.WATER, 250).save(level.registryAccess()));
        var missing = new CompoundTag();
        missing.putString("resource", "absent:gas");
        missing.putInt("payload", 17);
        missing.putLongArray("path", new long[]{pos.asLong()});
        var loaded = network(level, item, fluid, missing);
        var saved = loaded.save(new CompoundTag(), level.registryAccess());
        h.assertTrue(saved.getList("shipments", Tag.TAG_COMPOUND).contains(missing)
            && PipeNetwork.load(saved, level.registryAccess()).traffic(pos).equals(new PipeNetwork.Traffic(0, 4, 250, 0)),
            "Old stacks migrate and absent provider data survives unmodified");
        h.succeed();
    }

    private static PipeCargo<?, ?> iron() {
        return new PipeCargo<>(PipeResource.ITEMS, new ItemStack(Items.IRON_INGOT, 4));
    }

    private static int stuck(ServerLevel level, PipeNetwork network, BlockPos pos) {
        var row = new PipeNetwork.StuckCargo[3];
        network.stuckCargo(level, pos, row);
        return row[0] == null ? 0 : row[0].stack().getCount();
    }

    @GameTest(template = "gym_empty", timeoutTicks = 400)
    public static void unloadedShipmentPausesAndUnloadedDestinationStops(GameTestHelper h) {
        var level = h.getLevel();
        // Outside the test structure's forced area. Only temporary FULL tickets are acquired.
        var west = new BlockPos(16015, 180, 16008);
        var east = west.east();
        place(level, west);
        place(level, east);
        var group = input(level, east);
        var moving = network(level, shipment(level, iron(), group, east));
        var approaching = network(level, shipment(level, iron(), group, west, east));
        var before = moving.save(new CompoundTag(), level.registryAccess());
        h.succeedWhen(() -> {
            h.assertTrue(!level.hasChunkAt(east) && level.getChunkSource().getChunkNow(east.getX() >> 4, east.getZ() >> 4) == null,
                "Waiting for remote chunk to unload");
            level.getChunk(west);
            h.assertTrue(!level.hasChunkAt(east), "Only the origin should be loaded");
            moving.advance(level);
            approaching.advance(level);
            h.assertTrue(!level.hasChunkAt(east) && before.equals(moving.save(new CompoundTag(), level.registryAccess())),
                "Paused shipment changed or forced its chunk to load");
            h.assertTrue(stuck(level, approaching, west) == 4, "Unavailable destination must leave all four at the origin");
            level.getChunk(east);
            moving.advance(level);
            approaching.offer(east);
            approaching.dispatch(level);
            approaching.advance(level);
            approaching.advance(level);
            var barrel = (BarrelBlockEntity) level.getBlockEntity(east.east());
            h.assertTrue(barrel.countItem(Items.IRON_INGOT) == 8 && moving.shipmentCount() + approaching.shipmentCount() == 0,
                "Both packages must arrive exactly once after reload");
            barrel.clearContent();
            for (int i = 2; i >= 0; i--) level.removeBlock(west.east(i), false);
        });
    }

    @GameTest(template = "gym_empty")
    public static void stuckItemsAndFluidsSurviveStorageRestart(GameTestHelper h) throws IOException {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        place(level, pos);
        var water = shipment(level, new PipeCargo<>(PipeResource.FLUIDS, new FluidStack(Fluids.WATER, 250)), null, pos);
        var network = network(level, shipment(level, iron(), null, pos), water, water.copy(), water.copy(), water.copy());
        Path dir = Files.createTempDirectory("pipe-recovery-");
        try {
            var storage = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), level.registryAccess());
            storage.set("pipes", network);
            network.setDirty();
            storage.save();
            IOUtilities.waitUntilIOWorkerComplete();
            var fresh = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), level.registryAccess());
            var restored = fresh.get(new SavedData.Factory<>(PipeNetwork::new, PipeNetwork::load), "pipes");
            h.assertTrue(restored != null && restored.shipmentCount() == 5, "Missing packages on disk");
            h.assertTrue(restored.traffic(pos).equals(new PipeNetwork.Traffic(0, 4, 1000, 0))
                && restored.traffic(pos.east()).equals(new PipeNetwork.Traffic(0, 0, 0, 0)), "HUD totals must be node-local");
            var row = new PipeNetwork.StuckCargo[3];
            restored.stuckCargo(level, pos, row);
            h.assertTrue(row[0].stack().is(Items.IRON_INGOT) && row[0].stack().getCount() == 4
                && row[1].fluid().getAmount() == 1000, "Wrong recovery contents after restart");
            restored.taken(level, pos, row[0], 0);
            var bucket = new ItemStack(Items.BUCKET);
            h.assertTrue(restored.fillContainer(level, pos, row[1], bucket).is(Items.WATER_BUCKET)
                && restored.fillContainer(level, pos, row[1], bucket).isEmpty() && !restored.canTake(pos, row[0])
                && restored.shipmentCount() == 0 && restored.isDirty(), "Recovery must be durable and single-use");
            fresh.save();
            IOUtilities.waitUntilIOWorkerComplete();
            var again = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), level.registryAccess());
            h.assertTrue(again.get(new SavedData.Factory<>(PipeNetwork::new, PipeNetwork::load), "pipes").shipmentCount() == 0,
                "Recovered packages reappeared after a second restart");
        } finally {
            IOUtilities.waitUntilIOWorkerComplete();
            Files.deleteIfExists(dir.resolve("pipes.dat"));
            Files.deleteIfExists(dir);
        }
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void rerouteKeepsWholePackageUntilPartialDelivery(GameTestHelper h) {
        var level = h.getLevel();
        var start = h.absolutePos(new BlockPos(2, 2, 2));
        var end = start.east();
        place(level, start);
        place(level, end);
        input(level, end);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(end.east());
        for (int i = 0; i < barrel.getContainerSize(); i++) barrel.setItem(i, new ItemStack(Items.STONE, 64));
        barrel.setItem(0, new ItemStack(Items.IRON_INGOT, 63));
        var network = network(level, shipment(level, iron(), null, start));
        network.offer(end);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(stuck(level, network, start) == 0 && network.shipmentCount() == 1
            && network.traffic(end).moving() == 1, "Package split during rerouting");
        network.advance(level);
        h.assertTrue(barrel.countItem(Items.IRON_INGOT) == 64 && stuck(level, network, end) == 3
            && network.shipmentCount() == 1, "Three ingots should wait together at the destination");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void breakingOccupiedPipeDropsOnlyLocalPackage(GameTestHelper h) {
        var level = h.getLevel();
        var start = h.absolutePos(new BlockPos(2, 2, 2));
        var middle = start.east();
        var end = middle.east();
        place(level, start);
        place(level, middle);
        place(level, end);
        input(level, end);
        level.setBlockAndUpdate(start.west(), Blocks.BARREL.defaultBlockState());
        var source = (BarrelBlockEntity) level.getBlockEntity(start.west());
        source.setItem(0, new ItemStack(Items.IRON_INGOT, 8));
        var config = ((CollarEntity) level.getBlockEntity(start)).configuration(Direction.WEST);
        for (var side : RelativeFace.values()) config.group(0).sides().set(side, IoMode.OUTPUT);
        config.slots().insertItem(0, new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.ITEM_PUSHER.type())), false);
        var network = PipeNetwork.in(level);
        for (int i = 0; i < 2; i++) {
            network.offer(start);
            network.offer(end);
            network.dispatch(level);
            if (i == 0) network.advance(level);
        }
        level.destroyBlock(middle, true);
        int dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(middle).inflate(.5)).stream()
            .map(ItemEntity::getItem).filter(s -> s.is(Items.IRON_INGOT)).mapToInt(ItemStack::getCount).sum();
        h.assertTrue(source.isEmpty() && dropped == 4 && stuck(level, network, start) == 4, "Local drop and approaching package");
        place(level, middle);
        network.offer(end);
        network.dispatch(level);
        for (int i = 0; i < 4; i++) network.advance(level);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(end.east());
        h.assertTrue(barrel.countItem(Items.IRON_INGOT) == 4 && stuck(level, network, start) == 0, "Only the upstream batch resumes");
        h.succeed();
    }
}
