package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

record OrchardTree(ResourceLocation id, Block sapling, TreeProducts.Timber timber) {
    private static final int MAX_LOGS = 512, MAX_LEAVES = 2048, LEAF_REACH = 6;

    boolean trunk(BlockState state) { return state.is(timber.logs()); }

    boolean canopy(BlockState state) {
        return state.is(timber.leaves()) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(false);
    }

    boolean rooted(Level level, BlockPos pos) {
        var soil = level.getBlockState(pos.below());
        return !trunk(soil) && (soil.is(BlockTags.DIRT) || (!soil.isAir() && sapling.defaultBlockState().canSurvive(level, pos)));
    }

    private Set<BlockPos> bases(Level level, BlockPos root, AABB bounds) {
        if (timber.wideTrunk()) {
            for (int x = -1; x <= 0; x++) for (int z = -1; z <= 0; z++) {
                var corner = root.offset(x, 0, z);
                var square = Set.of(corner, corner.east(), corner.south(), corner.east().south());
                if (square.stream().allMatch(p -> bounds.contains(Vec3.atCenterOf(p)) && level.hasChunkAt(p)
                    && trunk(level.getBlockState(p)) && rooted(level, p))) return square;
            }
        }
        return Set.of(root);
    }

    boolean plantingSite(Level level, BlockPos pos, BlockPos root) {
        return pos.equals(root) || timber.wideTrunk() && pos.getY() == root.getY()
            && Math.abs(pos.getX() - root.getX()) <= 1 && Math.abs(pos.getZ() - root.getZ()) <= 1
            && level.hasChunkAt(pos) && trunk(level.getBlockState(pos)) && rooted(level, pos);
    }

    record Plan(List<BlockPos> blocks, int leaves) {
        static final Plan EMPTY = new Plan(List.of(), 0);
    }

    Plan plan(Level level, BlockPos root, AABB bounds) {
        if (!rooted(level, root)) return Plan.EMPTY;
        var bases = bases(level, root, bounds);
        var connected = new LinkedHashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        connected.add(root);
        queue.add(root);
        while (!queue.isEmpty()) {
            for (var p : neighbors(queue.removeFirst())) {
                if (!bounds.contains(Vec3.atCenterOf(p)) || connected.contains(p) || !level.hasChunkAt(p)
                    || !trunk(level.getBlockState(p))) continue;
                if (connected.size() == MAX_LOGS) return Plan.EMPTY;
                connected.add(p);
                queue.add(p);
            }
        }

        // Vertical shafts belong to their own rooted bases. Split any touching branches at the watershed.
        var ours = new HashSet<BlockPos>();
        var others = new HashSet<BlockPos>();
        for (var p : connected) {
            if (!rooted(level, p)) continue;
            var shaft = bases.contains(p) ? ours : others;
            for (var log = p; connected.contains(log); log = log.above()) shaft.add(log);
        }
        var logs = owned(connected, ours, others, OrchardTree::neighbors);
        if (!logs.contains(root)) return Plan.EMPTY;
        var depth = new HashMap<BlockPos, Integer>();
        var competing = new HashSet<BlockPos>();
        var edge = new HashSet<BlockPos>();
        for (var log : logs) {
            depth.put(log, 0);
            queue.add(log);
        }
        while (!queue.isEmpty()) {
            var at = queue.removeFirst();
            int distance = depth.get(at);
            for (var p : faces(at)) {
                if (!level.hasChunkAt(p)) continue;
                var state = level.getBlockState(p);
                if (distance > 0 && !logs.contains(p) && (state.is(BlockTags.LOGS) || !TreeProducts.forLog(state).isEmpty())) {
                    competing.add(at);
                }
                if (distance >= LEAF_REACH || depth.containsKey(p) || !bounds.contains(Vec3.atCenterOf(p)) || !canopy(state)) continue;
                int next = distance + 1;
                if (state.getOptionalValue(BlockStateProperties.DISTANCE).orElse(next) < next) continue;
                if (depth.size() - logs.size() >= MAX_LEAVES) return Plan.EMPTY;
                depth.put(p, next);
                if (next == 1) edge.add(p);
                queue.add(p);
            }
        }
        depth.keySet().removeAll(logs);
        var leaves = owned(depth.keySet(), edge, competing, OrchardTree::faces);
        if (leaves.isEmpty() && (timber.needsLeaves() || logs.size() < 2 || !ours.containsAll(logs))) return Plan.EMPTY;
        var blocks = new ArrayList<>(leaves);
        blocks.sort(Comparator.comparingInt((BlockPos p) -> depth.get(p)).reversed().thenComparing(BlockPos::compareTo));
        logs.stream().filter(p -> !p.equals(root)).sorted(Comparator.comparingInt((BlockPos p) -> p.getY()).reversed()
            .thenComparing(BlockPos::compareTo)).forEach(blocks::add);
        blocks.add(root);
        return new Plan(List.copyOf(blocks), leaves.size());
    }

    private static Set<BlockPos> owned(Set<BlockPos> cells, Set<BlockPos> ours, Set<BlockPos> others,
        Function<BlockPos, List<BlockPos>> adjacent) {
        if (others.isEmpty()) return cells;
        var distances = distances(cells, others, adjacent);
        var result = new HashSet<BlockPos>();
        distances(cells, ours, adjacent).forEach((p, d) -> {
            if (d < distances.getOrDefault(p, Integer.MAX_VALUE)) result.add(p);
        });
        return result;
    }

    private static Map<BlockPos, Integer> distances(Set<BlockPos> cells, Collection<BlockPos> seeds,
        Function<BlockPos, List<BlockPos>> adjacent) {
        var result = new HashMap<BlockPos, Integer>();
        var queue = new ArrayDeque<>(seeds);
        seeds.forEach(p -> result.put(p, 0));
        while (!queue.isEmpty()) {
            var at = queue.removeFirst();
            int next = result.get(at) + 1;
            for (var p : adjacent.apply(at))
                if (cells.contains(p) && result.putIfAbsent(p, next) == null) queue.add(p);
        }
        return result;
    }

    private static List<BlockPos> faces(BlockPos p) {
        var result = new ArrayList<BlockPos>(6);
        for (var face : Direction.values()) result.add(p.relative(face));
        return result;
    }

    private static List<BlockPos> neighbors(BlockPos p) {
        var result = new ArrayList<BlockPos>(26);
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++)
            if (x != 0 || y != 0 || z != 0) result.add(p.offset(x, y, z));
        return result;
    }
}
