package net.modcrafters.minecraft.industrialoverkill.test;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.logistics.LogisticsPipeBlock;
import net.modcrafters.minecraft.industrialoverkill.logistics.LogisticsPipeBlock.Connection;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;

@GameTestHolder(IndustrialOverkill.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LogisticsPipeTests {
    @GameTest(template = "gym_empty")
    public static void junctionConnectsBothWaysAndClosesRemovedBranch(GameTestHelper h) {
        var level = h.getLevel();
        var center = h.absolutePos(new BlockPos(2, 2, 2));
        var pipe = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        for (var side : Direction.values()) {
            level.setBlockAndUpdate(center.relative(side), pipe.defaultBlockState());
        }
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(center), Direction.UP, center.below(), false);
        var context = new BlockPlaceContext(level, null, InteractionHand.MAIN_HAND, new ItemStack(pipe), hit);
        level.setBlockAndUpdate(center, pipe.getStateForPlacement(context));
        for (var side : Direction.values()) {
            var neighbor = level.getBlockState(center.relative(side));
            h.assertTrue(LogisticsPipeBlock.connection(level.getBlockState(center), side) == Connection.PIPE,
                "New junction connects to " + side);
            h.assertTrue(LogisticsPipeBlock.connection(neighbor, side.getOpposite()) == Connection.PIPE,
                "Existing pipe connects back from " + side);
        }
        level.setBlockAndUpdate(center.above(), Blocks.STONE.defaultBlockState());
        var junction = level.getBlockState(center);
        h.assertTrue(LogisticsPipeBlock.connection(junction, Direction.UP) == Connection.CLOSED
            && LogisticsPipeBlock.connection(junction, Direction.DOWN) == Connection.PIPE,
            "Replacing the top pipe closes only the top branch");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void collarsFollowMachinePlacementAndRemoval(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        var pipe = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        level.setBlockAndUpdate(pos.below(), OmnivorousGenerator.BLOCK.get().defaultBlockState());
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        var context = new BlockPlaceContext(level, null, InteractionHand.MAIN_HAND, new ItemStack(pipe), hit);
        level.setBlockAndUpdate(pos, pipe.getStateForPlacement(context));
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        var state = level.getBlockState(pos);
        h.assertTrue(LogisticsPipeBlock.connection(state, Direction.DOWN) == Connection.MACHINE,
            "A pipe placed on a generator has a bottom collar");
        h.assertTrue(LogisticsPipeBlock.connection(state, Direction.EAST) == Connection.MACHINE,
            "Adding an adjacent vanilla inventory creates a side collar");
        h.assertTrue(state.getShape(level, pos).bounds().maxX == 1, "Collar reaches the barrel");
        level.setBlockAndUpdate(pos.east(), Blocks.AIR.defaultBlockState());
        var remaining = level.getBlockState(pos);
        h.assertTrue(LogisticsPipeBlock.connection(remaining, Direction.EAST) == Connection.CLOSED
            && remaining.getShape(level, pos).bounds().maxX == 12.5 / 16,
            "Removing the barrel leaves only the width of the bottom flange");
        h.succeed();
    }
}
