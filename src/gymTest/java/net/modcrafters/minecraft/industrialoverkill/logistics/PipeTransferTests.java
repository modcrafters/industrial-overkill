package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.common.item.BasicTransferModules;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AddonSpec;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.AutomationTransfers;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.api.capabilities.SideConfig;

@GameTestHolder(IndustrialOverkill.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PipeTransferTests {
    private static final ResourceLocation PIPE = ResourceLocation.parse("industrial_overkill:logistics_pipe");

    static ItemStack colour(GameTestHelper h, DyeColor dye, ItemStack sample) {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("industrial_overkill:"
            + (sample.isEmpty() ? "apply_colour" : "overkill_item_filter_1"))));
        var editor = stack.getCapability(AddonCapabilities.FILTER);
        var lookup = h.getLevel().registryAccess();
        h.assertTrue(stack.getCapability(PipeModule.CHANNEL) == DyeColor.BLACK
            && editor.edit(stack, "channel", dye.getId(), "", ItemStack.EMPTY, lookup)
            && (sample.isEmpty() || editor.edit(stack, "samples", 0, "sample", sample, lookup)),
            "Configure routing starting from black");
        return stack;
    }

    private static ItemStack module(AddonSpec spec) {
        return new ItemStack(BuiltInRegistries.ITEM.get(spec.type()));
    }

    private static ItemStack filter(GameTestHelper h, String name, ItemStack sample) {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("mmdlib:basic_" + name + "_filter")));
        var rule = stack.getCapability(AddonCapabilities.FILTER);
        var lookup = h.getLevel().registryAccess();
        h.assertTrue(rule != null && stack.getCapability(AddonCapabilities.ADDON) == rule
            && stack.getCapability(AddonCapabilities.TRANSFER) == null, "Basic filters are passive inventory add-ons");
        h.assertTrue(rule != null && !rule.matches(stack, sample, lookup)
            && rule.edit(stack, "samples", 0, "sample", sample, lookup), "Empty whitelist blocks and accepts a ghost sample");
        return stack;
    }

    private static void assertFilterTooltip(GameTestHelper h, ItemStack stack, String key, Component names) {
        var lines = new java.util.ArrayList<Component>();
        stack.getItem().appendHoverText(stack, net.minecraft.world.item.Item.TooltipContext.EMPTY, lines,
            net.minecraft.world.item.TooltipFlag.Default.NORMAL);
        h.assertTrue(lines.equals(List.of(Component.translatable(key, names))), "One filter rule with the resource names");
    }

    @GameTest(template = "gym_empty")
    public static void basicFilterLimitsAndModes(GameTestHelper h) {
        var lookup = h.getLevel().registryAccess();
        var coal = new ItemStack(Items.COAL, 12);
        var items = filter(h, "item", coal);
        var item = items.getCapability(AddonCapabilities.FILTER);
        var iron = new ItemStack(Items.IRON_INGOT);
        h.assertTrue(coal.getCount() == 12 && item.edit(items, "samples", 2, "sample", iron, lookup)
            && !item.edit(items, "samples", 3, "sample", iron, lookup)
            && item.matches(items.copy(), iron, lookup) && item.matches(items, new ItemStack(Items.COAL), lookup),
            "Three item slots preserve typed samples without consuming items");
        assertFilterTooltip(h, items, "mmdlib.filter.accept",
            Component.empty().append(coal.getHoverName()).append(", ").append(iron.getHoverName()));
        h.assertTrue(item.edit(items, "deny", 0, "", ItemStack.EMPTY, lookup)
            && !item.matches(items, iron, lookup) && item.matches(items, new ItemStack(Items.GOLD_INGOT), lookup)
            && item.edit(items, "samples", 2, "clear", ItemStack.EMPTY, lookup)
            && item.matches(items, iron, lookup), "Blacklist ignores cleared entries");
        assertFilterTooltip(h, items, "mmdlib.filter.reject", Component.empty().append(coal.getHoverName()));

        var bucket = new ItemStack(Items.WATER_BUCKET);
        var fluids = filter(h, "fluid", bucket);
        var fluid = fluids.getCapability(AddonCapabilities.FILTER);
        var water = new FluidStack(Fluids.WATER, 250);
        var lava = new FluidStack(Fluids.LAVA, 250);
        h.assertTrue(bucket.is(Items.WATER_BUCKET) && !fluid.edit(fluids, "samples", 1, "sample", bucket, lookup)
            && !fluid.edit(fluids, "samples", 0, "sample", coal, lookup)
            && fluid.matches(fluids, water, lookup) && !fluid.matches(fluids, lava, lookup),
            "One fluid slot samples a filled container without draining it");
        assertFilterTooltip(h, fluids, "mmdlib.filter.accept", Component.empty().append(water.getHoverName()));
        h.assertTrue(fluid.edit(fluids, "deny", 0, "", ItemStack.EMPTY, lookup)
            && !fluid.matches(fluids, water, lookup) && fluid.matches(fluids, lava, lookup)
            && !fluid.matches(fluids, bucket, lookup) && fluid.edit(fluids, "samples", 0, "clear", ItemStack.EMPTY, lookup)
            && fluid.matches(fluids, water, lookup), "Empty blacklist passes all fluids, never items");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void tierOneFluidFilterCombinesOneSampleAndChannel(GameTestHelper h) {
        var level = h.getLevel();
        var lookup = level.registryAccess();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, OmnivorousGenerator.BLOCK.get().defaultBlockState());
        var inventory = ((GeneratorEntity) level.getBlockEntity(pos)).screenAutomation();
        int group = inventory.index("byproduct");
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(
            "industrial_overkill:overkill_fluid_filter_1")));
        var rule = stack.getCapability(AddonCapabilities.FILTER);
        var bucket = new ItemStack(Items.WATER_BUCKET);
        var water = new FluidStack(Fluids.WATER, 250);
        var lava = new FluidStack(Fluids.LAVA, 250);
        h.assertTrue(rule != null && rule.resource(stack) == ResourceType.FLUIDS
            && stack.getCapability(PipeModule.CHANNEL) == DyeColor.BLACK
            && rule.edit(stack, "channel", DyeColor.BLUE.getId(), "", ItemStack.EMPTY, lookup)
            && rule.edit(stack, "samples", 0, "sample", bucket, lookup)
            && !rule.edit(stack, "samples", 1, "sample", bucket, lookup)
            && bucket.is(Items.WATER_BUCKET), "The fluid editor has one ghost sample and a colour picker");
        int slot = AutomationInventory.addonSlot(group, 0);
        h.assertTrue(inventory.slots().insertItem(slot, stack.copy(), false).isEmpty()
            && inventory.acceptsResource(group, water) && !inventory.acceptsResource(group, lava)
            && PipeModule.channel(inventory, group, -1, false) == DyeColor.BLUE,
            "A top-row Tier 1 fluid filter colours and filters the tank group");
        inventory.slots().extractItem(slot, 1, false);
        inventory.slots().setStackInSlot(slot, module(BasicTransferModules.FLUID_PUSHER));
        h.assertTrue(rule.edit(stack, "deny", 0, "", ItemStack.EMPTY, lookup)
            && !rule.matches(stack, water, lookup) && rule.matches(stack, lava, lookup)
            && inventory.slots().insertItem(AutomationInventory.filterSlot(group, 0), stack, false).isEmpty()
            && inventory.acceptsResource(group, water)
            && PipeModule.channel(inventory, group, 0, false) == DyeColor.BLUE
            && PipeModule.channel(inventory, group, -1, false) == DyeColor.BLACK,
            "A child filter keeps its blacklist and blue channel local to the fluid pusher");
        h.succeed();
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
        h.assertTrue(slots.insertItem(0, module(BasicTransferModules.ITEM_PUSHER), false).isEmpty()
            && slots.insertItem(2, module(BasicTransferModules.ITEM_PULLER), false).isEmpty()
            && slots.isItemValid(1, module(BasicTransferModules.ITEM_PUSHER))
            && slots.isItemValid(3, module(BasicTransferModules.ITEM_PULLER)), "Each column can host an independent module");
        h.assertTrue(slots.insertItem(AutomationInventory.filterSlot(0, 0), filter(h, "item", new ItemStack(Items.COAL)), false).isEmpty()
            && slots.insertItem(AutomationInventory.filterSlot(0, 2), filter(h, "item", new ItemStack(Items.IRON_INGOT)), false).isEmpty(),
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
    public static void filteredGreenPrecedesBlackAndFallsBackWhenFull(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(PIPE).defaultBlockState());
        for (var side : List.of(Direction.WEST, Direction.EAST, Direction.NORTH))
            level.setBlockAndUpdate(pos.relative(side), Blocks.BARREL.defaultBlockState());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var source = collar.configuration(Direction.WEST);
        var green = collar.configuration(Direction.EAST);
        var black = collar.configuration(Direction.NORTH);
        var from = (BarrelBlockEntity) level.getBlockEntity(pos.west());
        var primary = (BarrelBlockEntity) level.getBlockEntity(pos.east());
        var fallback = (BarrelBlockEntity) level.getBlockEntity(pos.north());
        for (var face : RelativeFace.values()) {
            source.group(0).sides().set(face, IoMode.OUTPUT);
            green.group(0).sides().set(face, IoMode.INPUT);
            black.group(0).sides().set(face, IoMode.INPUT);
        }
        from.setItem(0, new ItemStack(Items.COBBLESTONE, 16));
        from.setItem(1, new ItemStack(Items.DIRT, 12));
        var push = module(BasicTransferModules.ITEM_PUSHER);
        var pull = module(BasicTransferModules.ITEM_PULLER);
        source.slots().setStackInSlot(0, module(BasicTransferModules.ITEM_PUSHER));
        source.slots().setStackInSlot(1, push);
        source.slots().setStackInSlot(AutomationInventory.filterSlot(0, 1),
            colour(h, DyeColor.GREEN, new ItemStack(Items.COBBLESTONE)));
        green.slots().setStackInSlot(0, pull);
        green.slots().setStackInSlot(AutomationInventory.filterSlot(0, 0), colour(h, DyeColor.GREEN, ItemStack.EMPTY));
        black.slots().setStackInSlot(0, module(BasicTransferModules.ITEM_PULLER));
        collar.priority(Direction.NORTH, 99);
        var lookup = level.registryAccess();
        source.load(source.save(lookup), lookup);
        var network = new PipeNetwork();
        network.offer(pos);
        network.dispatch(level);
        network = PipeNetwork.load(network.save(new CompoundTag(), lookup), lookup);
        network.advance(level);
        h.assertTrue(primary.countItem(Items.COBBLESTONE) == 4 && fallback.countItem(Items.DIRT) == 4
            && fallback.countItem(Items.COBBLESTONE) == 0, "Green wins even over a higher priority black puller");
        for (int i = 0; i < primary.getContainerSize(); i++) primary.setItem(i, new ItemStack(Items.STONE, 64));
        network.offer(pos);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(fallback.countItem(Items.COBBLESTONE) == 4, "Full green route falls back to black");
        source.slots().setStackInSlot(2, filter(h, "item", new ItemStack(Items.DIRT)));
        black.slots().setStackInSlot(1, filter(h, "item", new ItemStack(Items.COBBLESTONE)));
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 0, "Inventory filters restrict both extraction and insertion");
        black.slots().extractItem(1, 1, false);
        network.offer(pos);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(fallback.countItem(Items.DIRT) == 8 && fallback.countItem(Items.COBBLESTONE) == 4,
            "Removing the destination filter retains the source inventory rule");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void machinePusherPrefersFartherFilteredPullerUntilReserved(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var pipe = BuiltInRegistries.BLOCK.get(PIPE);
        level.setBlockAndUpdate(pos, pipe.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Block.updateFromNeighbourShapes(pipe.defaultBlockState(), level, pos.east()));
        level.setBlockAndUpdate(pos.west(), OmnivorousGenerator.BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(pos.north(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(2), Blocks.BARREL.defaultBlockState());
        var near = (BarrelBlockEntity) level.getBlockEntity(pos.north());
        var far = (BarrelBlockEntity) level.getBlockEntity(pos.east(2));
        far.setItem(0, new ItemStack(Items.COBBLESTONE, 60));
        for (int i = 1; i < far.getContainerSize(); i++) far.setItem(i, new ItemStack(Items.STONE, 64));
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var machine = collar.configuration(Direction.WEST);
        int group = machine.index("containers");
        machine.slots().setStackInSlot(AutomationInventory.addonSlot(group, 0), module(BasicTransferModules.ITEM_PUSHER));
        collar.configuration(Direction.NORTH).slots().setStackInSlot(0, module(BasicTransferModules.ITEM_PULLER));
        var specific = ((CollarEntity) level.getBlockEntity(pos.east())).configuration(Direction.EAST);
        specific.slots().setStackInSlot(0, module(BasicTransferModules.ITEM_PULLER));
        var cobble = new ItemStack(Items.COBBLESTONE, 4);
        specific.slots().setStackInSlot(AutomationInventory.filterSlot(0, 0), filter(h, "item", cobble));
        var endpoint = (AutomationTransfers.Endpoint) level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.WEST);
        var sender = (net.neoforged.neoforge.items.IItemHandler) endpoint.view(machine, group, 0, false);
        h.assertTrue(sender.insertItem(0, cobble, true).isEmpty() && sender.insertItem(0, cobble, false).isEmpty()
            && sender.insertItem(0, cobble, false).isEmpty(), "Both batches fit across the two destinations");
        var network = PipeNetwork.in(level);
        network.advance(level);
        h.assertTrue(near.countItem(Items.COBBLESTONE) == 4 && far.countItem(Items.COBBLESTONE) == 60,
            "The first batch reserves the filtered barrel's last space and the next takes the short route");
        network.advance(level);
        h.assertTrue(far.countItem(Items.COBBLESTONE) == 64 && near.countItem(Items.COBBLESTONE) == 4,
            "A matching filter wins over a closer general puller at equal priority");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void loopGuardChecksAllReturnChannels(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(PIPE).defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var west = collar.configuration(Direction.WEST).slots();
        var east = collar.configuration(Direction.EAST).slots();
        var from = (BarrelBlockEntity) level.getBlockEntity(pos.west());
        var to = (BarrelBlockEntity) level.getBlockEntity(pos.east());
        from.setItem(0, new ItemStack(Items.COAL, 12));
        west.setStackInSlot(0, module(BasicTransferModules.ITEM_PUSHER));
        west.setStackInSlot(1, module(BasicTransferModules.ITEM_PULLER));
        west.setStackInSlot(AutomationInventory.filterSlot(0, 1), colour(h, DyeColor.GREEN, ItemStack.EMPTY));
        var network = new PipeNetwork();
        network.offer(pos);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(from.countItem(Items.COAL) == 8 && to.countItem(Items.COAL) == 4,
            "The green puller cannot return cargo from a passive black output");

        west.setStackInSlot(2, module(BasicTransferModules.ITEM_PULLER));
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 0, "A later black puller closes the loop in both directions");

        east.setStackInSlot(0, module(BasicTransferModules.ITEM_PUSHER));
        east.setStackInSlot(AutomationInventory.filterSlot(0, 0), colour(h, DyeColor.RED, ItemStack.EMPTY));
        network.offer(pos);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(from.countItem(Items.COAL) == 4 && to.countItem(Items.COAL) == 8,
            "The red pusher replaces the passive black output and neither puller matches");

        to.clearContent();
        east.setStackInSlot(1, module(BasicTransferModules.ITEM_PUSHER));
        east.setStackInSlot(AutomationInventory.filterSlot(0, 1), colour(h, DyeColor.GREEN, ItemStack.EMPTY));
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 0 && from.countItem(Items.COAL) == 4,
            "A later green pusher provides a return path even though the forward channel is black");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void colourOnlyAttachmentsDoNotOverrideRoutingGuards(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(PIPE).defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var source = collar.configuration(Direction.WEST).slots();
        var fallback = collar.configuration(Direction.EAST).slots();
        source.setStackInSlot(0, module(BasicTransferModules.ITEM_PUSHER));
        source.setStackInSlot(AutomationInventory.filterSlot(0, 0), colour(h, DyeColor.BLACK, ItemStack.EMPTY));
        fallback.setStackInSlot(0, module(BasicTransferModules.ITEM_PUSHER));
        var from = (BarrelBlockEntity) level.getBlockEntity(pos.west());
        from.setItem(0, new ItemStack(Items.COBBLESTONE));
        var network = new PipeNetwork();
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 0 && !from.isEmpty(),
            "Apply Colour alone cannot start a loop between two bidirectional pushers");

        fallback.setStackInSlot(0, module(BasicTransferModules.ITEM_PULLER));
        level.setBlockAndUpdate(pos.north(), Blocks.BARREL.defaultBlockState());
        var primary = collar.configuration(Direction.NORTH).slots();
        primary.setStackInSlot(0, module(BasicTransferModules.ITEM_PULLER));
        primary.setStackInSlot(AutomationInventory.filterSlot(0, 0), colour(h, DyeColor.GREEN, ItemStack.EMPTY));
        source.setStackInSlot(1, module(BasicTransferModules.ITEM_PUSHER));
        source.setStackInSlot(AutomationInventory.filterSlot(0, 1),
            colour(h, DyeColor.GREEN, new ItemStack(Items.COBBLESTONE)));
        network.offer(pos);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(((BarrelBlockEntity) level.getBlockEntity(pos.north())).countItem(Items.COBBLESTONE) == 1,
            "A specific filter takes priority over an earlier colour-only pusher");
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
            var cargo = i == 1 || i == 7 ? new PipeCargo<>(PipeResource.ITEMS, new ItemStack(Items.COAL))
                : new PipeCargo<>(PipeResource.FLUIDS, new FluidStack(i == 2 ? Fluids.LAVA : Fluids.WATER, 250));
            var entry = cargo.save(level.registryAccess());
            entry.putLongArray("path", new long[] {(i < 7 ? pos : neighbor).asLong()});
            entries.add(entry);
        }
        var data = new CompoundTag();
        data.put("shipments", entries);
        var network = PipeNetwork.load(data, level.registryAccess());
        var row = new PipeNetwork.StuckCargo[3];
        h.assertTrue(network.stuckCargo(level, pos, row) == 0 && row[0].fluid().getAmount() == 1250
            && row[1].stack().is(Items.COAL) && row[2].fluid().getAmount() == 250, "Mixed cargo keeps first-seen order");
        var bucket = new ItemStack(Items.BUCKET);
        var other = new PipeNetwork.StuckCargo[3];
        h.assertTrue(network.stuckCargo(level, neighbor, other) == 0 && other[0].stack().is(Items.COAL)
            && other[1].fluid().getAmount() == 250 && other[2] == null && !network.canTake(pos, other[0])
            && network.fillContainer(level, neighbor, row[0], bucket).isEmpty(),
            "Neither display nor extraction can pool cargo across connected nodes");
        h.assertTrue(network.fillContainer(level, pos, row[2], bucket).isEmpty()
            && network.fillContainer(level, pos, row[0], new ItemStack(Items.COAL)).isEmpty()
            && network.shipmentCount() == 9, "Rejected containers and insufficient fluid leave shipments untouched");
        h.assertTrue(network.fillContainer(level, pos, row[0], bucket).is(Items.WATER_BUCKET)
            && network.shipmentCount() == 5 && network.fillContainer(level, pos, row[0], bucket).isEmpty(),
            "A bucket consumes four fields exactly once");
        network.stuckCargo(level, pos, row);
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
        source.slots().insertItem(0, module(BasicTransferModules.ITEM_PUSHER), false);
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
        var first = new PipeMotion(1, pipe.west(), pipe, pipe.above(), new PipeMotion.Sample<>(PipeResource.ITEMS, item), DyeColor.GREEN, false, 20);
        var last = new PipeMotion(1, pipe, pipe.above(), pipe.above().south(), new PipeMotion.Sample<>(PipeResource.ITEMS, item), DyeColor.GREEN, true, 20);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
        try {
            PipeMotion.CODEC.encode(buffer, first);
            var stuck = new PipeMotion(2, pipe, pipe, pipe,
                new PipeMotion.Sample<>(PipeResource.FLUIDS, new FluidStack(Fluids.WATER, 250)), DyeColor.MAGENTA, true, 20);
            PipeMotion.CODEC.encode(buffer, stuck);
            var movingItem = PipeMotion.CODEC.decode(buffer);
            var stoppedFluid = PipeMotion.CODEC.decode(buffer);
            h.assertTrue(movingItem.channel() == DyeColor.GREEN && !movingItem.stuck()
                && movingItem.sample().resource() == PipeResource.ITEMS
                && stoppedFluid.sample().resource() == PipeResource.FLUIDS && stoppedFluid.channel() == DyeColor.MAGENTA && stoppedFluid.stuck()
                && stoppedFluid.duration() == 20 && !buffer.isReadable(),
                "Moving item and stranded fluid fields retain their channels over the wire");
        } finally {
            buffer.release();
        }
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
        var single = new PipeMotion(2, pipe.below(), pipe, pipe.east(), new PipeMotion.Sample<>(PipeResource.ITEMS, item), DyeColor.GREEN, true, 20);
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
        h.assertTrue(source.slots().insertItem(0, module(BasicTransferModules.ITEM_PUSHER), false).isEmpty(), "Install item pusher");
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
        network.stuckCargo(level, a, row);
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
        h.assertTrue(BasicTransferModules.INTERVAL == 20 && PipeModule.STEP == 20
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
    public static void plainCollarPusherSuppliesFilteredMachinePuller(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(PIPE).defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), OmnivorousGenerator.BLOCK.get().defaultBlockState());
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos.west());
        barrel.setItem(0, new ItemStack(Items.CHARCOAL, 8));
        barrel.setItem(1, new ItemStack(Items.COAL, 8));
        var collar = (CollarEntity) level.getBlockEntity(pos);
        collar.configuration(Direction.WEST).slots().setStackInSlot(0, module(BasicTransferModules.ITEM_PUSHER));
        var machine = collar.configuration(Direction.EAST);
        int group = machine.index("fuel");
        machine.slots().setStackInSlot(AutomationInventory.addonSlot(group, 0), module(BasicTransferModules.ITEM_PULLER));
        machine.slots().setStackInSlot(AutomationInventory.filterSlot(group, 0), filter(h, "item", new ItemStack(Items.COAL)));
        var network = new PipeNetwork();
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(network.shipmentCount() == 1 && barrel.countItem(Items.COAL) == 4
            && barrel.countItem(Items.CHARCOAL) == 8, "The active sender launches one matching batch");
        network.advance(level);
        var ports = new java.util.ArrayList<PipePort>();
        PipePort.resolve(level, collar, Direction.EAST, machine, group, ports);
        h.assertTrue(network.receive(level, ports.getFirst(), 4, false) != null && network.shipmentCount() == 0,
            "The machine can collect its filtered delivery");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void onlyTheAddressedFaceWaitsForAPendingDelivery(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, OmnivorousGenerator.BLOCK.get().defaultBlockState());
        var machine = ((GeneratorEntity) level.getBlockEntity(pos)).screenAutomation();
        int group = machine.index("fuel");
        machine.slots().setStackInSlot(AutomationInventory.addonSlot(group, 0), module(BasicTransferModules.ITEM_PULLER));
        var ports = new java.util.ArrayList<PipePort>();
        for (var side : List.of(Direction.WEST, Direction.EAST)) {
            var pipe = pos.relative(side);
            level.setBlockAndUpdate(pipe, Block.updateFromNeighbourShapes(BuiltInRegistries.BLOCK.get(PIPE)
                .defaultBlockState(), level, pipe));
            level.setBlockAndUpdate(pipe.relative(side), Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(pipe.relative(side))).setItem(0, new ItemStack(Items.COAL, 4));
            PipePort.resolve(level, (CollarEntity) level.getBlockEntity(pipe), side.getOpposite(), machine, group, ports);
        }
        var network = new PipeNetwork();
        var first = ports.getFirst();
        var second = ports.getLast();
        h.assertTrue(ports.size() == 2 && network.request(level, second, 4) && network.request(level, second, 4)
            && !network.request(level, first, 4) && network.shipmentCount() == 1,
            "The other face neither acknowledges nor duplicates an in-flight batch");
        network.advance(level);
        h.assertTrue(!network.request(level, first, 4) && network.receive(level, first, 4, false) == null
            && network.receive(level, second, 4, false) != null && network.shipmentCount() == 0,
            "Polling continues until the puller reaches the face with the delivery");
        h.succeed();
    }

    static void inputModulePullsIntoOnlyTheSelectedMachineGroup(GameTestHelper h) {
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
        h.assertTrue(!slots.isItemValid(0, module(BasicTransferModules.ITEM_PUSHER))
            && slots.insertItem(0, module(BasicTransferModules.ITEM_PULLER), false).isEmpty()
            && slots.isItemValid(output, module(BasicTransferModules.ITEM_PUSHER))
            && !slots.isItemValid(output, module(BasicTransferModules.ITEM_PULLER))
            && !slots.isItemValid(output, module(BasicTransferModules.FLUID_PUSHER)), "Item groups enforce direction and type");
        int catalyst = AutomationInventory.addonSlot(machine.index("catalyst"), 0);
        int byproduct = AutomationInventory.addonSlot(machine.index("byproduct"), 0);
        h.assertTrue(slots.isItemValid(catalyst, module(BasicTransferModules.FLUID_PULLER))
            && !slots.isItemValid(catalyst, module(BasicTransferModules.FLUID_PUSHER))
            && slots.isItemValid(byproduct, module(BasicTransferModules.FLUID_PUSHER))
            && !slots.isItemValid(byproduct, module(BasicTransferModules.FLUID_PULLER)), "Fluid groups enforce direction");
        var network = PipeNetwork.in(level);
        var handler = level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK, pos, Direction.EAST);
        var view = (AutomationTransfers.Endpoint) handler;
        var scoped = (AutomationTransfers.Endpoint) view.view(machine, 0, 0, true);
        slots.setStackInSlot(1, filter(h, "item", new ItemStack(Items.DIRT)));
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(!scoped.request(4) && barrel.countItem(Items.COAL) == 16,
            "A direct filter blocks the entire machine input even with an unfiltered puller");
        slots.extractItem(1, 1, false);
        network.offer(pos);
        network.dispatch(level);
        h.assertTrue(barrel.countItem(Items.COAL) == 16 && handler.extractItem(0, 4, true).isEmpty(),
            "Neither pipe dispatch nor simulation runs a machine-owned module");
        h.assertTrue(scoped.request(4) && scoped.request(4) && barrel.countItem(Items.COAL) == 12
            && handler.extractItem(0, 4, false).isEmpty(), "Only one batch may be in flight");
        network.advance(level);
        var fuel = (net.neoforged.neoforge.items.IItemHandler) machine.group(0).port(Direction.WEST);
        h.assertTrue(fuel.getStackInSlot(0).isEmpty() && handler.extractItem(0, 4, true).getCount() == 4
            && handler.extractItem(0, 4, false).getCount() == 4 && handler.extractItem(0, 4, false).isEmpty(),
            "Arrival waits in a sided buffer and can be extracted only once");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void adjacentAutomationHonoursGroupFiltersThroughCachedViews(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, OmnivorousGenerator.BLOCK.get().defaultBlockState());
        var machine = (GeneratorEntity) level.getBlockEntity(pos);
        var inventory = machine.screenAutomation();
        var items = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.WEST);
        var fluids = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.WEST);
        var coal = new ItemStack(Items.COAL);
        machine.screenItems().setStackInSlot(1, coal.copy());
        machine.screenFluids().tank(1).setFluid(new FluidStack(Fluids.WATER, 500));
        int input = AutomationInventory.addonSlot(inventory.index("fuel"), 0);
        int output = AutomationInventory.addonSlot(inventory.index("containers"), 0);
        int tank = AutomationInventory.addonSlot(inventory.index("byproduct"), 0);
        inventory.slots().setStackInSlot(input, filter(h, "item", new ItemStack(Items.DIRT)));
        h.assertTrue(!items.insertItem(0, coal, true).isEmpty() && !items.extractItem(1, 1, true).isEmpty(),
            "The input filter leaves a separate output group alone");
        inventory.slots().setStackInSlot(output, filter(h, "item", new ItemStack(Items.DIRT)));
        inventory.slots().setStackInSlot(tank, filter(h, "fluid", new ItemStack(Items.LAVA_BUCKET)));
        h.assertTrue(items.extractItem(1, 1, false).isEmpty()
            && fluids.drain(250, IFluidHandler.FluidAction.SIMULATE).isEmpty()
            && fluids.drain(new FluidStack(Fluids.WATER, 250), IFluidHandler.FluidAction.EXECUTE).isEmpty(),
            "External item and fluid extraction both respect direct filters");
        for (int slot : new int[]{input, output, tank}) inventory.slots().extractItem(slot, 1, false);
        h.assertTrue(items.insertItem(0, coal, true).isEmpty() && items.extractItem(1, 1, false).is(Items.COAL)
            && fluids.drain(250, IFluidHandler.FluidAction.EXECUTE).getAmount() == 250,
            "Existing capability views immediately see filter removal");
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
            group, from, 0, null, null, null, 0, 0, 0);
        var target = new PipePort(new PipePort.Address(BlockPos.ZERO, Direction.WEST, "water"),
            group, to, 0, null, null, null, 0, 0, 0);
        var first = PipeCargo.extract(level, source, target, null, java.util.Set.of(), BasicTransferModules.FLUID_BATCH);
        h.assertTrue(first != null && first.fluid().getAmount() == 250, "A basic field carries 250 mB");
        var pending = new PipeCargo.Pending();
        pending.add(first);
        var cargo = PipeCargo.extract(level, source, target, pending, java.util.Set.of(), BasicTransferModules.FLUID_BATCH);
        first.deliver(level, target);
        h.assertTrue(cargo != null && cargo.fluid().getAmount() == 170 && from.getFluidAmount() == 580,
            "Extraction is bounded by simulated destination capacity");
        to.fill(new FluidStack(Fluids.WATER, 70), IFluidHandler.FluidAction.EXECUTE);
        cargo = PipeCargo.load(cargo.save(level.registryAccess()), level.registryAccess());
        cargo.deliver(level, target);
        h.assertTrue(to.getFluidAmount() == 420 && cargo.fluid().getAmount() == 70
            && PipeCargo.extract(level, source, target, null, java.util.Set.of(), BasicTransferModules.FLUID_BATCH) == null && from.getFluidAmount() == 580,
            "A partial arrival preserves the remainder and a full tank prevents extraction");
        h.succeed();
    }
}
