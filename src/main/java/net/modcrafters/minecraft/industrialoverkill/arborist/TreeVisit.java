package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A collecting visit follows one vertical trunk and the products attached to it. */
record TreeVisit(BlockPos root, List<BlockPos> taps, List<BlockPos> fruits) {
    static boolean trunk(BlockState state) {
        return state.is(BlockTags.LOGS) || state.getBlockHolder().getData(TreeProducts.SAP) != null;
    }

    static BlockPos root(Level level, BlockPos log) {
        var block = level.getBlockState(log).getBlock();
        while (!level.isOutsideBuildHeight(log.below()) && level.getBlockState(log.below()).is(block)) log = log.below();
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

    static TreeVisit inspect(Level level, BlockPos root, AABB bounds) {
        var taps = new ArrayList<BlockPos>();
        var fruits = new ArrayList<BlockPos>();
        var base = level.getBlockState(root);
        if (!trunk(base)) return new TreeVisit(root, List.of(), ripe(base) ? List.of(root) : List.of());
        var wood = base.getBlock();
        boolean rooted = level.getBlockState(root.below()).is(BlockTags.DIRT);
        for (var log = root; bounds.contains(Vec3.atCenterOf(log)) && level.getBlockState(log).is(wood); log = log.above()) {
            var state = level.getBlockState(log);
            if (rooted && state.getBlockHolder().getData(TreeProducts.SAP) != null) taps.add(log);
            if (ripe(state)) fruits.add(log);
            for (var side : Direction.Plane.HORIZONTAL) {
                var pos = log.relative(side);
                if (!bounds.contains(Vec3.atCenterOf(pos)) || !level.hasChunkAt(pos)) continue;
                var product = level.getBlockState(pos);
                if (ripe(product) && attached(product, side)) fruits.add(pos);
            }
        }
        return new TreeVisit(root, taps, fruits);
    }

    private static boolean attached(BlockState state, Direction fromLog) {
        return !(state.getBlock() instanceof CocoaBlock) || state.getValue(CocoaBlock.FACING) == fromLog.getOpposite();
    }

    static boolean ripe(BlockState state) {
        var rule = state.getBlockHolder().getData(TreeProducts.FRUIT);
        return rule != null && rule.pick(state) != null;
    }
}
