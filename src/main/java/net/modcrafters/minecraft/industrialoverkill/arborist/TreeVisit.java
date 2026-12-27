package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;

/** A collecting visit follows one vertical trunk and the products attached to it. */
record TreeVisit(BlockPos root, List<BlockPos> bareLogs, List<BlockPos> taps, List<BlockPos> fruits) {
    static boolean trunk(BlockState state) {
        return state.is(BlockTags.LOGS) || !TreeProducts.forLog(state).isEmpty()
            || state.getBlockHolder().getData(TreeProducts.TAP_TICKS_PER_MB) != null;
    }

    private static boolean sameWood(BlockState base, BlockState other) {
        return other.is(base.getBlock()) || TreeProducts.forLog(base).stream().anyMatch(tree -> tree.trunk(other));
    }

    static BlockPos root(Level level, BlockPos log) {
        var block = level.getBlockState(log);
        while (!level.isOutsideBuildHeight(log.below()) && sameWood(block, level.getBlockState(log.below()))) log = log.below();
        return log;
    }

    static BlockPos collectingRoot(Level level, BlockPos pos, BlockState state) {
        if (trunk(state)) return root(level, pos);
        if (!ripe(state)) return null;
        for (var side : Direction.Plane.HORIZONTAL) {
            var support = pos.relative(side);
            if (level.hasChunkAt(support) && attached(state, side.getOpposite()) && trunk(level.getBlockState(support)))
                return root(level, support);
        }
        // A standalone fruit-bearing block supplied by a pack remains a single-source visit.
        return pos;
    }

    static TreeVisit inspect(Level level, BlockPos root) {
        var bareLogs = new ArrayList<BlockPos>();
        var taps = new ArrayList<BlockPos>();
        var fruits = new ArrayList<BlockPos>();
        var base = level.getBlockState(root);
        if (!trunk(base)) return new TreeVisit(root, List.of(), List.of(), ripe(base) ? List.of(root) : List.of());
        boolean bareBirch = base.is(Blocks.BIRCH_LOG) && (level.getBlockState(root.below()).is(BlockTags.DIRT)
            || TreeProducts.forLog(base).stream().anyMatch(tree -> tree.rooted(level, root)));
        for (int height = 0; height < OrchardTree.MAX_TREE_BLOCKS; height++) {
            var log = root.above(height);
            if (level.isOutsideBuildHeight(log) || !sameWood(base, level.getBlockState(log))) break;
            var state = level.getBlockState(log);
            if (bareBirch && state.is(Blocks.BIRCH_LOG) && state.getBlockHolder().getData(TreeProducts.SAP) != null)
                bareLogs.add(log);
            if (ripe(state)) fruits.add(log);
            for (var side : Direction.Plane.HORIZONTAL) {
                var pos = log.relative(side);
                if (!level.hasChunkAt(pos)) {
                    // A tap on an unloaded face must not enable a second, bare-log harvest.
                    if (height < 2) bareBirch = false;
                    continue;
                }
                var product = level.getBlockState(pos);
                if (height < 2 && product.getBlock() instanceof TreeTapBlock
                        && product.getValue(TreeTapBlock.FACING) == side && product.canSurvive(level, pos))
                    taps.add(pos);
                if (ripe(product) && attached(product, side)) fruits.add(pos);
            }
        }
        return new TreeVisit(root, bareBirch && taps.isEmpty() ? bareLogs : List.of(), taps, fruits);
    }

    private static boolean attached(BlockState state, Direction fromLog) {
        return !(state.getBlock() instanceof CocoaBlock) || state.getValue(CocoaBlock.FACING) == fromLog.getOpposite();
    }

    static boolean ripe(BlockState state) {
        var rule = state.getBlockHolder().getData(TreeProducts.FRUIT);
        return rule != null && rule.pick(state) != null;
    }

    static boolean readyHive(Level level, BlockPos pos, BlockState state) {
        return state.getBlock() instanceof BeehiveBlock && state.getValue(BeehiveBlock.HONEY_LEVEL) == BeehiveBlock.MAX_HONEY_LEVELS
            && CampfireBlock.isSmokeyPos(level, pos);
    }

    static Set<BlockPos> attachedHives(Level level, BlockPos root) {
        var hives = new LinkedHashSet<BlockPos>();
        for (var kind : TreeProducts.forLog(level.getBlockState(root))) {
            var plan = kind.plan(level, root);
            for (var log : plan.blocks().subList(plan.leaves(), plan.blocks().size())) {
                for (var face : Direction.values()) {
                    var pos = log.relative(face);
                    if (level.hasChunkAt(pos) && readyHive(level, pos, level.getBlockState(pos))) hives.add(pos);
                }
            }
        }
        return hives;
    }
}
