package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Straight, single-trunk orchard trees. Never flood-fill an entire connected forest. */
enum OrchardTree {
    OAK(Blocks.OAK_LOG, Blocks.OAK_LEAVES, Blocks.OAK_SAPLING),
    BIRCH(Blocks.BIRCH_LOG, Blocks.BIRCH_LEAVES, Blocks.BIRCH_SAPLING);

    final Block log, leaves, sapling;
    OrchardTree(Block log, Block leaves, Block sapling) {
        this.log = log;
        this.leaves = leaves;
        this.sapling = sapling;
    }

    static OrchardTree at(BlockState state) {
        for (var tree : values()) if (state.is(tree.log)) return tree;
        return null;
    }

    boolean trunk(BlockState state) {
        return state.is(log) && state.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Y;
    }

    boolean canopy(BlockState state) {
        return state.is(leaves) && !state.getValue(LeavesBlock.PERSISTENT);
    }

    List<BlockPos> plan(Level level, BlockPos root, AABB bounds) {
        if (!level.getBlockState(root.below()).is(BlockTags.DIRT)) return List.of();
        var logs = new ArrayList<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        for (var pos = root; trunk(level.getBlockState(pos)); pos = pos.above()) {
            if (logs.size() >= 12 || !bounds.contains(Vec3.atCenterOf(pos))) return List.of();
            for (var side : Direction.Plane.HORIZONTAL) {
                var neighbor = pos.relative(side);
                if (!level.hasChunkAt(neighbor) || level.getBlockState(neighbor).is(BlockTags.LOGS)) return List.of();
            }
            logs.add(pos);
            queue.add(pos);
        }
        var crown = new LinkedHashSet<BlockPos>();
        while (!queue.isEmpty()) {
            var pos = queue.removeFirst();
            var state = level.getBlockState(pos);
            int distance = state.is(log) ? 0 : state.getValue(LeavesBlock.DISTANCE);
            for (var face : Direction.values()) {
                var neighbor = pos.relative(face);
                if (crown.contains(neighbor) || !level.hasChunkAt(neighbor)) continue;
                var leaf = level.getBlockState(neighbor);
                if (!canopy(leaf) || leaf.getValue(LeavesBlock.DISTANCE) != distance + 1) continue;
                if (!bounds.contains(Vec3.atCenterOf(neighbor))
                    || !supportedByTree(level, neighbor, distance, logs, crown)) continue;
                if (crown.size() >= 180) return List.of();
                crown.add(neighbor);
                queue.add(neighbor);
            }
        }
        // Nearby felling can leave a bare shaft. A lone bare log is ambiguous.
        if (logs.isEmpty() || (logs.size() == 1 && crown.isEmpty())) return List.of();
        var result = new ArrayList<>(crown);
        result.sort(Comparator.comparingInt((BlockPos p) -> level.getBlockState(p).getValue(LeavesBlock.DISTANCE)).reversed());
        result.addAll(logs.reversed());
        return List.copyOf(result);
    }

    // The breadth-first walk has classified the whole previous distance layer.
    // A shortest path to a different trunk means this leaf should stay with it.
    private boolean supportedByTree(Level level, BlockPos leaf, int previousDistance, List<BlockPos> logs, Set<BlockPos> crown) {
        for (var face : Direction.values()) {
            var pos = leaf.relative(face);
            if (!level.hasChunkAt(pos)) return false;
            var state = level.getBlockState(pos);
            if (previousDistance == 0) {
                if (state.is(BlockTags.LOGS) && !logs.contains(pos)) return false;
            } else if (state.hasProperty(BlockStateProperties.DISTANCE)
                && state.getValue(BlockStateProperties.DISTANCE) == previousDistance && !crown.contains(pos)) return false;
        }
        return true;
    }
}
