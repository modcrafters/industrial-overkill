package net.modcrafters.minecraft.industrialoverkill.logistics;

import net.neoforged.neoforge.items.ItemStackHandler;
import zone.moddev.mc.lib.api.capabilities.SideConfig;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import java.util.List;
import zone.moddev.mc.lib.common.item.BasicTransferModules;
import zone.moddev.mc.lib.common.item.BasicFilterItem;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.gui.runtime.AddonSession;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.gui.drawer.BuiltinDrawers;

@GameTestHolder(IndustrialOverkill.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CollarMenuTests {
    @GameTest(template = "gym_empty")
    public static void collarUsesOnlyTheConnectedAccessPoint(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var pipe = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        level.setBlockAndUpdate(pos, pipe.defaultBlockState());
        var collar = CollarEntity.menuHost(level, pos);
        var base = pos.east().below();
        level.setBlockAndUpdate(base, Blocks.BARREL.defaultBlockState());
        var storage = new ItemStackHandler(1);
        var main = new ResourceGroup<>("cargo", Component.literal("Cargo"), 0, ResourceType.ITEMS,
            IoMode.BOTH, List.of(0), List.of(), new SideConfig(IoMode.BOTH)).bind(() -> Direction.NORTH, side -> storage);
        var top = new ResourceGroup<>("dock", main.name(), 0, ResourceType.ITEMS, IoMode.INPUT,
            List.of(0), List.of(), new SideConfig(IoMode.INPUT)).endpoint("dock", main.id())
            .location(base::above, () -> true).bind(() -> Direction.NORTH, side -> storage);
        var inventory = new AutomationInventory(level.getBlockEntity(base), List.of(main, top));
        var endpoint = new CollarMenu.Endpoint(null, inventory, List.of(top), true, true);
        h.assertTrue(endpoint.index(0) == 1, "The first visible row maps to the extension's slots");
        var ports = new java.util.ArrayList<PipePort>();
        PipePort.resolve(level, collar, Direction.EAST, inventory, 0, ports);
        PipePort.resolve(level, collar, Direction.EAST, inventory, 1, ports);
        h.assertTrue(ports.size() == 1 && ports.getFirst().group() == top
            && ports.getFirst().storagePosition().equals(base) && ports.getFirst().address().target().equals(base.above()),
            "Route to the dock and reserve against its controller");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void installedFiltersKeepTheCollarAndCursor(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var pipe = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        level.setBlockAndUpdate(pos, pipe.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var inventory = collar.configuration(Direction.EAST);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(pos.getX(), pos.getY(), pos.getZ());
        var menu = new CollarMenu(1, player.getInventory(), collar, Direction.EAST, collar.endpoints(player), 1L);
        player.containerMenu = menu;
        var filter = (BasicFilterItem) BuiltInRegistries.ITEM.get(ResourceLocation.parse("mmdlib:basic_item_filter"));
        inventory.slots().setStackInSlot(0, new ItemStack(filter));
        inventory.slots().setStackInSlot(1, new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.ITEM_PULLER.type())));
        int child = AutomationInventory.filterSlot(0, 1);
        inventory.slots().setStackInSlot(child, PipeTransferTests.colour(h, DyeColor.BLACK, new ItemStack(Items.COAL)));
        h.assertTrue(menu.openAddon(player, menu.module(child).index), "Open the Tier 1 filter palette");
        int picker = (int) menu.addonIdentity();
        h.assertTrue(menu.addonButton(1) == null && menu.addonButton(3) == null
            && menu.addonButton(child).colour() == (0xff000000 | DyeColor.BLACK.getTextureDiffuseColor()), "Only configured slots expose their own button style");
        h.assertTrue(!menu.editAddon(player, new AddonSession.Edit(picker, "channel", 16, ""))
            && !menu.editAddon(player, new AddonSession.Edit(picker, "invalid", 0, "")), "Reject invalid colours and unknown controls");
        for (var dye : DyeColor.values())
            h.assertTrue(menu.editAddon(player, new AddonSession.Edit(picker, "channel", dye.getId(), ""))
                && inventory.filter(0, 1).getCapability(PipeModule.CHANNEL) == dye
                && menu.addonButton(child).colour() == (0xff000000 | dye.getTextureDiffuseColor()), "Direct selection of " + dye);
        h.assertTrue(menu.editAddon(player, new AddonSession.Edit(picker, "channel", DyeColor.GREEN.getId(), ""))
            && menu.editAddon(player, new AddonSession.Edit(picker, "", 0, ""))
            && !menu.editAddon(player, new AddonSession.Edit(picker, "channel", 0, ""))
            && inventory.filter(0, 1).getCapability(PipeModule.CHANNEL) == DyeColor.GREEN, "Back expires the picker and preserves the attached filter");
        var puller = inventory.addon(0, 1);
        inventory.slots().setStackInSlot(2, puller.copy());
        var channel = Component.translatable("io.pipe.channel", Component.translatable("color.minecraft.green")
            .withStyle(style -> style.withColor(DyeColor.GREEN.getTextureDiffuseColor() & 0xffffff)));
        var baseLines = new java.util.ArrayList<Component>();
        puller.getItem().appendHoverText(puller, Item.TooltipContext.EMPTY, baseLines, TooltipFlag.Default.NORMAL);
        h.assertTrue(baseLines.isEmpty(), "The basic puller has no channel settings");
        menu.setCarried(new ItemStack(Items.COAL, 12));
        for (int local : new int[]{0, child}) {
            h.assertTrue(menu.openAddon(player, menu.module(local).index), "Configure either row");
            int token = (int) menu.addonIdentity();
            h.assertTrue(menu.editAddon(player, new AddonSession.Edit(token, "samples", 0, "sample"))
                && filter.matches(inventory.slots().getStackInSlot(local), menu.getCarried(), level.registryAccess())
                && menu.getCarried().getCount() == 12, "Ghost samples use the original cursor");
            if (local == child) {
                var lines = menu.module(1).getItem().getTooltipLines(Item.TooltipContext.EMPTY, player, TooltipFlag.Default.NORMAL);
                int at = lines.indexOf(channel);
                var rule = filter.ruleLine(inventory.filter(0, 1));
                h.assertTrue(at >= 0 && at + 1 < lines.size() && lines.get(at + 1).equals(rule),
                    "The installed puller shows its own filter rule directly under the channel");
                h.assertTrue(!menu.module(2).getItem().getTooltipLines(Item.TooltipContext.EMPTY, player, TooltipFlag.Default.NORMAL)
                    .contains(rule), "An identical puller in another column does not inherit the rule");
            }
            h.assertTrue(menu.editAddon(player, new AddonSession.Edit(token, "", 0, "")) && menu.editingAddon().isEmpty()
                && player.containerMenu == menu && menu.side() == Direction.EAST && menu.selected() == 0,
                "Back preserves the same menu and selection");
            h.assertTrue(menu.openAddon(player, menu.module(local).index), "Reopen the same column");
            int reopened = (int) menu.addonIdentity();
            h.assertTrue(!menu.editAddon(player, new AddonSession.Edit(token, "deny", 0, "")), "Previous dialog has expired");
            inventory.slots().setStackInSlot(local, new ItemStack(filter));
            h.assertTrue(!menu.editAddon(player, new AddonSession.Edit(reopened, "deny", 0, "")), "Replacement invalidates the edit");
            menu.broadcastChanges();
            h.assertTrue(menu.editingAddon().isEmpty(), "Replacement closes the overlay");
        }
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void machineGroupsAreSharedAndChestSettingsBelongToEachCollar(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        var pipe = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        level.setBlockAndUpdate(pos, pipe.defaultBlockState());
        level.setBlockAndUpdate(pos.below(), OmnivorousGenerator.BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.CHEST.defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.CHEST.defaultBlockState());
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(pos.getX(), pos.getY(), pos.getZ());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        var generator = (GeneratorEntity) level.getBlockEntity(pos.below());
        var shared = collar.configuration(Direction.DOWN);
        h.assertTrue(shared == generator.screenAutomation() && generator.screenAutomationAddons(),
            "The collar edits the generator side drawer's actual add-on inventory");
        var machine = new CollarMenu(1, player.getInventory(), collar, Direction.DOWN, collar.endpoints(player), 1L);
        var drawers = machine.layout().drawers().stream().map(BuiltinDrawers::featureType).toList();
        h.assertTrue(machine.bound.screen().playerInventory() && !machine.playerSlotElements().isEmpty()
            && drawers.containsAll(java.util.List.of(BuiltinDrawers.INFO, BuiltinDrawers.STATS,
                BuiltinDrawers.CURIOS, BuiltinDrawers.BACKPACK)) && !drawers.contains(BuiltinDrawers.SIDES),
            "The machine screen keeps its inventory and drawers with a single central side editor");
        h.assertTrue(machine.mode(Direction.DOWN) == IoMode.INPUT && machine.mode(Direction.EAST) == IoMode.BOTH
            && !machine.available(Direction.UP), "Each face reports its own mode and unconnected faces are unavailable");
        var fuelSlot = machine.module(0);
        var body = machine.layout().bounds(machine.bound.screen().find("connection").orElseThrow());
        h.assertTrue(body.contains(fuelSlot.x, fuelSlot.y), "Add-ons are inside the central editor");
        h.assertTrue(machine.configure(player, CollarMenu.CYCLE + IoMode.INPUT.ordinal())
            && shared.group(0).mode(Direction.UP) == IoMode.DISABLED
            && shared.group(0).mode(Direction.DOWN) == IoMode.INPUT, "Only the touching face changes");
        h.assertTrue(machine.configure(player, CollarMenu.SELECT + 1) && machine.group() == shared.group(1)
            && !fuelSlot.isActive() && machine.module(0).isActive(), "Slot selection follows the group");

        var east = collar.configuration(Direction.EAST);
        var west = collar.configuration(Direction.WEST);
        var outputSlot = machine.module(0);
        h.assertTrue(!machine.configure(player, CollarMenu.selectFace(Direction.UP))
            && machine.side() == Direction.DOWN, "An empty face cannot become the active endpoint");
        h.assertTrue(machine.configure(player, CollarMenu.selectFace(Direction.EAST))
            && machine.side() == Direction.EAST && !outputSlot.isActive() && machine.module(0).isActive(),
            "Switching endpoints in one menu replaces the active add-on slots");
        h.assertTrue(east != west && !machine.shared() && machine.groups().size() == 1 && machine.selected() == 0,
            "Chest collars own separate item groups");
        h.assertTrue(machine.configure(player, CollarMenu.CYCLE + IoMode.BOTH.ordinal())
            && machine.configure(player, CollarMenu.HIGHER), "The chest accepts mode and priority changes");
        h.assertTrue(LogisticsPipeBlock.connection(level.getBlockState(pos), Direction.EAST)
            == LogisticsPipeBlock.Connection.DISABLED && machine.stillValid(player) && collar.configuration(Direction.EAST) == east,
            "Disabling a chest hides its connector and preserves the editable inventory");
        h.assertTrue(machine.configure(player, CollarMenu.REVERSE + IoMode.DISABLED.ordinal())
            && LogisticsPipeBlock.connection(level.getBlockState(pos), Direction.EAST) == LogisticsPipeBlock.Connection.MACHINE
            && machine.priority() == 1 && machine.configure(player, CollarMenu.CYCLE + IoMode.BOTH.ordinal()),
            "The hidden face can be re-enabled in place without losing its priority");
        h.assertTrue(machine.configure(player, CollarMenu.selectFace(Direction.WEST))
            && machine.priority() == 0 && machine.mode() == IoMode.BOTH, "The other chest is untouched");
        h.assertTrue(machine.configure(player, CollarMenu.selectFace(Direction.DOWN))
            && machine.shared() && machine.group() == shared.group(1) && outputSlot.isActive(),
            "Returning to the generator restores its resource selection");
        h.assertTrue(machine.mode(Direction.DOWN) == IoMode.OUTPUT && machine.mode(Direction.WEST) == IoMode.BOTH
            && machine.mode(Direction.EAST) == IoMode.DISABLED && machine.available(Direction.EAST),
            "Inactive faces retain their own overlays and disabled is distinct from unavailable");
        h.assertTrue(machine.configure(player, CollarMenu.REVERSE + IoMode.OUTPUT.ordinal())
            && machine.mode(Direction.DOWN) == IoMode.DISABLED && machine.mode(Direction.WEST) == IoMode.BOTH,
            "Reverse cycling honors the selected output group without changing other faces");
        shared.group(1).cycle(zone.moddev.mc.lib.api.capabilities.RelativeFace.TOP, IoMode.DISABLED, false);
        machine.broadcastChanges();
        h.assertTrue(machine.mode(Direction.DOWN) == IoMode.OUTPUT, "External side edits refresh the overlay");
        var saved = collar.saveWithoutMetadata(level.registryAccess());
        collar.loadWithComponents(saved, level.registryAccess());
        h.assertTrue(!machine.stillValid(player), "Reload invalidates menus bound to detached storage");
        h.assertTrue(collar.configuration(Direction.EAST).group(0).mode(Direction.WEST) == IoMode.DISABLED
            && collar.configuration(Direction.WEST).group(0).mode(Direction.EAST) == IoMode.BOTH
            && collar.priority(Direction.EAST) == 1 && collar.priority(Direction.WEST) == 0,
            "Reload preserves settings independently for each collar");
        var reopened = new CollarMenu(2, player.getInventory(), collar, Direction.EAST, collar.endpoints(player), 2L);
        h.assertTrue(reopened.side() == Direction.EAST && reopened.priority() == 1, "Open on the clicked collar");
        level.setBlockAndUpdate(pos.below(), Blocks.AIR.defaultBlockState());
        h.assertTrue(!reopened.stillValid(player), "Removing an inactive target invalidates its slots");
        h.succeed();
    }
}
