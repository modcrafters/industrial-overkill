package net.modcrafters.minecraft.industrialoverkill.test;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;
import zone.moddev.mc.lib.MMDLib;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.common.item.MMDWrenchItem;
import zone.moddev.mc.lib.common.item.MMDWrenchItem.Mode;

@GameTestHolder("industrial_overkill")
@PrefixGameTestTemplate(false)
public final class WrenchTests {
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;

    private static void click(GameTestHelper h, ServerPlayer player, BlockPos pos, boolean shift) {
        player.setShiftKeyDown(shift);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        h.assertTrue(CommonHooks.onRightClickBlock(player, HAND, pos, hit).isCanceled(),
            "The wrench owns the click before the generator menu opens");
        player.setShiftKeyDown(false);
    }

    @GameTest(template = "gym_empty")
    public static void wrenchModesAndClipboard(GameTestHelper h) {
        var level = h.getLevel();
        var first = h.absolutePos(new BlockPos(2, 2, 2));
        var second = first.east(2);
        var block = OmnivorousGenerator.BLOCK.get();
        level.setBlockAndUpdate(first, block.defaultBlockState());
        level.setBlockAndUpdate(second, block.defaultBlockState());
        var source = (GeneratorEntity) level.getBlockEntity(first);
        var target = (GeneratorEntity) level.getBlockEntity(second);
        var player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(first.above()));
        var wrench = new ItemStack(MMDLib.MMD_WRENCH.get());
        player.setItemInHand(HAND, wrench);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.PICKUP, "Default pickup mode");
        click(h, player, first, true);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.ROTATE, "Shift-click selects rotation");
        var front = source.facing();
        click(h, player, first, false);
        h.assertTrue(source.facing() == front.getClockWise(), "Rotate the existing machine");
        player.setShiftKeyDown(true);
        wrench.getItem().use(level, player, HAND);
        player.setShiftKeyDown(false);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.COPY, "Shift-click in air selects copy");
        var input = source.screenAutomation().group(source.screenAutomation().index("fuel")).sides();
        var output = target.screenAutomation().group(target.screenAutomation().index("fuel")).sides();
        input.set(RelativeFace.LEFT, IoMode.DISABLED);
        source.energy.setStored(100);
        click(h, player, first, false);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.PASTE, "Successful copy selects paste");
        input.set(RelativeFace.LEFT, IoMode.INPUT);
        for (int i = 0; i < 2; i++) {
            output.set(RelativeFace.LEFT, IoMode.INPUT);
            click(h, player, second, false);
            h.assertTrue(output.get(RelativeFace.LEFT) == IoMode.DISABLED && target.energy.stored() == 0,
                "Repeated paste restores relative sides without transferring energy");
        }
        click(h, player, second, true);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.PICKUP, "Mode wraps to pickup");
        click(h, player, second, false);
        h.assertTrue(level.isEmptyBlock(second) && player.getInventory().countItem(block.asItem()) == 1,
            "Pickup returns the generator once");
        h.succeed();
    }
}
