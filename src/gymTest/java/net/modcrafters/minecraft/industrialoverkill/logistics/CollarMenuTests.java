package net.modcrafters.minecraft.industrialoverkill.logistics;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.gui.drawer.BuiltinDrawers;

@GameTestHolder(IndustrialOverkill.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CollarMenuTests {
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
