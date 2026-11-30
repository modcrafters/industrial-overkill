package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("industrial_overkill_agri")
@PrefixGameTestTemplate(false)
public final class TreePlanTests {
    @GameTest(template = "gym_empty")
    public static void newGrowthProtectsLeavesBeforeTheirDistanceUpdates(GameTestHelper h) {
        var level = h.getLevel();
        var tip = h.absolutePos(new BlockPos(1, 3, 3));
        var leaf = Blocks.OAK_LEAVES.defaultBlockState();
        level.setBlockAndUpdate(tip, leaf);
        for (int x = 1; x < 6; x++) level.setBlockAndUpdate(tip.east(x), Blocks.BIRCH_LEAVES.defaultBlockState());
        var oak = TreeProducts.forDecayingLeaf(level.getBlockState(tip));
        h.assertTrue(oak != null && oak.detached(level, tip), "The unsupported crown is eligible for collection");
        level.setBlockAndUpdate(tip.east(6), Blocks.BIRCH_LOG.defaultBlockState());
        h.assertTrue(!oak.detached(level, tip), "A new log six steps away protects the leaf immediately");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void concurrentCutsDivideSharedLeavesAndBranches(GameTestHelper h) {
        var level = h.getLevel();
        var west = h.absolutePos(new BlockPos(2, 3, 3));
        var east = west.east(2);
        var log = Blocks.BIRCH_LOG.defaultBlockState();
        for (var root : List.of(west, east)) {
            level.setBlockAndUpdate(root.below(), Blocks.DIRT.defaultBlockState());
            for (int y = 0; y < 3; y++) level.setBlockAndUpdate(root.above(y), log);
        }
        var branch = west.east().above(3);
        var shared = west.east().above();
        var leaf = Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1);
        level.setBlockAndUpdate(branch, log);
        level.setBlockAndUpdate(shared, leaf);
        level.setBlockAndUpdate(shared.north(), leaf.setValue(LeavesBlock.DISTANCE, 2));
        level.setBlockAndUpdate(west.west().above(), leaf);
        level.setBlockAndUpdate(east.east().above(), leaf);
        var oak = east.east(2);
        level.setBlockAndUpdate(oak.below(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(oak, Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(oak.above(), Blocks.OAK_LOG.defaultBlockState());

        var birch = TreeProducts.forLog(log).getFirst();
        var westPlan = birch.plan(level, west).blocks();
        var eastPlan = birch.plan(level, east).blocks();
        for (var pos : List.of(shared, shared.north(), branch))
            h.assertTrue(westPlan.contains(pos) != eastPlan.contains(pos), "Exactly one rig harvests the shared block at " + pos);
        h.assertTrue(westPlan.contains(west.west().above()) && !eastPlan.contains(west.west().above())
            && eastPlan.contains(east.east().above()) && !westPlan.contains(east.east().above()),
            "Each birch keeps its own leaves, including the one touching an oak log");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void combinedLimitCountsLogsAndLeaves(GameTestHelper h) {
        var level = h.getLevel();
        var root = h.absolutePos(new BlockPos(3, 3, 3));
        var log = Blocks.DARK_OAK_LOG.defaultBlockState();
        for (var base : BlockPos.betweenClosed(root, root.east().south())) {
            level.setBlockAndUpdate(base.below(), Blocks.DIRT.defaultBlockState());
            for (int y = 0; y < 128; y++) level.setBlockAndUpdate(base.above(y), log);
        }
        var kind = TreeProducts.forLog(log).getFirst();
        var crown = root.above(128);
        level.setBlockAndUpdate(crown, Blocks.DARK_OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        h.assertTrue(kind.plan(level, root).blocks().isEmpty(), "Skip a 513-block tree before any cutting");
        level.removeBlock(crown, false);
        h.assertTrue(kind.plan(level, root).blocks().size() == 512, "Accept a 512-block tree");
        h.succeed();
    }
}
