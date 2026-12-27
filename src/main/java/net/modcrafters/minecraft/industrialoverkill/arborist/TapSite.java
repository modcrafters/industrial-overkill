package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;

/** A bounded inspection of both mounting heights on every shaft of one tree. */
record TapSite(int remaining, List<BlockPos> taps, Map<BlockPos, Direction> mounts) {
    static final TapSite UNAVAILABLE = new TapSite(-1, List.of(), Map.of());

    static TapSite inspect(ServerLevel level, BlockPos stump) {
        var bases = SapReserves.bases(level, stump);
        int remaining = SapReserves.remaining(level, bases);
        if (remaining < 0 || !level.getBlockState(stump.below()).is(BlockTags.DIRT)) return UNAVAILABLE;
        var taps = new ArrayList<BlockPos>();
        var mounts = new LinkedHashMap<BlockPos, Direction>();
        for (var base : bases) {
            for (int height = 0; height < 2; height++) {
                var log = base.above(height);
                var wood = level.getBlockState(log);
                if (wood.getBlockHolder().getData(TreeProducts.TAP_TICKS_PER_MB) == null) continue;
                for (var face : Direction.Plane.HORIZONTAL) {
                    var pos = log.relative(face);
                    if (!level.hasChunkAt(pos)) return UNAVAILABLE;
                    var state = level.getBlockState(pos);
                    if (state.is(TreeTapBlock.BLOCK.get()) && state.getValue(TreeTapBlock.FACING) == face) {
                        taps.add(pos);
                    } else if (remaining > 0 && state.isAir()) {
                        var tap = TreeTapBlock.BLOCK.get().defaultBlockState().setValue(TreeTapBlock.FACING, face);
                        var support = TreeTapBlock.support(level, pos, tap);
                        if (support != null && support.root().equals(base)) mounts.put(pos, face);
                    }
                }
            }
        }
        return new TapSite(remaining, taps, mounts);
    }

    boolean readyToCut() { return remaining == 0 && taps.isEmpty(); }
}
