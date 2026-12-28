package net.modcrafters.minecraft.industrialoverkill.test;

import static net.modcrafters.minecraft.industrialoverkill.test.AnimalGymTests.require;

import java.util.Deque;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.modcrafters.minecraft.industrialoverkill.arborist.ArboristModeButton;
import net.modcrafters.minecraft.industrialoverkill.arborist.ArboristProcessor;
import net.modcrafters.minecraft.industrialoverkill.arborist.BirdRoute;
import net.modcrafters.minecraft.industrialoverkill.arborist.SapReserves;
import net.modcrafters.minecraft.industrialoverkill.arborist.SapStage;
import net.modcrafters.minecraft.industrialoverkill.arborist.TreeTapBlock;
import net.modcrafters.minecraft.industrialoverkill.arborist.TreeTapEntity;
import net.modcrafters.minecraft.industrialoverkill.arborist.WoodpeckerFlight;
import net.modcrafters.minecraft.industrialoverkill.upgrade.MachineUpgrades;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmFluids;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.gui.ElementActions;
import zone.moddev.mc.lib.gui.runtime.MachineMenu;
import zone.moddev.mc.lib.gui.runtime.ScreenNetwork;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineVisualState;
import zone.moddev.mc.lib.machine.presentation.VisualCondition;
import zone.moddev.mc.lib.api.capabilities.ItemStorage;

@GameTestHolder("industrial_overkill_agri")
@EventBusSubscriber(modid = "industrial_overkill", bus = EventBusSubscriber.Bus.MOD)
@PrefixGameTestTemplate(false)
public final class ArboristTests {
    @GameTest(template = "gym_empty")
    public static void casingLightsTrackPoweredWork(GameTestHelper h) {
        var rig = place(h);
        var replica = (DefinedMachineEntity) rig.getType().create(rig.getBlockPos(), rig.getBlockState());
        var lights = rig.definition.modelParts().stream()
            .filter(part -> FarmSupplies.id("block/machine/agricultural_powered_sides").equals(part.model()))
            .findFirst().orElseThrow(() -> new AssertionError("Missing agricultural casing lights"));
        var registries = h.getLevel().registryAccess();
        var fronts = rig.definition.modelParts().stream()
            .filter(part -> part.overlay() != null && FarmSupplies.id("block/agricultural/arborist_rig/front").equals(part.overlay().texture()))
            .toList();
        require(fronts.size() == 2 && fronts.stream().filter(part -> part.overlay().emissive()).count() == 1,
            "The tree emblem has a normal and an emissive overlay");
        java.util.function.BooleanSupplier lit = () -> {
            replica.loadWithComponents(rig.getUpdateTag(registries), registries);
            var snapshot = replica.getModelData().get(MachineVisualState.VARIABLES);
            boolean powered = VisualCondition.compile(lights.when(), snapshot).test(snapshot);
            for (var front : fronts)
                require(VisualCondition.compile(front.when(), snapshot).test(snapshot) == (front.overlay().emissive() == powered),
                    "The visible tree emblem matches the casing lights");
            return powered;
        };
        rig.energy.setStored(100);
        require(!lit.getAsBoolean(), "A charged, idle rig has dark casing lights");
        rig.serverTick();
        require(lit.getAsBoolean(), "Starting a scan lights the casing on tracking clients");
        rig.energy.setStored(99);
        require(!lit.getAsBoolean(), "Dropping below the work cost switches off the lights");
        rig.energy.setStored(100);
        ArboristProcessor.from(rig).setPaused(true);
        require(!lit.getAsBoolean(), "Pausing switches off the lights even with enough FE");
        h.succeed();
    }

    @GameTest(template = "gym_empty", timeoutTicks = 4000)
    public static void hiveCareAlternatesAndFallsBackWhenOutputIsFull(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var hive = rig.getBlockPos().south(2);
        var full = Blocks.BEEHIVE.defaultBlockState().setValue(BeehiveBlock.HONEY_LEVEL, 5);
        level.setBlockAndUpdate(hive, full);
        var originalHive = level.getBlockEntity(hive);
        var tools = rig.items.inventory("tools");
        require(!tools.insertItem(3, new ItemStack(Items.STICK), false).isEmpty(), "Only glass bottles enter the hive bottle slot");
        tools.insertItem(3, new ItemStack(Items.GLASS_BOTTLE, 4), false);
        tools.insertItem(1, new ItemStack(Items.SHEARS), false);
        var output = rig.items.inventory("output");
        rig.energy.setStored(600);
        level.setBlockAndUpdate(hive.below(), Blocks.CAMPFIRE.defaultBlockState());
        h.runAtTickTime(160, () -> {
            require(rig.energy.stored() == 600 && level.getBlockState(hive) == full, "Hive Care defaults to Off");
            level.removeBlock(hive.below(), false);
            mode(h, rig, "hive_3");
        });
        h.runAtTickTime(700, () -> {
            require(rig.energy.stored() == 600 && level.getBlockState(hive) == full, "Both waits for smoke");
            level.setBlockAndUpdate(hive.below(), Blocks.CAMPFIRE.defaultBlockState());
        });
        int[] harvests = {0};
        h.onEachTick(() -> {
            if (level.getBlockState(hive).getValue(BeehiveBlock.HONEY_LEVEL) != 0) return;
            int turn = ++harvests[0];
            boolean bottle = turn == 1 || turn == 4 || turn == 6;
            var result = output.getStackInSlot(0);
            require(result.is(bottle ? Items.HONEY_BOTTLE : Items.HONEYCOMB)
                && result.getCount() == (turn == 3 ? 64 : bottle ? 1 : 3), "Correct product for harvest " + turn);
            require(level.getBlockEntity(hive) == originalHive && rig.energy.stored() == 600 - 100 * turn,
                "Keep the hive and charge once per harvest");
            for (int i = 0; i < output.getSlots(); i++) output.setStackInSlot(i, ItemStack.EMPTY);
            if (turn == 2) {
                // Bottles are preferred next, but only three comb can fit.
                output.setStackInSlot(0, new ItemStack(Items.HONEYCOMB, 61));
                for (int i = 1; i < output.getSlots(); i++) output.setStackInSlot(i, new ItemStack(Items.STONE, 64));
            }
            if (turn == 4) mode(h, rig, "hive_2");
            if (turn == 5) mode(h, rig, "hive_1");
            if (turn == 6) {
                require(tools.getStackInSlot(1).getDamageValue() == 3 && tools.getStackInSlot(3).getCount() == 1,
                    "Use one bottle or one shears durability per harvest");
                h.succeed();
            } else level.setBlockAndUpdate(hive, full);
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 500)
    public static void harvestsSmokedNestOnOverhangingBranch(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(3).east(3);
        growOak(level, root);
        var branch = root.above(2).east();
        level.setBlockAndUpdate(branch, Blocks.OAK_LOG.defaultBlockState());
        var nest = branch.east();
        level.setBlockAndUpdate(nest, Blocks.BEE_NEST.defaultBlockState().setValue(BeehiveBlock.HONEY_LEVEL, 5));
        level.setBlockAndUpdate(nest.below(2), Blocks.CAMPFIRE.defaultBlockState());
        rig.items.inventory("tools").insertItem(1, new ItemStack(Items.SHEARS), false);
        mode(h, rig, "hive_3");
        rig.energy.setStored(100);
        h.succeedWhen(() -> {
            var comb = rig.items.inventory("output").getStackInSlot(0);
            h.assertTrue(comb.is(Items.HONEYCOMB) && comb.getCount() == 3, "Both uses collecting shears when bottles are missing");
            require(level.getBlockState(nest).getValue(BeehiveBlock.HONEY_LEVEL) == 0 && rig.energy.stored() == 0,
                "Reach the branch nest outside the work area");
        });
    }

    @GameTest(template = "gym_empty")
    public static void preservesNineOldArboristOutputStacks(GameTestHelper h) {
        var rig = place(h);
        var registries = h.getLevel().registryAccess();
        var old = new ItemStorage(9);
        for (int i = 0; i < 9; i++) {
            old.slotId(i, "output/" + i);
            old.setStackInSlot(i, new ItemStack(Items.OAK_LOG, i + 1));
        }
        var tag = rig.items.serializeNBT(registries);
        tag.getCompound("Inventories").put("output", old.serializeNBT(registries));
        rig.items.deserializeNBT(registries, tag);
        var saplings = rig.items.inventory("saplings");
        require(rig.items.recoveryContents().isEmpty(), "All old stacks stay accessible");
        for (int i = 0; i < 9; i++) {
            var group = i < 6 ? rig.items.inventory("output") : saplings;
            require(group.extractItem(i < 6 ? i : i - 6, 64, false).getCount() == i + 1, "Recover old output " + i);
        }
        require(!saplings.insertItem(0, new ItemStack(Items.OAK_LOG), false).isEmpty(), "Restoring old output preserves the new filter");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void movesOldLeafShearsWhenOutputSpaceOpens(GameTestHelper h) {
        var rig = place(h);
        var regs = h.getLevel().registryAccess();
        var old = new ItemStack(Items.SHEARS);
        old.setDamageValue(9);
        var output = rig.items.inventory("output");
        for (int i = 0; i < output.getSlots(); i++) output.setStackInSlot(i, new ItemStack(Items.STONE, 64));
        var save = rig.saveWithoutMetadata(regs);
        var inventories = save.getCompound("items").getCompound("Inventories");
        inventories.remove("tools");
        var cutters = new ItemStorage(2);
        cutters.slotId(0, "axe/0").slotId(1, "leaf_shears/0");
        cutters.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        cutters.setStackInSlot(1, old);
        inventories.put("cutting_tools", cutters.serializeNBT(regs));
        var collectors = new ItemStorage(3);
        collectors.slotId(0, "containers/0").slotId(1, "fruit_shears/0").slotId(2, "bottles/0");
        collectors.setStackInSlot(0, new ItemStack(Items.BUCKET, 3));
        collectors.setStackInSlot(1, new ItemStack(Items.SHEARS));
        collectors.setStackInSlot(2, new ItemStack(Items.GLASS_BOTTLE, 8));
        inventories.put("collecting_tools", collectors.serializeNBT(regs));
        rig.loadWithComponents(save, regs);
        var tools = rig.items.inventory("tools");
        require(tools.getStackInSlot(0).is(Items.IRON_AXE) && tools.getStackInSlot(1).is(Items.SHEARS)
            && tools.getStackInSlot(2).getCount() == 3 && tools.getStackInSlot(3).getCount() == 8,
            "Reload both old tool groups into their four filtered slots");
        rig.serverTick();
        require(rig.items.inventory("tools").getStackInSlot(4).getDamageValue() == 9, "Retain spare shears while full");
        output.setStackInSlot(0, ItemStack.EMPTY);
        rig.serverTick();
        require(output.getStackInSlot(0).getDamageValue() == 9 && rig.items.inventory("tools").getStackInSlot(4).isEmpty()
            && rig.items.inventory("tools").getStackInSlot(1).is(Items.SHEARS), "Recover both pairs without power");
        var beforeHiveCare = new ItemStorage(2);
        beforeHiveCare.slotId(0, "containers/0").slotId(1, "fruit_shears/0");
        beforeHiveCare.setStackInSlot(0, new ItemStack(Items.BUCKET, 7));
        inventories.put("collecting_tools", beforeHiveCare.serializeNBT(regs));
        rig.loadWithComponents(save, regs);
        require(tools.getStackInSlot(2).getCount() == 7 && tools.getStackInSlot(3).isEmpty(),
            "Recover collectors from rigs built before the bottle slot existed");
        h.succeed();
    }

    @GameTest(template = "gym_empty", timeoutTicks = 400)
    public static void cutsOverhangingJungleAndCollectsDetachedCocoa(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(3).east(3);
        var branch = root.above(3).east();
        level.setBlockAndUpdate(root.below(), Blocks.DIRT.defaultBlockState());
        for (int y = 0; y < 3; y++) level.setBlockAndUpdate(root.above(y), Blocks.JUNGLE_LOG.defaultBlockState());
        level.setBlockAndUpdate(branch, Blocks.JUNGLE_LOG.defaultBlockState());
        level.setBlockAndUpdate(branch.above(), Blocks.JUNGLE_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        level.setBlockAndUpdate(root.above().east(), Blocks.COCOA.defaultBlockState()
            .setValue(CocoaBlock.FACING, Direction.WEST).setValue(CocoaBlock.AGE, 2));
        var neighbor = root.east(3);
        growOak(level, neighbor);

        mode(h, rig, "cutting_2");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        tools.setStackInSlot(1, new ItemStack(Items.SHEARS));
        rig.energy.setStored(500);
        var output = rig.items.inventory("output");
        output.setStackInSlot(0, new ItemStack(Items.COCOA_BEANS, 62));
        output.setStackInSlot(1, new ItemStack(Items.JUNGLE_LOG, 60));
        output.setStackInSlot(2, new ItemStack(Items.JUNGLE_LEAVES, 63));
        for (int slot = 3; slot < output.getSlots(); slot++) output.setStackInSlot(slot, new ItemStack(Items.STONE, 64));
        h.succeedWhen(() -> {
            h.assertTrue(level.isEmptyBlock(root), "Finish the jungle tree rooted on the work-area boundary");
            require(level.isEmptyBlock(branch) && level.isEmptyBlock(branch.above()) && !level.isEmptyBlock(neighbor),
                "Follow the overhang and leave the neighboring tree standing");
            require(output.getStackInSlot(0).getCount() == 64 && output.getStackInSlot(1).getCount() == 64
                && output.getStackInSlot(2).getCount() == 64, "Store two detached beans, four logs, and one leaf");
            int loose = level.getEntitiesOfClass(ItemEntity.class, new AABB(root).inflate(3),
                item -> item.getItem().is(Items.COCOA_BEANS)).stream().mapToInt(item -> item.getItem().getCount()).sum();
            require(loose == 1, "Keep the bean that did not fit in the world exactly once");
        });
    }

    @SubscribeEvent
    public static void treePack(AddPackFindersEvent event) {
        event.addPackFinders(FarmSupplies.id("arborist_test_pack"), PackType.SERVER_DATA,
            Component.literal("Arborist test trees"), PackSource.BUILT_IN, true, Pack.Position.TOP);
    }

    @GameTest(template = "gym_empty", timeoutTicks = 400)
    public static void packDefinesBranchedTreeAndReplantsItsFourBases(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(3);
        var bases = List.of(root, root.south(), root.east(), root.south().east());
        for (var base : bases) {
            level.setBlockAndUpdate(base.below(), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(base, Blocks.PUMPKIN.defaultBlockState());
        }
        var limb = root.east(2).above();
        level.setBlockAndUpdate(limb, Blocks.HAY_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(limb.above(), Blocks.SPONGE.defaultBlockState());
        level.setBlockAndUpdate(limb.above(2), Blocks.WET_SPONGE.defaultBlockState());
        mode(h, rig, "cutting_1");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        tools.setStackInSlot(1, new ItemStack(Items.SHEARS));
        rig.energy.setStored(700);
        require(rig.items.inventory("saplings").insertItem(0, new ItemStack(Items.AZURE_BLUET, 4), false).isEmpty(),
            "Accept the sapling defined by the test datapack");
        h.succeedWhen(() -> {
            h.assertTrue(bases.stream().allMatch(p -> level.getBlockState(p).is(Blocks.AZURE_BLUET)), "Replant the defined sapling at all four bases");
            require(level.isEmptyBlock(limb) && level.isEmptyBlock(limb.above()) && level.isEmptyBlock(limb.above(2))
                && tools.getStackInSlot(0).getDamageValue() == 5 && tools.getStackInSlot(1).getDamageValue() == 2
                && rig.energy.stored() == 0, "Harvest both tagged logs and both propertyless leaf blocks");
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 290)
    public static void perchedScanFollowsTheGearboxWorkClock(GameTestHelper h) {
        var rig = place(h);
        rig.energy.setStored(100);
        var scanner = ArboristProcessor.from(rig);
        var area = scanner.workingArea();
        var origin = rig.getBlockPos();
        var facing = rig.facing();
        var terrace = area.snakeBlockAt(origin, facing, 5);
        h.getLevel().setBlockAndUpdate(terrace, Blocks.DIRT.defaultBlockState());
        h.getLevel().setBlockAndUpdate(terrace.above(), Blocks.OAK_LOG.defaultBlockState());
        h.runAtTickTime(3, () -> require(area.snakeBlockAt(origin, facing, 0).equals(scanner.scannedBlock()),
            "The first cell remains illuminated during its scan"));
        h.runAtTickTime(58, () -> {
            require(area.snakeBlockAt(origin, facing, 6).equals(scanner.scannedBlock()),
                "The unupgraded beam advances six cells in 55 ticks");
            rig.screenInventory("mmdlib_gearbox").setStackInSlot(0, new ItemStack(MachineUpgrades.GEARBOX.get(), 8));
        });
        h.runAtTickTime(113, () -> {
            require(area.snakeBlockAt(origin, facing, 18).equals(scanner.scannedBlock()),
                "Eight gearboxes advance another twelve cells in 55 ticks");
        });
        h.runAtTickTime(278, () -> {
            require(terrace.above().equals(scanner.scannedBlock()),
                "After 49 columns the beam wraps onto the raised soil at the foot of the log");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty")
    public static void woodpeckerFliesContinuouslyBetweenSnapshots(GameTestHelper h) {
        var dock = BlockPos.ZERO;
        var turn = dock.east();
        var rise = turn.south();
        var end = rise.above();
        var path = List.of(dock, dock, turn, rise, end);
        var updated = List.of(turn, rise, end);
        var last = Vec3.atCenterOf(dock);
        for (int frame = 0; frame <= 64; frame++) {
            double ticks = frame / 4d;
            var motion = WoodpeckerFlight.sample(path, 4, ticks, (a, b) -> true);
            require(last.distanceTo(motion.center()) <= .25 / ArboristProcessor.HOP_TICKS + 1e-8,
                "No frame jumps or speed spikes at a waypoint");
            if (ticks >= 8) {
                var newer = WoodpeckerFlight.sample(updated, 2, ticks - 8, (a, b) -> true);
                require(motion.center().distanceToSqr(newer.center()) < 1e-10
                    && motion.velocity().distanceToSqr(newer.velocity()) < 1e-10,
                    "Receiving the next snapshot preserves both position and heading");
            }
            last = motion.center();
        }
        var corner = WoodpeckerFlight.sample(path, 4, 6, (a, b) -> true);
        require(corner.center().equals(Vec3.atCenterOf(turn).lerp(Vec3.atCenterOf(rise), .5))
            && corner.velocity().x == 0 && corner.velocity().z > 0, "Stay on the straight line after the bend");
        require(last.equals(Vec3.atCenterOf(end)), "Settle at the actual terminal waypoint");
        var blocked = WoodpeckerFlight.sample(path, 4, 16, (a, b) -> !b.equals(rise));
        require(blocked.center().equals(Vec3.atCenterOf(turn)) && blocked.velocity().equals(Vec3.ZERO),
            "A new obstruction stops preview flight before the blocked hop");
        var destination = dock.east(3).south(4);
        var direct = new BirdRoute(dock, destination, false, new AABB(dock).minmax(new AABB(destination)).inflate(1))
            .flight((a, b) -> true, 1);
        require(List.copyOf(direct).equals(List.of(destination)), "An open diagonal has a single destination");
        var halfway = WoodpeckerFlight.sample(List.of(dock, dock, destination), 2, 10, (a, b) -> true);
        require(halfway.center().equals(Vec3.atCenterOf(dock).lerp(Vec3.atCenterOf(destination), .5)),
            "Fly the five-block diagonal at the normal cruising speed");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void woodpeckerDetoursAroundWallsAndSkipsSealedTargets(GameTestHelper h) {
        var start = new BlockPos(0, 0, 1);
        var target = new BlockPos(5, 0, 1);
        var bounds = new AABB(0, 0, 0, 6, 1, 4);
        var route = new BirdRoute(start, target, true, bounds);
        Deque<BlockPos> steps = null;
        while (!route.finished()) steps = route.advance((a, b) -> b.getX() != 2 || b.getZ() == 3, 2);
        require(steps != null && steps.contains(new BlockPos(2, 0, 3)), "Fly through the only opening in the wall");
        var previous = start;
        for (var cell : steps) {
            require(previous.distManhattan(cell) == 1, "No diagonal corner cutting");
            previous = cell;
        }
        require(previous.distManhattan(target) == 1, "Work from an adjacent passable cell");
        route = new BirdRoute(start, target, true, bounds);
        while (!route.finished()) require(route.advance((a, b) -> b.getX() != 2, 2) == null, "A sealed wall has no route");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void cuttingAndCollectingSlotsAreIndependentlyFiltered(GameTestHelper h) {
        var rig = place(h);
        var player = h.makeMockServerPlayerInLevel();
        player.setPos(Vec3.atCenterOf(rig.getBlockPos()));
        var previous = player.containerMenu;
        var menu = new MachineMenu(93, player.getInventory(), rig);
        player.containerMenu = menu;
        try {
            var screen = menu.bound.screen();
            var layout = menu.layout();
            var axeCell = layout.bounds(screen.find("arborist_axe").orElseThrow());
            var shearCell = layout.bounds(screen.find("arborist_picker").orElseThrow());
            var bottleCell = layout.bounds(screen.find("arborist_bottles").orElseThrow());
            var saplings = layout.bounds(screen.find("saplings_0").orElseThrow());
            var cutting = layout.bounds(screen.find("cutting_mode").orElseThrow());
            var output = layout.bounds(screen.find("tree_output").orElseThrow());
            var tank = layout.bounds(screen.find("sap_tank").orElseThrow());
            var energy = layout.bounds(screen.find("energy").orElseThrow());
            require(output.x() - layout.bounds(screen.find("fruit_mode").orElseThrow()).right() > tank.x() - output.right()
                && tank.x() >= output.right() && energy.x() >= tank.right(), "The spacer separates the outputs from the inputs");
            var fruitButton = (ArboristModeButton) screen.find("fruit_mode").orElseThrow();
            mode(h, rig, "fruit_1");
            mode(h, rig, "cutting_1");
            require(fruitButton.snapshot(rig).orElseThrow().value().equals(0), "Fruit displays Off while cutting");
            mode(h, rig, "cutting_0");
            require(fruitButton.snapshot(rig).orElseThrow().value().equals(1), "Fruit preference returns after cutting");
            var sapButton = (ArboristModeButton) screen.find("sap_mode").orElseThrow();
            mode(h, rig, "sap_0");
            mode(h, rig, "cutting_3");
            require(sapButton.snapshot(rig).orElseThrow().value().equals(1)
                    && fruitButton.snapshot(rig).orElseThrow().value().equals(0),
                "Sustainable Exploitation automatically enables only sap collection");
            mode(h, rig, "cutting_0");
            require(sapButton.snapshot(rig).orElseThrow().value().equals(0), "Restore the previous sap preference");
            var click = ElementActions.CLICK;
            var reply = menu.elementAction(player, new ScreenNetwork.Widget(menu.containerId, menu.sessionId(),
                menu.elements.indexOf(fruitButton), 1, click.id(), click.encode(player.registryAccess(), new ElementActions.Click(0, 0, 0))));
            require(reply.accepted() && fruitButton.snapshot(rig).orElseThrow().value().equals(0), "Clicking Fruit switches it off");
            require(axeCell.y() == shearCell.y() && axeCell.x() < shearCell.x() && shearCell.x() == bottleCell.x()
                && shearCell.y() < bottleCell.y() && shearCell.x() < saplings.x() && saplings.x() < cutting.x(),
                "The two tool columns precede saplings and cutting controls");
        } finally {
            player.containerMenu = previous;
            menu.removed(player);
        }
        var tools = rig.items.inventory("tools");
        var axe = new ItemStack(Items.IRON_AXE);
        var shears = new ItemStack(Items.SHEARS);
        require(!tools.isItemValid(0, axe) && tools.isItemValid(1, shears), "No cutting closes only the axe slot");
        require(tools.isItemValid(5, new ItemStack(BuiltInRegistries.ITEM.get(FarmSupplies.id("tree_tap")))),
            "The sixth tool slot accepts Tree Taps");
        mode(h, rig, "cutting_1");
        require(tools.isItemValid(0, axe) && !tools.isItemValid(0, shears) && !tools.isItemValid(4, shears) && !tools.isItemValid(5, axe)
            && tools.isItemValid(1, shears), "One shared shears input in cutting mode");
        tools.setStackInSlot(0, axe.copy());
        var processor = ArboristProcessor.from(rig);
        for (String action : List.of("sap_0", "fruit_0", "hive_3"))
            require(!processor.invoke(FarmSupplies.id("arborist_" + action), h.makeMockPlayer(GameType.SURVIVAL)).accepted(),
                "Collection settings are locked while cutting");
        mode(h, rig, "cutting_0");
        mode(h, rig, "hive_3");
        require(!tools.isItemValid(0, axe) && tools.extractItem(0, 1, false).is(Items.IRON_AXE), "Installed axe can be removed");
        require(tools.isItemValid(2, new ItemStack(Items.BUCKET)) && !tools.isItemValid(2, shears)
            && tools.isItemValid(1, shears) && !tools.isItemValid(1, axe), "Collecting tools remain independently filtered");
        h.succeed();
    }

    @GameTest(template = "gym_empty", timeoutTicks = 1200)
    public static void birdPicksCocoaBeyondAnObstruction(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var dock = rig.getBlockPos().above();
        var cocoa = dock.south(4);
        level.setBlockAndUpdate(cocoa.east(), Blocks.JUNGLE_LOG.defaultBlockState());
        level.setBlockAndUpdate(cocoa, Blocks.COCOA.defaultBlockState().setValue(CocoaBlock.FACING, Direction.EAST)
            .setValue(CocoaBlock.AGE, 2));
        var other = cocoa.east(2);
        level.setBlockAndUpdate(other, Blocks.COCOA.defaultBlockState().setValue(CocoaBlock.FACING, Direction.WEST)
            .setValue(CocoaBlock.AGE, 2));
        var obstacle = dock.south(2);
        level.setBlockAndUpdate(obstacle, Blocks.OAK_LOG.defaultBlockState());
        rig.energy.setStored(200);
        rig.items.inventory("tools").insertItem(1, new ItemStack(Items.SHEARS), false);
        mode(h, rig, "fruit_0");
        h.runAtTickTime(480, () -> {
            require(level.getBlockState(cocoa).getValue(CocoaBlock.AGE) == 2 && rig.energy.stored() == 200
                && rig.items.inventory("output").getStackInSlot(0).isEmpty(), "A complete scan with shears respects Fruit Off");
            mode(h, rig, "fruit_1");
        });
        var detour = new boolean[1];
        h.onEachTick(() -> {
            var flight = ArboristProcessor.from(rig);
            var from = flight.bird(dock);
            var next = flight.next(dock);
            require(ArboristProcessor.open(level, from, next), "The entire advertised flight leg is clear");
            if (rig.items.inventory("output").getStackInSlot(0).getCount() == 3)
                require(!from.equals(dock) && flight.scannedBlock() == null, "Finish both pods in one visit");
            if (!from.equals(dock) && (from.getX() != dock.getX() || from.getY() != dock.getY())) detour[0] = true;
        });
        h.succeedWhen(() -> {
            var beans = rig.items.inventory("output").getStackInSlot(0);
            h.assertTrue(beans.is(Items.COCOA_BEANS) && beans.getCount() == 6, "Waiting for both ripe pods");
            require(detour[0] && level.getBlockState(cocoa).getValue(CocoaBlock.AGE) == 0
                && level.getBlockState(other).getValue(CocoaBlock.AGE) == 0, "The bird went around the log and reset both pods");
            require(rig.energy.stored() == 0 && rig.items.inventory("tools").getStackInSlot(1).getDamageValue() == 2,
                "Each pick uses 100 FE and one shears durability");
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 830)
    public static void rootedBirchIsTappedOnceAndLastBucketRoutesToTank(GameTestHelper h) {
        var rig = place(h);
        var trunk = rig.getBlockPos().south(3);
        var level = h.getLevel();
        level.setBlockAndUpdate(trunk.below(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(trunk, Blocks.BIRCH_LOG.defaultBlockState());
        level.setBlockAndUpdate(trunk.above(), Blocks.BIRCH_LOG.defaultBlockState());
        mode(h, rig, "cutting_2");
        rig.items.inventory("tools").setStackInSlot(2, new ItemStack(Items.BUCKET));
        rig.energy.setStored(300);
        h.runAtTickTime(225, () -> {
            require(rig.fluids.getFluidInTank(0).isEmpty(), "Cutting mode must not fall back to tapping");
            mode(h, rig, "cutting_0");
        });
        h.runAtTickTime(800, () -> {
            var fluid = rig.fluids.getFluidInTank(0);
            require(fluid.is(FarmFluids.BIRCH_SAP.source) && fluid.getAmount() == 1000, "One tap fills the output tank");
            require(SapReserves.remaining(level, trunk) == 3000, "Bare birch draws from the same four-bucket reserve");
            require(rig.items.inventory("tools").getStackInSlot(2).is(Items.BUCKET)
                && rig.energy.stored() == 200 && level.getBlockState(trunk).is(Blocks.BIRCH_LOG), "Keep the bucket and respect recovery");
            h.succeed();
        });
    }

    private static TreeTapEntity mountTap(GameTestHelper h, BlockPos stump, Block log, int height) {
        var level = h.getLevel();
        level.setBlockAndUpdate(stump.below(), Blocks.DIRT.defaultBlockState());
        for (int i = 0; i < 3; i++) level.setBlockAndUpdate(stump.above(i), log.defaultBlockState());
        var state = BuiltInRegistries.BLOCK.get(FarmSupplies.id("tree_tap")).defaultBlockState()
            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        var pos = stump.north().above(height - 1);
        require(state.canSurvive(level, pos) && !state.canSurvive(level, stump.north().above(2))
                && !state.canSurvive(level, stump.north().below()),
            "The tap mounts on the first or second log only");
        level.setBlockAndUpdate(pos, state);
        return (TreeTapEntity) level.getBlockEntity(pos);
    }

    private static void primeTap(GameTestHelper h, TreeTapEntity tap) {
        var registry = h.getLevel().registryAccess();
        var saved = tap.saveWithoutMetadata(registry);
        saved.putInt("Sap", TreeTapEntity.CAPACITY - 1);
        tap.loadWithComponents(saved, registry);
    }

    @GameTest(template = "gym_empty", timeoutTicks = 550)
    public static void tapsAccumulateBySpeciesAndSuppressBareBirch(GameTestHelper h) {
        var rig = place(h);
        var root = rig.getBlockPos().south(4);
        var birch = mountTap(h, root, Blocks.BIRCH_LOG, 1);
        var oak = mountTap(h, root.east(2), Blocks.OAK_LOG, 2);
        rig.items.inventory("tools").setStackInSlot(2, new ItemStack(Items.BUCKET));
        rig.energy.setStored(100);
        h.runAtTickTime(41, () -> {
            require(birch.amount() > 0 && oak.amount() == birch.amount() / 3,
                "Birch fills once per tick and oak once every three ticks");
            var birchStats = birch.readings(h.getLevel());
            var oakStats = oak.readings(h.getLevel());
            require(birchStats.remaining() == 4000 - birchStats.buffer()
                    && oakStats.remaining() == 8000 - oakStats.buffer(),
                "Both tap heights report exact live reserves before the first gauge change");
            require(birchStats.productionRate() == 1 && oakStats.productionRate() == 1.0 / 3,
                "The per-tap rate reflects the species interval even between drips");
            var registries = h.getLevel().registryAccess();
            var clientTap = (TreeTapEntity) oak.getType().create(oak.getBlockPos(), oak.getBlockState());
            clientTap.setLevel(h.getLevel());
            clientTap.loadWithComponents(oak.getUpdateTag(registries), registries);
            require(clientTap.amount() == oak.amount(), "A newly tracking client sees sap below the first gauge mark");
            require(clientTap.dripAge(0) >= 0 && clientTap.dripAge(0) == oak.dripAge(0),
                "The visual drop keeps its original start time across client updates");
            oak.loadWithComponents(oak.saveWithoutMetadata(registries), registries);
            require(oak.dripAge(0) < 0, "Reloading a saved tap cannot start a phantom drip");
        });
        h.runAtTickTime(500, () -> {
            require(oak.amount() == birch.amount() / 3 && birch.amount() < TreeTapEntity.CAPACITY,
                "A partially filled tap keeps its sap and partial tick count across reload");
            require(rig.energy.stored() == 100 && rig.fluids.getFluidInTank(0).isEmpty(),
                "A mounted tap suppresses bare birch collection while it fills");
            require(SapReserves.remaining(h.getLevel(), root) + birch.amount() == 4000,
                "Each drip charges the tree exactly once");
            h.getLevel().removeBlock(root, false);
            require(h.getLevel().getBlockState(birch.getBlockPos()).isAir(), "Removing the supporting log detaches the tap");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty")
    public static void sapStressUsesOwnedCrownAndResetsAfterHarvest(GameTestHelper h) {
        var level = h.getLevel();
        var root = h.absolutePos(new BlockPos(2, 2, 4));
        var neighbor = root.east(2);
        growOak(level, root);
        growOak(level, neighbor);
        level.setBlockAndUpdate(root.above(3).east(), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 2));
        var decoration = root.above(3).north();
        level.setBlockAndUpdate(decoration, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        var chunk = level.getChunkAt(root);
        require(SapReserves.draw(level, root, 3999) && !SapReserves.visibleStumps(chunk).containsKey(root),
            "Above half the tree keeps its original appearance");
        require(SapReserves.draw(level, root, 1) && SapReserves.visibleStumps(chunk).get(root) == SapStage.FADING,
            "Half the species capacity starts yellowing");
        require(SapReserves.draw(level, root, 2000) && SapReserves.visibleStumps(chunk).get(root) == SapStage.LOW,
            "One quarter starts shedding leaves");
        require(SapReserves.draw(level, root, 2000) && SapReserves.visibleStumps(chunk).get(root) == SapStage.DRY,
            "The last drop dries the tree");
        var blocks = SapReserves.dryingBlocks(level, root);
        require(blocks.contains(root) && blocks.contains(root.above(3)) && !blocks.contains(decoration)
                && !blocks.contains(neighbor) && !blocks.contains(neighbor.above(3)),
            "Only the depleted oak's own trunk and natural leaves change color");
        level.setBlockAndUpdate(root, Blocks.OAK_SAPLING.defaultBlockState());
        growOak(level, root);
        require(!SapReserves.visibleStumps(chunk).containsKey(root), "New growth clears the dry appearance");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void dryLampTracksTheTreeEvenWhenTheTapIsFull(GameTestHelper h) {
        var level = h.getLevel();
        var root = h.absolutePos(new BlockPos(3, 2, 4));
        var tap = mountTap(h, root, Blocks.BIRCH_LOG, 1);
        primeTap(h, tap);
        var pos = tap.getBlockPos();
        h.runAtTickTime(10, () -> {
            require(tap.amount() == 1000 && !level.getBlockState(pos).getValue(TreeTapBlock.DRY),
                "A full gauge alone must leave the red lamp off");
            require(tap.readings(level).productionRate() == 0, "A full tap stops producing even on a live tree");
            require(tap.dripAge(0) < 0, "A full tap cannot drip");
            require(SapReserves.draw(level, root, 3999), "Another tap exhausts the birch");
        });
        h.runAtTickTime(35, () -> {
            require(level.getBlockState(pos).getValue(TreeTapBlock.DRY) && tap.amount() == 1000 && tap.remainingSap(level) == 0,
                "The empty tree lights the red lamp without losing its final bucket");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty")
    public static void wideTreeSharesItsLastDropsAcrossTapsAndHeights(GameTestHelper h) {
        var level = h.getLevel();
        var root = h.absolutePos(new BlockPos(3, 2, 4));
        var lower = mountTap(h, root, Blocks.DARK_OAK_LOG, 1);
        var upper = mountTap(h, root.east(), Blocks.DARK_OAK_LOG, 2);
        for (var base : List.of(root.south(), root.south().east())) {
            level.setBlockAndUpdate(base.below(), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(base, Blocks.DARK_OAK_LOG.defaultBlockState());
        }
        require(SapReserves.draw(level, root.south(), 23995) && !SapReserves.draw(level, root, 6),
            "A wide trunk has a single 24-bucket supply and cannot be overdrawn");
        h.runAtTickTime(20, () -> {
            require(lower.amount() > 0 && upper.amount() > 0 && lower.amount() + upper.amount() == 5,
                "Both heights share the last five mB");
            require(lower.remainingSap(level) == 0 && upper.remainingSap(level) == 0,
                "Both taps report the same exhausted reserve with distinct partial buffers");
            require(lower.readings(level).productionRate() == 0 && upper.readings(level).productionRate() == 0,
                "Exhaustion stops both taps even with space in each buffer");
            level.removeBlock(lower.getBlockPos(), false);
            mountTap(h, root, Blocks.DARK_OAK_LOG, 1);
            level.removeBlock(root.south(), false);
        });
        h.runAtTickTime(40, () -> {
            require(level.getBlockEntity(root.north()) instanceof TreeTapEntity replacement
                    && replacement.amount() == 0 && replacement.dripAge(0) < 0 && SapReserves.remaining(level, root.east()) == 0,
                "Replacing a tap or breaking one shaft cannot refill the tree");
            require(upper.dripAge(0) < 0, "A dry tree cannot keep dripping into a partially filled tap");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty")
    public static void placingHarvestedLogsCannotRestoreSap(GameTestHelper h) {
        var level = h.getLevel();
        var root = h.absolutePos(new BlockPos(3, 2, 4));
        growOak(level, root);
        require(SapReserves.draw(level, root, 8000), "Exhaust the original tree");
        level.removeBlock(root, false);
        level.setBlockAndUpdate(root, Blocks.DIRT.defaultBlockState());
        require(SapReserves.remaining(level, root.above()) == 0, "Raising the soil cannot refresh an exhausted trunk");
        level.removeBlock(root, false);
        var player = h.makeMockServerPlayerInLevel();
        player.setPos(Vec3.atCenterOf(root.north(2)));
        var stack = new ItemStack(Items.OAK_LOG);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(root), Direction.UP, root.below(), false);
        require(stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction()
                && level.getBlockState(root).is(Blocks.OAK_LOG), "Place the harvested log back on dirt");
        require(SapReserves.remaining(level, root) < 0 && !SapReserves.draw(level, root, 1),
            "The replacement is neither a fresh tree nor a dry tree eligible for automatic cutting");
        h.succeed();
    }

    @GameTest(template = "gym_empty", timeoutTicks = 1250)
    public static void sustainableRigOnlyReplantsTheDryHalfOfTwoTouchingWideTrees(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var corner = rig.getBlockPos().west(2).south();
        for (var pos : BlockPos.betweenClosed(corner, corner.east(4).south(4)))
            level.setBlockAndUpdate(pos.below(), Blocks.GRASS_BLOCK.defaultBlockState());
        var left = corner.south(2);
        var right = left.east(2);
        for (var pos : BlockPos.betweenClosed(left, right.east().south())) {
            level.setBlockAndUpdate(pos, Blocks.DARK_OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(pos.above(), Blocks.DARK_OAK_LOG.defaultBlockState());
        }
        mode(h, rig, "cutting_3");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        var seeds = rig.items.inventory("saplings");
        seeds.setStackInSlot(0, new ItemStack(Items.DARK_OAK_SAPLING, 12));
        rig.energy.setStored(3000);
        h.runAtTickTime(520, () -> {
            require(seeds.getStackInSlot(0).getCount() == 12 && rig.energy.stored() == 3000,
                "Scanning live trees and open grass must not plant anything");
            require(SapReserves.draw(level, right, 24000), "Exhaust the right tree from the shared edge");
            for (var pos : BlockPos.betweenClosed(left, right.east().south()))
                require(SapReserves.remaining(level, pos) == (pos.getX() < right.getX() ? 24000 : 0),
                    "Every shaft agrees on the same pair of disjoint 2x2 footprints");
        });
        h.succeedWhen(() -> {
            h.assertTrue(tools.getStackInSlot(0).getDamageValue() == 8, "Waiting for only the dry tree to be cut");
            for (var pos : BlockPos.betweenClosed(corner, corner.east(4).south(4))) {
                boolean trunk = pos.getZ() >= left.getZ() && pos.getZ() <= left.getZ() + 1 && pos.getX() < left.getX() + 4;
                var expected = !trunk ? Blocks.AIR : pos.getX() < right.getX() ? Blocks.DARK_OAK_LOG : Blocks.DARK_OAK_SAPLING;
                require(level.getBlockState(pos).is(expected), "Only the four cut bases should have saplings at " + pos);
            }
            require(seeds.getStackInSlot(0).getCount() == 8 && rig.energy.stored() == 2200,
                "Exactly four matching saplings and eight cuts");
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 1000)
    public static void sustainableRigDoesNotReplantAStumpSomeoneElseRemoved(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(3);
        growOak(level, root);
        require(SapReserves.draw(level, root, 8000), "Exhaust the oak");
        mode(h, rig, "cutting_3");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        tools.setStackInSlot(1, new ItemStack(Items.SHEARS));
        var seeds = rig.items.inventory("saplings");
        seeds.setStackInSlot(0, new ItemStack(Items.OAK_SAPLING, 4));
        rig.energy.setStored(300);
        h.onEachTick(() -> {
            if (rig.energy.stored() != 0 || !level.getBlockState(root).is(Blocks.OAK_LOG)) return;
            require(level.isEmptyBlock(root.above()), "Only the stump remains before the interruption");
            level.removeBlock(root, false);
            rig.energy.setStored(1000);
        });
        h.runAtTickTime(950, () -> {
            require(level.isEmptyBlock(root) && seeds.getStackInSlot(0).getCount() == 4 && rig.energy.stored() == 1000,
                "The saved stump position alone never authorizes planting on bare soil");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 1400)
    public static void savedCutCannotTurnALowBranchIntoANewPlantingSite(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(3);
        var branch = root.east();
        level.setBlockAndUpdate(root.below(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(branch.below(), Blocks.AIR.defaultBlockState());
        for (int i = 0; i < 3; i++) level.setBlockAndUpdate(root.above(i), Blocks.SPRUCE_LOG.defaultBlockState());
        level.setBlockAndUpdate(branch, Blocks.SPRUCE_LOG.defaultBlockState());
        level.setBlockAndUpdate(root.above(3), Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        require(SapReserves.draw(level, root, 8000), "Exhaust the single spruce");
        mode(h, rig, "cutting_3");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        tools.setStackInSlot(1, new ItemStack(Items.SHEARS));
        var seeds = rig.items.inventory("saplings");
        seeds.setStackInSlot(0, new ItemStack(Items.SPRUCE_SAPLING, 8));
        rig.energy.setStored(100);
        var paused = new long[]{-1};
        h.onEachTick(() -> {
            if (paused[0] == -1 && level.isEmptyBlock(root.above(3))) {
                mode(h, rig, "cutting_0");
                rig.energy.setStored(1000);
                paused[0] = level.getGameTime();
            } else if (paused[0] >= 0 && level.getGameTime() - paused[0] >= 15) {
                level.setBlockAndUpdate(branch.below(), Blocks.GRASS_BLOCK.defaultBlockState());
                var registry = level.registryAccess();
                rig.loadWithComponents(rig.saveWithoutMetadata(registry), registry);
                mode(h, rig, "cutting_3");
                paused[0] = -2;
            }
        });
        h.succeedWhen(() -> {
            h.assertTrue(level.getBlockState(root).is(Blocks.SPRUCE_SAPLING), "Resume the saved harvest");
            require(level.getBlockState(branch).is(Blocks.SPRUCE_LOG) && seeds.getStackInSlot(0).getCount() == 7,
                "Adding soil under a branch during a pause cannot expand the saved planting sites");
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 900)
    public static void sustainableRigFinishesDryTreeBeforeReturningWithLastSap(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var dock = rig.getBlockPos().above();
        var root = rig.getBlockPos().south(4);
        growOak(level, root);
        var tap = mountTap(h, root, Blocks.OAK_LOG, 2);
        var tapItem = tap.getBlockState().getBlock().asItem();
        require(SapReserves.draw(level, root, 7997), "Leave three mB in the oak");
        mode(h, rig, "cutting_3");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        tools.setStackInSlot(2, new ItemStack(Items.BUCKET));
        rig.items.inventory("saplings").setStackInSlot(0, new ItemStack(Items.OAK_SAPLING));
        rig.energy.setStored(600);
        var flight = ArboristProcessor.from(rig);
        var stage = new int[1];
        h.onEachTick(() -> {
            if (stage[0] == 0 && flight.bucket() == ArboristProcessor.Bucket.FULL) {
                require(tap.isRemoved() && tools.getStackInSlot(5).is(tapItem)
                        && rig.energy.stored() == 400, "Collect the final sap and recover the tap in one peck");
                stage[0] = 1;
            }
            if (stage[0] == 1) {
                require(!flight.bird(dock).equals(dock) && flight.bucket() == ArboristProcessor.Bucket.FULL
                        && rig.fluids.getFluidInTank(0).isEmpty(), "Finish the tree before flying the sap home");
                if (level.getBlockState(root).is(Blocks.OAK_SAPLING)) {
                    require(tools.getStackInSlot(0).getDamageValue() == 3 && rig.energy.stored() == 0,
                        "Harvest three logs and one leaf and replant across multiple pecks");
                    stage[0] = 2;
                }
            } else if (stage[0] == 2 && flight.bucket() == ArboristProcessor.Bucket.NONE) {
                require(flight.bird(dock).equals(dock) && rig.fluids.getFluidInTank(0).getAmount() == 3
                        && tools.getStackInSlot(2).is(Items.BUCKET), "Unload the exact final amount at the perch");
                h.succeed();
            }
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 3600)
    public static void sustainableRigReusesTapOnlyAfterCollectingAndReplanting(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(4);
        growOak(level, root);
        require(SapReserves.draw(level, root, 7997), "Leave three mB for the first tap");
        mode(h, rig, "sap_0");
        mode(h, rig, "cutting_3");
        var tools = rig.items.inventory("tools");
        var tapItem = BuiltInRegistries.ITEM.get(FarmSupplies.id("tree_tap"));
        tools.setStackInSlot(2, new ItemStack(Items.BUCKET));
        tools.setStackInSlot(5, new ItemStack(tapItem));
        var saplings = rig.items.inventory("saplings");
        saplings.setStackInSlot(0, new ItemStack(Items.BIRCH_SAPLING));
        rig.energy.setStored(5000);
        var stage = new int[1];
        var recovered = new long[1];
        h.onEachTick(() -> {
            if (stage[0] == 0 && level.getBlockEntity(root.north()) instanceof TreeTapEntity) {
                require(tools.getStackInSlot(5).isEmpty(), "Mount the supplied tap on the nearest log");
                stage[0] = 1;
            } else if (stage[0] == 1 && !rig.fluids.getFluidInTank(0).isEmpty()) {
                require(level.isEmptyBlock(root.north()) && SapReserves.remaining(level, root) == 0
                        && rig.fluids.getFluidInTank(0).getAmount() == 3 && tools.getStackInSlot(2).is(Items.BUCKET)
                        && tools.getStackInSlot(5).is(tapItem),
                    "Collect the exact partial load and return both tools even without an axe");
                tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
                recovered[0] = level.getGameTime();
                stage[0] = 2;
            } else if (stage[0] == 2 && level.getGameTime() - recovered[0] > 550) {
                require(level.getBlockState(root.above(2)).is(Blocks.OAK_LOG) && tools.getStackInSlot(0).getDamageValue() == 0,
                    "An unmatched sapling must leave the entire dry tree standing");
                saplings.setStackInSlot(1, new ItemStack(Items.OAK_SAPLING));
                stage[0] = 3;
            } else if (stage[0] == 3 && level.getBlockState(root).is(Blocks.OAK_SAPLING)) {
                require(tools.getStackInSlot(0).getDamageValue() == 3 && saplings.getStackInSlot(0).is(Items.BIRCH_SAPLING),
                    "Cut three logs and replant the correct species");
                growOak(level, root);
                stage[0] = 4;
            } else if (stage[0] == 4 && level.getBlockEntity(root.north()) instanceof TreeTapEntity tap) {
                require(tools.getStackInSlot(5).isEmpty() && SapReserves.remaining(level, root) + tap.amount() == 8000,
                    "Reuse the tap on a fresh tree at the same stump");
                h.succeed();
            }
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 650)
    public static void woodpeckerCarriesOneBucketAndUnloadsOnlyAtThePerch(GameTestHelper h) {
        var rig = place(h);
        var client = (DefinedMachineEntity) rig.getType().create(rig.getBlockPos(), rig.getBlockState());
        var dock = rig.getBlockPos().above();
        var tap = mountTap(h, rig.getBlockPos().south(5), Blocks.OAK_LOG, 2);
        primeTap(h, tap);
        rig.items.inventory("tools").setStackInSlot(2, new ItemStack(Items.BUCKET));
        rig.energy.setStored(100);
        var stage = new int[1];
        h.onEachTick(() -> {
            var flight = ArboristProcessor.from(rig);
            var cargo = rig.items.inventory("beak").getStackInSlot(0);
            if (stage[0] == 0 && flight.bucket() == ArboristProcessor.Bucket.EMPTY) {
                client.loadWithComponents(rig.getUpdateTag(h.getLevel().registryAccess()), h.getLevel().registryAccess());
                require(ArboristProcessor.from(client).bucket() == ArboristProcessor.Bucket.EMPTY,
                    "Tracking clients see the empty bucket on departure");
                require(tap.amount() == 1000 && cargo.is(Items.BUCKET)
                        && rig.items.inventory("tools").getStackInSlot(2).isEmpty(),
                    "The bird takes a real bucket from the rig before draining the full tap");
                stage[0] = 1;
            } else if (stage[0] == 1 && flight.bucket() == ArboristProcessor.Bucket.FULL) {
                require(flight.bird(dock).distManhattan(tap.getBlockPos()) == 1 && tap.amount() < 2
                        && cargo.is(FarmFluids.BIRCH_SAP.bucket.get()) && rig.energy.stored() == 0
                        && rig.fluids.getFluidInTank(0).isEmpty(),
                    "A successful pickup spends 100 FE and leaves the sap in flight");
                var registry = h.getLevel().registryAccess();
                client.loadWithComponents(rig.getUpdateTag(registry), registry);
                require(ArboristProcessor.from(client).bucket() == ArboristProcessor.Bucket.FULL,
                    "Tracking clients see the filled bucket on return");
                rig.loadWithComponents(rig.saveWithoutMetadata(registry), registry);
                rig.fluids.restoreFluid(0, new FluidStack(FarmFluids.BIRCH_SAP.source.get(), 10000));
                stage[0] = 2;
            } else if (stage[0] == 2 && flight.bird(dock).equals(dock)) {
                require(cargo.is(FarmFluids.BIRCH_SAP.bucket.get()) && rig.fluids.getFluidInTank(0).getAmount() == 10000,
                    "A full tank keeps the delivery in the beak through reload and landing");
                rig.fluids.restoreFluid(0, FluidStack.EMPTY);
                stage[0] = 3;
            } else if (stage[0] == 3 && cargo.isEmpty()) {
                require(flight.bucket() == ArboristProcessor.Bucket.NONE && rig.fluids.getFluidInTank(0).getAmount() == 1000
                        && rig.items.inventory("tools").getStackInSlot(2).is(Items.BUCKET),
                    "The unpowered rig deposits one bucket and returns the reusable tool");
                h.succeed();
            }
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 950)
    public static void missingTapReturnsEmptyBucketWithoutHarvestingBareOak(GameTestHelper h) {
        var rig = place(h);
        var tap = mountTap(h, rig.getBlockPos().south(5), Blocks.OAK_LOG, 1);
        primeTap(h, tap);
        rig.items.inventory("tools").setStackInSlot(2, new ItemStack(Items.BUCKET));
        rig.energy.setStored(100);
        h.onEachTick(() -> {
            if (!tap.isRemoved() && ArboristProcessor.from(rig).bucket() == ArboristProcessor.Bucket.EMPTY)
                h.getLevel().removeBlock(tap.getBlockPos(), false);
        });
        h.runAtTickTime(900, () -> {
            require(tap.isRemoved() && rig.items.inventory("tools").getStackInSlot(2).is(Items.BUCKET)
                    && rig.items.inventory("beak").getStackInSlot(0).isEmpty() && rig.energy.stored() == 100
                    && rig.fluids.getFluidInTank(0).isEmpty(), "A vanished tap costs neither the bucket nor FE");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 900)
    public static void woodpeckerRecoversWhenASolidBlockObstructsIt(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var dock = rig.getBlockPos().above();
        var first = rig.getBlockPos().south(4).west(2);
        var second = rig.getBlockPos().south(5).east(2);
        var flight = ArboristProcessor.from(rig);
        growOak(level, first);
        mode(h, rig, "cutting_2");
        rig.items.inventory("tools").setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        rig.energy.setStored(1000);
        var grew = new boolean[1];
        var revisitedPerch = new boolean[1];
        h.onEachTick(() -> {
            var at = flight.bird(dock);
            if (!grew[0] && !at.equals(dock) && at.distManhattan(dock) >= 2) {
                growOak(level, second);
                level.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState());
                grew[0] = true;
            }
            if (flight.scannedBlock() != null) {
                require(at.equals(dock) && flight.next(dock).equals(dock), "Stop scanning before leaving the perch");
                if (level.isEmptyBlock(first)) revisitedPerch[0] = true;
            }
            if (grew[0] && !level.isEmptyBlock(first)) require(level.getBlockState(second.above(2)).is(Blocks.OAK_LOG),
                "Do not switch trees mid-cut");
        });
        h.succeedWhen(() -> {
            h.assertTrue(grew[0] && level.isEmptyBlock(first) && level.isEmptyBlock(second)
                && dock.equals(flight.bird(dock)) && flight.scannedBlock() != null, "Finish both jobs and resume scanning");
            require(revisitedPerch[0] && rig.items.inventory("tools").getStackInSlot(0).getDamageValue() == 6,
                "Return to the perch and harvest all six logs");
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 450)
    public static void fliesThroughFoliageToCutATrunkSurroundedBySaplings(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(3);
        growOak(level, root);
        for (var direction : Direction.Plane.HORIZONTAL) {
            var pos = root.relative(direction);
            level.setBlockAndUpdate(pos.below(), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(pos, Blocks.DARK_OAK_SAPLING.defaultBlockState());
        }
        var start = root.west(3);
        var leaves = root.west(2);
        level.setBlockAndUpdate(start.below(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(start, Blocks.FERN.defaultBlockState());
        level.setBlockAndUpdate(leaves, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        require(ArboristProcessor.open(level, start, root.west()), "Fly from the fern through leaves into a sapling");
        require(!ArboristProcessor.open(level, start, root), "The trunk blocks the same flight beyond the sapling");
        mode(h, rig, "cutting_2");
        rig.items.inventory("tools").setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        rig.energy.setStored(400);
        h.succeedWhen(() -> {
            h.assertTrue(level.isEmptyBlock(root), "Reach the stump among saplings and finish cutting");
            require(rig.energy.stored() == 0 && level.getBlockState(leaves).is(Blocks.OAK_LEAVES),
                "Harvest the four tree blocks and preserve the leaves along the flight path");
            for (var direction : Direction.Plane.HORIZONTAL)
                require(level.getBlockState(root.relative(direction)).is(Blocks.DARK_OAK_SAPLING), "Preserve each surrounding sapling");
        });
    }

    private static void growOak(net.minecraft.server.level.ServerLevel level, BlockPos root) {
        level.setBlockAndUpdate(root.below(), Blocks.DIRT.defaultBlockState());
        for (int y = 0; y < 3; y++) level.setBlockAndUpdate(root.above(y), Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(root.above(3), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
    }

    @GameTest(template = "gym_empty", timeoutTicks = 3500)
    public static void oneRigClearsOverlappingCrownsAcrossFiveByFivePlanting(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var corner = rig.getBlockPos().south(2).west(2);
        for (int z = 0; z < 5; z++) for (int x = 0; x < 5; x++) {
            var root = corner.offset(x, 0, z);
            var wood = z < 3 ? Blocks.BIRCH_LOG : Blocks.OAK_LOG;
            // The birch crown extends over the first row of oaks, which also supports those leaves.
            var leaves = z < 4 ? Blocks.BIRCH_LEAVES : Blocks.OAK_LEAVES;
            level.setBlockAndUpdate(root.below(), Blocks.DIRT.defaultBlockState());
            for (int y = 0; y < 3; y++) level.setBlockAndUpdate(root.above(y), wood.defaultBlockState());
            level.setBlockAndUpdate(root.above(3), leaves.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        }
        var placedLeaf = corner.above(6);
        level.setBlockAndUpdate(placedLeaf, Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        var supportedLeaf = rig.getBlockPos().east(3).south(3).above(6);
        level.setBlockAndUpdate(supportedLeaf.east(), Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(supportedLeaf, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));

        mode(h, rig, "cutting_1");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        tools.setStackInSlot(1, new ItemStack(Items.SHEARS));
        var saplings = rig.items.inventory("saplings");
        saplings.insertItem(0, new ItemStack(Items.BIRCH_SAPLING, 32), false);
        saplings.insertItem(1, new ItemStack(Items.OAK_SAPLING, 32), false);
        rig.energy.setStored(11000);
        h.succeedWhen(() -> {
            h.assertTrue(tools.getStackInSlot(1).getDamageValue() == 25, "Collect every leaf from the overlapping crowns");
            h.assertTrue(tools.getStackInSlot(0).getDamageValue() == 75, "Finish all 25 trunks");
            for (var root : BlockPos.betweenClosed(corner, corner.east(4).south(4))) {
                var sapling = root.getZ() - corner.getZ() < 3 ? Blocks.BIRCH_SAPLING : Blocks.OAK_SAPLING;
                require(level.getBlockState(root).is(sapling) && level.isEmptyBlock(root.above(3)), "Clear and replant " + root);
            }
            require(rig.energy.stored() == 1000 && level.getBlockState(placedLeaf).is(Blocks.BIRCH_LEAVES)
                && level.getBlockState(supportedLeaf).is(Blocks.OAK_LEAVES), "Charge once per harvest and preserve placed and supported leaves");
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 450)
    public static void finishesAnOakDamagedByNearbyCutting(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var first = rig.getBlockPos().south(3).west();
        var second = first.east(2);
        growOak(level, first);
        growOak(level, second);
        var shared = first.east().above();
        level.setBlockAndUpdate(shared, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        mode(h, rig, "cutting_2");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        rig.energy.setStored(600);
        boolean[] damaged = {false};
        h.onEachTick(() -> {
            if (damaged[0] || !level.isEmptyBlock(first)) return;
            require(level.getBlockState(shared).is(Blocks.OAK_LEAVES), "Leave the shared crown on the standing oak");
            // Another cutter removes its remaining foliage and top log before the next scan.
            level.removeBlock(shared, false);
            level.removeBlock(second.above(3), false);
            level.removeBlock(second.above(2), false);
            damaged[0] = true;
        });
        h.succeedWhen(() -> {
            h.assertTrue(damaged[0] && level.isEmptyBlock(second), "Find and finish the damaged trunk on the next visit");
            require(level.isEmptyBlock(second.above()) && tools.getStackInSlot(0).getDamageValue() == 5
                && rig.energy.stored() == 0, "Collect exactly the five surviving logs and the first oak's crown");
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 550)
    public static void cutsFullOakInAboutFiveSecondsAtTheTrunk(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(4);
        level.setBlockAndUpdate(root.below(), Blocks.DIRT.defaultBlockState());
        for (int y = 0; y < 5; y++) level.setBlockAndUpdate(root.above(y), Blocks.OAK_LOG.defaultBlockState());
        // Two broad lower layers, a narrow upper layer and a five-leaf cap.
        int leaves = 0;
        for (int y = 2; y <= 5; y++) {
            int radius = y < 4 ? 2 : 1;
            for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
                if (x == 0 && z == 0 && y < 5) continue;
                if (y != 4 && Math.abs(x) == radius && Math.abs(z) == radius) continue;
                var leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE,
                    Math.abs(x) + Math.abs(z) + Math.max(0, y - 4));
                level.setBlockAndUpdate(root.offset(x, y, z), leaf);
                leaves++;
            }
        }
        mode(h, rig, "cutting_2");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        tools.setStackInSlot(1, new ItemStack(Items.SHEARS));
        rig.energy.setStored((5 + leaves) * 100);
        int expectedLeaves = leaves;
        var bird = ArboristProcessor.from(rig);
        long[] firstPeck = {-1};
        h.succeedWhen(() -> {
            h.assertTrue(bird.peck() >= 0, "Waiting for the woodpecker to reach the oak");
            if (firstPeck[0] < 0) firstPeck[0] = bird.peck();
            require(bird.bird(rig.getBlockPos().above()).distManhattan(root) == 1, "Fell the tree from the trunk");
            long elapsed = level.getGameTime() - firstPeck[0];
            require(elapsed <= 105, "A full oak should take about 100 ticks once cutting starts");
            h.assertTrue(level.isEmptyBlock(root), "Waiting for the last peck to cut the stump");
            require(elapsed >= 90 && rig.energy.stored() == 0, "Pace the pecks and charge for every block");
            require(tools.getStackInSlot(0).getDamageValue() == 5
                && tools.getStackInSlot(1).getDamageValue() == expectedLeaves, "Apply tool wear to each log and leaf");
        });
    }

    @GameTest(template = "gym_empty", timeoutTicks = 400)
    public static void cuttingReplantsUsingAReservedSapling(GameTestHelper h) {
        var rig = place(h);
        var level = h.getLevel();
        var root = rig.getBlockPos().south(3);
        level.setBlockAndUpdate(root.below(), Blocks.DIRT.defaultBlockState());
        for (int i = 0; i < 3; i++) level.setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(root.above(3), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        mode(h, rig, "cutting_1");
        var tools = rig.items.inventory("tools");
        tools.setStackInSlot(0, new ItemStack(Items.IRON_AXE));
        tools.setStackInSlot(1, new ItemStack(Items.SHEARS));
        var saplings = rig.items.inventory("saplings");
        var output = rig.items.inventory("output");
        require(saplings.getSlots() == 3 && output.getSlots() == 6, "Three sapling slots and six output slots");
        require(!saplings.insertItem(0, new ItemStack(Items.STICK), false).isEmpty()
            && !output.insertItem(0, new ItemStack(Items.OAK_LOG), false).isEmpty(), "Filter saplings and reject input to output");
        saplings.insertItem(0, new ItemStack(Items.OAK_SAPLING), false);
        saplings.insertItem(1, new ItemStack(Items.BIRCH_SAPLING, 63), false);
        saplings.insertItem(2, new ItemStack(Items.SPRUCE_SAPLING, 64), false);
        var loose = new ItemEntity(level, root.getX() + .5, root.getY() + 4.3, root.getZ() + .5, new ItemStack(Items.BIRCH_SAPLING, 4));
        loose.setDeltaMovement(Vec3.ZERO);
        loose.setNoGravity(true);
        level.addFreshEntity(loose);
        rig.energy.setStored(400);
        h.succeedWhen(() -> {
            h.assertTrue(level.getBlockState(root).is(Blocks.OAK_SAPLING), "Waiting for the stump to be replanted");
            require(rig.energy.stored() == 0 && saplings.getStackInSlot(0).isEmpty(),
                "Four blocks were harvested and one seed was consumed");
            int overflow = 0;
            for (int i = 0; i < output.getSlots(); i++) {
                var stack = output.getStackInSlot(i);
                if (stack.is(Items.BIRCH_SAPLING)) overflow += stack.getCount();
            }
            require(saplings.getStackInSlot(1).getCount() == 64 && overflow == 3, "Fill saplings before general output");
            require(tools.getStackInSlot(0).getDamageValue() == 3 && tools.getStackInSlot(1).getDamageValue() == 1,
                "Use the axe on trunks and leaf shears on the crown");
        });
    }

    private static DefinedMachineEntity place(GameTestHelper h) {
        var pos = h.absolutePos(new BlockPos(3, 2, 2));
        var block = BuiltInRegistries.BLOCK.get(FarmSupplies.id("arborist_rig"));
        h.getLevel().setBlockAndUpdate(pos, block.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        return (DefinedMachineEntity) h.getLevel().getBlockEntity(pos);
    }

    private static void mode(GameTestHelper h, DefinedMachineEntity rig, String id) {
        var processor = rig.screenFeatures().findProcessor("arborist").orElseThrow();
        require(processor.invoke(FarmSupplies.id("arborist_" + id), h.makeMockPlayer(GameType.SURVIVAL)).accepted(),
            "The Rig accepts mode " + id);
    }
}
