package net.modcrafters.minecraft.industrialoverkill.arborist;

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
