package net.modcrafters.minecraft.industrialoverkill.test;

import static net.modcrafters.minecraft.industrialoverkill.test.AnimalGymTests.require;

import com.mojang.authlib.GameProfile;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmithingRecipeInput;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.bed.PlantingBedEntity;
import net.modcrafters.minecraft.industrialoverkill.bed.PlantingBedProcessor;
import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import net.modcrafters.minecraft.industrialoverkill.wireless.*;
import net.modcrafters.minecraft.industrialoverkill.wireless.ReceiverEntity.PortAction;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.api.redstone.RedstoneControl;
import zone.moddev.mc.lib.gui.WidgetAction;
import zone.moddev.mc.lib.gui.model.Element;
import zone.moddev.mc.lib.gui.model.elements.CustomElement;
import zone.moddev.mc.lib.gui.model.containers.UpgradesDrawerElement;
import zone.moddev.mc.lib.gui.model.elements.SlotElement;
import zone.moddev.mc.lib.gui.runtime.MachineMenu;

@GameTestHolder("industrial_overkill_wireless")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID)
public final class WirelessPowerTests {
    // A foreign-style source with only the public sided NeoForge capability. No IO generator API.
    private static final Map<BlockEntity, EnergyStorage> GENERATORS = new WeakHashMap<>();
    @SubscribeEvent public static void fixture(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, BlockEntityType.FURNACE,
            (furnace, side) -> side == Direction.EAST ? GENERATORS.get(furnace) : null);
    }

    @GameTest(template = "gym_empty")
    public static void mountedEmitterRunsBedFromExternalFace(GameTestHelper h) {
        var level = h.getLevel();
        var host = h.absolutePos(new BlockPos(1, 2, 2));
        level.setBlockAndUpdate(host, Blocks.FURNACE.defaultBlockState());
        var bank = new EnergyStorage(256, 0, 128, 256);
        GENERATORS.put(level.getBlockEntity(host), bank);
        level.invalidateCapabilities(host);
        var pos = host.east();
        var radio = new ItemStack(WirelessPower.EMITTER.get());
        radio.set(WirelessPower.CHANNEL.get(), DyeColor.LIME);
        var hit = new BlockHitResult(Vec3.atCenterOf(host).add(.5, 0, 0), Direction.EAST, host, false);
        var placement = new BlockPlaceContext(level, null, InteractionHand.MAIN_HAND, radio, hit);
        require(((BlockItem) radio.getItem()).place(placement).consumesAction(), "Mount on an ordinary generator's output face");
        var antenna = (EmitterEntity) level.getBlockEntity(pos);
        require(antenna.channel() == DyeColor.LIME && antenna.getBlockState().getValue(BlockStateProperties.FACING) == Direction.EAST,
            "Placement retains the item's channel and outward orientation");
        require(level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.EAST) == null,
            "The exposed tip cannot accept FE");
        var input = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.WEST);
        require(input != null && input.canReceive() && !input.canExtract() && input.receiveEnergy(64, false) == 64,
            "Push-only generators can supply the mounting face");
        var bed = bed(h, pos.east(3), DyeColor.PINK);
        var oldSocket = bed.items.inventory("wireless");
        oldSocket.restoreStack(0, bed.items.inventory("upgrades").extractItem(2, 1, false));
        var player = h.makeMockServerPlayerInLevel();
        player.setPos(Vec3.atCenterOf(pos));
        // Mock players have no client connection for NeoForge's extended open-screen packet.
        var menu = new MachineMenu(1, player.getInventory(), antenna);
        player.containerMenu = menu;
        require(menu.slots.isEmpty() && menu.bound.screen().find("info").isPresent(), "Info drawer without inventory slots");
        var gauge = (WirelessScreenElements.Buffer) menu.bound.screen().find("buffer").orElseThrow();
        var rangeButton = (WirelessScreenElements.OverlayButton) menu.bound.screen().find("working_area").orElseThrow();
        var linksButton = (WirelessScreenElements.OverlayButton) menu.bound.screen().find("show_links").orElseThrow();
        require(rangeButton.mode == WirelessScreenElements.Overlay.RANGE && rangeButton.flat() && rangeButton.text().isEmpty()
            && rangeButton.iconFor(null).orElseThrow().equals(FarmSupplies.id("wireless_range"))
            && linksButton.mode == WirelessScreenElements.Overlay.LINKS && linksButton.flat() && linksButton.text().isEmpty()
            && linksButton.iconFor(null).orElseThrow().equals(FarmSupplies.id("wireless_links")),
            "Both transmitter overlays use flat buttons with distinct radar and beam icons");
        require(antenna.screenEnergy().capacity() == 10 * WirelessPower.RATE && menu.bound.screen().find("transfer").isEmpty()
            && !gauge.tooltip(antenna, ItemStack.EMPTY).isEmpty(), "Wireless throughput belongs on the ten-tick buffer gauge");
        var tuner = (CustomElement) menu.bound.screen().find("channel").orElseThrow();
        checkOverlayLayout(menu, tuner, rangeButton, linksButton);
        h.runAfterDelay(4, () -> {
            require(oldSocket.getStackInSlot(0).isEmpty()
                && WirelessUpgrades.channelId(bed) == DyeColor.PINK.getId(),
                "An existing bed moves its tuned receiver into a general slot");
            require(bank.getEnergyStored() == 0 && antenna.screenEnergy().stored() == 320 && bed.energy.stored() == 0,
                "A mismatched receiver leaves pushed and pulled FE in the emitter buffer");
            checkGauge(gauge, antenna, .25);
            require(AntennaEntity.SELECT_CHANNEL.handler().test(new WidgetAction.Context(player, menu, tuner), DyeColor.PINK.getId()),
                "The tuner selects the bed's channel");
            antenna.screenRedstone().mode(RelativeFace.TOP.ordinal(), RedstoneControl.Mode.READ);
            level.setBlockAndUpdate(pos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        });
        h.runAfterDelay(7, () -> {
            require(antenna.screenRedstone().paused() && bed.energy.stored() == 0 && antenna.screenEnergy().stored() == 320,
                "A configured signal pauses both buffered transfers and generator extraction");
            level.removeBlock(pos.above(), false);
        });
        h.runAfterDelay(12, () -> {
            require(bank.getEnergyStored() == 0 && bed.energy.stored() == 320, "Deliver exactly the pushed and extracted FE");
            checkGauge(gauge, antenna, 0);
            require(antenna.getTotalTransferred() == 320, "Statistics count both energy sources exactly once");
            require(antenna.getBlockState().getValue(BlockStateProperties.LIT), "Activity light stays on briefly after transfer");
            bed.items.inventory("input").insertItem(0, new ItemStack(Items.WHEAT_SEEDS), false);
            bed.fluids.restoreFluid(0, new FluidStack(Fluids.WATER, 250));
        });
        h.runAfterDelay(18, () -> {
            require(PlantingBedProcessor.progress(bed) > 0 && bed.energy.stored() < 320, "Wireless energy grows the bed's crop");
        });
        h.runAfterDelay(24, () -> {
            require(!antenna.getBlockState().getValue(BlockStateProperties.LIT), "Idle emitter switches its light off");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty")
    public static void idleAntennasChargeWithoutOutputs(GameTestHelper h) {
        var level = h.getLevel();
        int capacity = WirelessPower.BUFFER_CAPACITY;
        int rate = WirelessPower.RATE;
        int initialEnergy = 2 * capacity + rate;
        var sourcePos = h.absolutePos(new BlockPos(1, 2, 2));
        level.setBlockAndUpdate(sourcePos, Blocks.FURNACE.defaultBlockState());
        var source = new EnergyStorage(initialEnergy, 0, rate, initialEnergy);
        GENERATORS.put(level.getBlockEntity(sourcePos), source);
        level.invalidateCapabilities(sourcePos);

        var txPos = sourcePos.east();
        level.setBlockAndUpdate(txPos, WirelessPower.EMITTER.get().defaultBlockState()
            .setValue(BlockStateProperties.FACING, Direction.EAST));
        var transmitter = (EmitterEntity) level.getBlockEntity(txPos);
        transmitter.tune(DyeColor.CYAN);
        var rxPos = txPos.east(WirelessPower.RANGE).south(WirelessPower.RANGE - 1).above(3);
        var outside = rxPos.east();
        h.runAfterDelay(12, () -> {
            require(transmitter.screenEnergy().stored() == capacity && transmitter.getTotalTransferred() == 0
                && source.getEnergyStored() == initialEnergy - capacity, "An idle transmitter fills from its generator");
            level.setBlockAndUpdate(rxPos, WirelessPower.RECEIVER.get().defaultBlockState());
            ((ReceiverEntity) level.getBlockEntity(rxPos)).tune(DyeColor.CYAN);
            level.setBlockAndUpdate(outside, WirelessPower.RECEIVER.get().defaultBlockState());
            ((ReceiverEntity) level.getBlockEntity(outside)).tune(DyeColor.CYAN);
        });
        h.runAfterDelay(28, () -> {
            var receiver = (ReceiverEntity) level.getBlockEntity(rxPos);
            require((receiver.getPortState() & 63) == 0 && receiver.screenEnergy().stored() == capacity,
                "An unwired receiver near a diagonal corner of the working area fills its own buffer");
            require(((ReceiverEntity) level.getBlockEntity(outside)).screenEnergy().stored() == 0
                && !transmitter.linkedReceivers().contains(outside), "One block beyond the working area cannot link");
            require(transmitter.screenEnergy().stored() == capacity && source.getEnergyStored() == rate
                && transmitter.getTotalTransferred() == capacity && receiver.getTotalTransferred() == capacity,
                "Once both buffers are full, excess FE stays in the generator");
            bed(h, rxPos.south(), DyeColor.CYAN);
        });
        h.runAfterDelay(31, () -> {
            require(transmitter.linkedReceivers().equals(Set.of(rxPos, rxPos.south())),
                "Rays include both the idle receiver and a machine with an installed receiver");
            var replica = (EmitterEntity) WirelessPower.ANTENNA.get().create(txPos, transmitter.getBlockState());
            replica.handleUpdateTag(transmitter.getUpdateTag(level.registryAccess()), level.registryAccess());
            require(replica.linkedReceivers().equals(transmitter.linkedReceivers()), "A tracking client gets the current endpoints");
            ((ReceiverEntity) level.getBlockEntity(rxPos)).tune(DyeColor.BLACK);
        });
        h.runAfterDelay(34, () -> {
            require(transmitter.linkedReceivers().equals(Set.of(rxPos.south())), "Retuning clears just the departed link");
            h.succeed();
        });
    }

    @GameTest(template = "gym_empty")
    public static void antennasDeclareEnergyTransfers(GameTestHelper h) {
        for (var block : WirelessPower.antennaBlocks()) {
            var stack = new ItemStack(block);
            var spec = stack.getCapability(AddonCapabilities.TRANSFER);
            boolean emitter = block == WirelessPower.EMITTER.get() || block == WirelessPower.EMITTER_2.get()
                || block == WirelessPower.EMITTER_3.get();
            var direction = emitter ? IoMode.OUTPUT : IoMode.INPUT;
            require(spec != null && spec.resource() == ResourceType.ENERGY && spec.direction() == direction
                && spec.interval() == 1 && spec.batch() == ((AntennaBlock) block).tier.rate && !spec.filters(),
                "Each antenna exposes its FE direction and tier throughput");
            require(stack.getCapability(AddonCapabilities.ADDON) == null,
                "A radio upgrade does not also run as an adjacent relay");
        }
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void smithingUpgradesBothRadiosAndKeepsTheirChannel(GameTestHelper h) {
        var level = h.getLevel();
        for (String base : java.util.List.of("wireless_emitter", "wireless_receiver")) {
            var radio = new ItemStack(BuiltInRegistries.ITEM.get(FarmSupplies.id(base)));
            radio.set(WirelessPower.CHANNEL.get(), DyeColor.ORANGE);
            for (int tier = 2; tier <= 3; tier++) {
                var input = new SmithingRecipeInput(new ItemStack(tier == 2 ? Items.AMETHYST_SHARD : Items.ENDER_EYE),
                    radio, new ItemStack(tier == 2 ? Items.GOLD_INGOT : Items.DIAMOND));
                var recipe = level.getRecipeManager().getRecipeFor(RecipeType.SMITHING, input, level).orElseThrow();
                radio = recipe.value().assemble(input, level.registryAccess());
                require(radio.is(BuiltInRegistries.ITEM.get(FarmSupplies.id(base + "_" + tier)))
                    && WirelessPower.channel(radio) == DyeColor.ORANGE, "Smithing retains the tuned channel at tier " + tier);
            }
        }
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void receiverKeepsItsLinkUntilTheTransmitterChangesChannel(GameTestHelper h) {
        var level = h.getLevel();
        var firstPos = h.absolutePos(new BlockPos(1, 2, 1));
        var closerPos = h.absolutePos(new BlockPos(3, 2, 1));
        var target = h.absolutePos(new BlockPos(4, 2, 1));
        for (var pos : java.util.List.of(firstPos, closerPos)) {
            level.setBlockAndUpdate(pos.below(), Blocks.IRON_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(pos, WirelessPower.EMITTER.get().defaultBlockState());
        }
        var first = (EmitterEntity) level.getBlockEntity(firstPos);
        var closer = (EmitterEntity) level.getBlockEntity(closerPos);
        first.tune(DyeColor.LIME);
        closer.tune(DyeColor.PINK);
        level.setBlockAndUpdate(target, WirelessPower.RECEIVER.get().defaultBlockState());
        ((ReceiverEntity) level.getBlockEntity(target)).tune(DyeColor.LIME);
        h.runAfterDelay(2, () -> {
            require(first.linkedReceivers().contains(target) && !closer.linkedReceivers().contains(target),
                "A closer transmitter on another channel is ignored");
            closer.tune(DyeColor.LIME);
            h.runAfterDelay(2, () -> {
                require(first.linkedReceivers().contains(target) && !closer.linkedReceivers().contains(target),
                    "A valid link survives a closer transmitter coming online");
                first.tune(DyeColor.PINK);
                h.runAfterDelay(2, () -> {
                    require(!first.linkedReceivers().contains(target) && closer.linkedReceivers().contains(target),
                        "Retuning the selected transmitter moves the link and updates both overlays");
                    h.succeed();
                });
            });
        });
    }

    @GameTest(template = "gym_empty")
    public static void mixedTierLinkUsesEmitterRangeAndReceiverRate(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        level.setBlockAndUpdate(pos.below(), Blocks.IRON_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(pos, WirelessPower.EMITTER_3.get().defaultBlockState());
        var emitter = (EmitterEntity) level.getBlockEntity(pos);
        emitter.tune(DyeColor.MAGENTA);
        emitter.screenEnergy().setStored(emitter.screenEnergy().capacity());
        var edge = pos.above(32);
        level.setBlockAndUpdate(edge, WirelessPower.RECEIVER_2.get().defaultBlockState());
        var receiver = (ReceiverEntity) level.getBlockEntity(edge);
        receiver.tune(DyeColor.MAGENTA);
        level.setBlockAndUpdate(edge.above(), WirelessPower.RECEIVER_3.get().defaultBlockState());
        ((ReceiverEntity) level.getBlockEntity(edge.above())).tune(DyeColor.MAGENTA);
        require(emitter.screenEnergy().capacity() == 20480 && receiver.screenEnergy().capacity() == 5120,
            "Placed radios buffer ten ticks at their own rate");
        h.runAfterDelay(3, () -> {
            long received = receiver.screenEnergy().stored();
            require(received > 0 && emitter.linkedReceivers().equals(Set.of(edge)), "Only the receiver inside the tier III cube links");
            h.runAfterDelay(1, () -> {
                require(receiver.screenEnergy().stored() == received + 512, "A tier II receiver draws 512 FE per tick from tier III");
                level.removeBlock(edge.above(), false);
                level.removeBlock(edge, false);
                h.succeed();
            });
        });
    }

    @GameTest(template = "gym_empty")
    public static void generatorSocketAndReceiverJunction(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 2, 1));
        level.setBlockAndUpdate(pos, OmnivorousGenerator.BLOCK.get().defaultBlockState());
        var generator = (GeneratorEntity) level.getBlockEntity(pos);
        var player = h.makeMockServerPlayerInLevel();
        player.setPos(Vec3.atCenterOf(pos));
        var emitter = new ItemStack(WirelessPower.EMITTER_2.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, emitter);
        emitter.use(level, player, InteractionHand.MAIN_HAND);
        require(player.containerMenu == player.inventoryMenu, "Using a handheld radio leaves the inventory menu active");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        var upgrades = new MachineMenu(1, player.getInventory(), generator);
        player.containerMenu = upgrades;
        var drawer = (UpgradesDrawerElement) upgrades.bound.screen().find("upgrades").orElseThrow();
        upgrades.elementStates().set(drawer, UpgradesDrawerElement.OPEN, true);
        var settings = upgrades.bound.screen().find("wireless_settings").orElseThrow();
        var picker = (CustomElement) upgrades.bound.screen().find("upgrade_channel").orElseThrow();
        var tune = new WidgetAction.Context(player, upgrades, picker);
        upgrades.elementStates().sample(generator, player);
        var radar = upgrades.bound.screen().find("working_area").orElseThrow();
        var links = upgrades.bound.screen().find("show_links").orElseThrow();
        var measure = new zone.moddev.mc.lib.gui.layout.LayoutContext(
            zone.moddev.mc.lib.gui.layout.TextMeasure.NONE, upgrades.elementStates());
        var compact = drawer.bodySize(measure);
        require(!upgrades.visible(radar) && !upgrades.visible(links), "An empty drawer hides both overlay buttons");
        require(upgrades.elementStates().get(settings, WirelessSettings.CHANNEL) == -1
            && !AntennaEntity.SELECT_CHANNEL.handler().test(tune, 0), "No channel can be selected before installation");
        var slot = (SlotElement) upgrades.bound.screen().find("upgrades_2").orElseThrow();
        upgrades.setCarried(emitter);
        upgrades.clicked(upgrades.slot(slot).index, 0, ClickType.PICKUP, player);
        var sockets = generator.screenInventory("upgrades");
        require(sockets.getStackInSlot(2).is(WirelessPower.EMITTER_2.get().asItem())
            && !sockets.isItemValid(0, new ItemStack(WirelessPower.EMITTER.get()))
            && !sockets.isItemValid(1, new ItemStack(WirelessPower.RECEIVER.get())),
            "Any general slot accepts the first transmitter and the others reject a second radio");
        for (var dye : DyeColor.values()) {
            require(AntennaEntity.SELECT_CHANNEL.handler().test(tune, dye.getId()), "Retune the installed transmitter");
            upgrades.elementStates().sample(generator, player);
            require(upgrades.elementStates().get(settings, WirelessSettings.CHANNEL) == dye.getId()
                && WirelessPower.channel(sockets.getStackInSlot(2)) == dye, "Synchronize and store channel " + dye);
        }
        require(upgrades.visible(radar) && upgrades.visible(links) && drawer.bodySize(measure)[1] > compact[1],
            "Installing a transmitter expands the drawer to fit its channel and overlay controls");
        checkOverlayLayout(upgrades, picker, radar, links);
        AntennaEntity.SELECT_CHANNEL.handler().test(tune, DyeColor.BLUE.getId());
        upgrades.clicked(upgrades.slot(slot).index, 0, ClickType.PICKUP, player);
        upgrades.elementStates().sample(generator, player);
        require(upgrades.elementStates().get(settings, WirelessSettings.CHANNEL) == -1
            && java.util.Arrays.equals(compact, drawer.bodySize(measure)) && !upgrades.visible(links)
            && WirelessPower.channel(upgrades.getCarried()) == DyeColor.BLUE
            && !AntennaEntity.SELECT_CHANNEL.handler().test(tune, DyeColor.RED.getId()),
            "Removing the tuned item hides the picker and rejects stale channel clicks");
        upgrades.clicked(upgrades.slot(slot).index, 0, ClickType.PICKUP, player);
        player.closeContainer();
        generator.energy.setStored(WirelessPower.BUFFER_CAPACITY);
        var hubPos = pos.east(3);
        level.setBlockAndUpdate(hubPos, WirelessPower.RECEIVER.get().defaultBlockState());
        var hub = (ReceiverEntity) level.getBlockEntity(hubPos);
        var installer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "installer"));
        installer.setGameMode(GameType.SURVIVAL);
        installer.setPos(Vec3.atCenterOf(hubPos));
        var menu = new MachineMenu(2, installer.getInventory(), hub);
        installer.containerMenu = menu;
        require(menu.slots.isEmpty() && menu.bound.screen().find("info").isPresent()
            && hub.screenStatsDrawer() && !hub.screenStats().isEmpty(), "Receiver screen supplies Info and Statistics without inventory");
        var tuner = (CustomElement) menu.bound.screen().find("channel").orElseThrow();
        require(AntennaEntity.SELECT_CHANNEL.handler().test(new WidgetAction.Context(installer, menu, tuner), DyeColor.BLUE.getId())
            && hub.channel() == DyeColor.BLUE, "Tune the placed receiver through its channel picker");
        var ports = (CustomElement) menu.bound.screen().find("ports").orElseThrow();
        var wiring = new WidgetAction.Context(installer, menu, ports);
        int south = Direction.SOUTH.get3DDataValue(), east = Direction.EAST.get3DDataValue();
        require(ReceiverEntity.receiversNeeded(hub.getPortState()) == 1
            && ReceiverEntity.SET_PORT.handler().test(wiring, south | ReceiverEntity.CONNECT)
            && ReceiverEntity.receiversNeeded(hub.getPortState()) == 1, "The placed receiver covers zero or one enabled face");
        installer.getInventory().add(new ItemStack(WirelessPower.RECEIVER_2.get()));
        menu.elementStates().sample(hub, installer);
        require(!menu.elementStates().get(ports, WirelessScreenElements.Ports.HAS_SPARE)
            && !ReceiverEntity.SET_PORT.handler().test(wiring, east | ReceiverEntity.CONNECT),
            "A second face requires a spare of the placed receiver's tier");
        var spare = new ItemStack(WirelessPower.RECEIVER.get(), 2);
        spare.set(WirelessPower.CHANNEL.get(), DyeColor.LIME);
        installer.getInventory().add(spare);
        menu.elementStates().sample(hub, installer);
        require(menu.elementStates().get(ports, WirelessScreenElements.Ports.HAS_SPARE), "The menu sees this viewer's spare");
        int up = Direction.UP.get3DDataValue();
        require(ReceiverEntity.SET_PORT.handler().test(wiring, east | ReceiverEntity.CONNECT)
            && ReceiverEntity.SET_PORT.handler().test(wiring, east | ReceiverEntity.CONNECT)
            && ReceiverEntity.SET_PORT.handler().test(wiring, up | ReceiverEntity.CONNECT)
            && ReceiverEntity.receiversNeeded(hub.getPortState()) == 3
            && installer.getInventory().countItem(WirelessPower.RECEIVER.get().asItem()) == 0, "Three reserved faces cost three receivers");
        menu.elementStates().sample(hub, installer);
        boolean hasSpare = menu.elementStates().get(ports, WirelessScreenElements.Ports.HAS_SPARE);
        int before = hub.getPortState();
        require(!hasSpare && ReceiverEntity.portAction(before, Direction.WEST, hasSpare) == PortAction.MISSING_RECEIVER
            && ReceiverEntity.portAction(before, Direction.EAST, hasSpare) == PortAction.DISCONNECT,
            "Only an unpaid new face warns after spending the last spare");
        require(!ReceiverEntity.SET_PORT.handler().test(wiring, Direction.WEST.get3DDataValue() | ReceiverEntity.CONNECT)
            && hub.getPortState() == before, "Even a stale enable request cannot change a face after the last payment");
        require(ReceiverEntity.SET_PORT.handler().test(wiring, up)
            && ReceiverEntity.SET_PORT.handler().test(wiring, east) && ReceiverEntity.SET_PORT.handler().test(wiring, east)
            && installer.getInventory().countItem(WirelessPower.RECEIVER.get().asItem()) == 2
            && installer.getInventory().items.stream().anyMatch(item -> item.getCount() == 2
                && WirelessPower.channel(item) == DyeColor.LIME), "Release prepaid empty faces and refund the tuned receivers once");
        int top = RelativeFace.TOP.ordinal();
        hub.screenRedstone().mode(top, RedstoneControl.Mode.READ);
        int capacity = WirelessPower.BUFFER_CAPACITY;
        level.setBlockAndUpdate(hubPos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        h.runAfterDelay(4, () -> {
            require(hub.screenRedstone().paused() && generator.energy.stored() == capacity && hub.screenEnergy().stored() == 0,
                "Redstone pauses reception");
            level.removeBlock(hubPos.above(), false);
        });
        h.runAfterDelay(18, () -> {
            require(hub.screenEnergy().stored() == capacity && generator.energy.stored() == 0 && hub.getTotalTransferred() == capacity,
                "The receiver buffers ten ticks of wireless input while waiting for a machine");
            checkGauge((WirelessScreenElements.Buffer) menu.bound.screen().find("buffer").orElseThrow(), hub, 1);
            require(hub.getBlockState().getValue(BlockStateProperties.LIT), "Received power activates the receiver arc");
            bed(h, hubPos.south(), DyeColor.RED);
        });
        h.runAfterDelay(21, () -> {
            var bed = (PlantingBedEntity) level.getBlockEntity(hubPos.south());
            var replica = new GeneratorEntity(pos, generator.getBlockState());
            replica.handleUpdateTag(generator.getUpdateTag(level.registryAccess()), level.registryAccess());
            require(replica.transmitter().channel() == DyeColor.BLUE && replica.transmitter().receivers().equals(Set.of(hubPos))
                && replica.transmitter().workBounds().getXsize() == 33,
                "The generator advertises its receiver endpoint and channel after the drawer is closed");
            require(bed.energy.stored() > 0 && bed.energy.stored() <= 3 * WirelessPower.RATE
                && bed.energy.stored() + hub.screenEnergy().stored() == capacity, "A later machine receives buffered FE at the tier rate");
        });
        h.runAfterDelay(32, () -> {
            require(((PlantingBedEntity) level.getBlockEntity(hubPos.south())).energy.stored() == capacity,
                "The preconfigured face delivers the entire buffer");
            var saved = hub.saveWithFullMetadata(level.registryAccess());
            saved.putString("id", "industrial_overkill:wireless_antenna");
            require(BlockEntity.loadStatic(hubPos, hub.getBlockState(), saved, level.registryAccess()) instanceof ReceiverEntity restored
                && restored.getType() == WirelessPower.RECEIVER_TYPE.get() && restored.channel() == DyeColor.BLUE
                && restored.getPortState() == (1 << south) && restored.getTotalTransferred() == capacity
                && restored.screenRedstone().mode(top) == RedstoneControl.Mode.READ,
                "The legacy antenna type reloads as a receiver with the same channel, wire and redstone settings");
            require(hub.getBlockState().getValue(net.minecraft.world.level.block.PipeBlock.PROPERTY_BY_DIRECTION.get(Direction.SOUTH)),
                "The connected face renders a wire");
            require(!hub.getBlockState().getValue(BlockStateProperties.LIT), "The idle receiver switches its arc off");
            h.succeed();
        });
    }

    private static void checkOverlayLayout(MachineMenu menu, Element picker, Element range, Element links) {
        var layout = menu.layout();
        var grid = layout.bounds(picker);
        var left = layout.bounds(range);
        var right = layout.bounds(links);
        require(left.y() >= grid.bottom() && left.y() == right.y() && left.right() < right.x()
            && Math.abs((left.x() - grid.x()) - (grid.right() - right.right())) <= 1,
            "Range and connections share a centred row below the channel grid");
    }

    private static void checkGauge(WirelessScreenElements.Buffer gauge, AntennaEntity antenna, double expected) {
        var reading = gauge.snapshot(antenna).orElseThrow();
        require((gauge.color() >>> 24) == 255 && gauge.fillRatio(reading.value(), reading.maximum()) == expected,
            "The visible charge bars must show the stored fraction " + expected);
    }

    private static PlantingBedEntity bed(GameTestHelper h, BlockPos pos, DyeColor color) {
        var level = h.getLevel();
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(FarmSupplies.id("not_a_hydroponic_bed")).defaultBlockState());
        var bed = (PlantingBedEntity) level.getBlockEntity(pos);
        var receiver = new ItemStack(WirelessPower.RECEIVER.get());
        receiver.set(WirelessPower.CHANNEL.get(), color);
        var upgrades = bed.items.inventory("upgrades");
        require(upgrades.getSlots() >= 3 && upgrades.insertItem(2, receiver, false).isEmpty()
            && !upgrades.isItemValid(0, receiver) && !upgrades.isItemValid(1, new ItemStack(WirelessPower.EMITTER.get())),
            "The bed accepts one receiver in a general slot and rejects transmitters");
        return bed;
    }
}
