package net.modcrafters.minecraft.industrialoverkill.arborist;

import zone.moddev.mc.lib.machine.world.BlockDiscovery;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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

record OrchardTree(ResourceLocation id, Block sapling, TreeProducts.Timber timber) {
    static final int MAX_TREE_BLOCKS = 512;
    // Include nearby competing trunks and foliage when deciding which tree owns a branch.
    private static final int MAX_SEARCH_BLOCKS = 2 * MAX_TREE_BLOCKS;
    private static final BlockDiscovery TRUNKS = new BlockDiscovery(BlockDiscovery.TOUCHING,
        MAX_SEARCH_BLOCKS, 1 + 26 * MAX_SEARCH_BLOCKS);
    private static final BlockDiscovery ROOTS = new BlockDiscovery(
        BlockDiscovery.FACES.stream().filter(p -> p.getY() == 0).toList(), MAX_SEARCH_BLOCKS, 1 + 4 * MAX_SEARCH_BLOCKS);
    private static final int LEAF_REACH = 6;

    boolean trunk(BlockState state) { return state.is(timber.logs()); }

    boolean canopy(BlockState state) {
        return state.is(timber.leaves()) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(false);
    }

    boolean detached(Level level, BlockPos leaf) {
        // New growth can supply support before Minecraft updates the leaf's stored distance.
        var seen = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        seen.add(leaf);
        queue.add(leaf);
        for (int distance = 1; distance <= LEAF_REACH && !queue.isEmpty(); distance++) {
            for (int remaining = queue.size(); remaining > 0; remaining--) {
                for (var pos : faces(queue.removeFirst())) {
                    if (!seen.add(pos)) continue;
                    if (!level.hasChunkAt(pos)) return false;
                    var state = level.getBlockState(pos);
                    if (state.is(BlockTags.LOGS) || !TreeProducts.forLog(state).isEmpty()) return false;
                    if (state.hasProperty(BlockStateProperties.DISTANCE) || state.is(timber.leaves())) queue.addLast(pos);
                }
            }
        }
        return true;
    }

    boolean rooted(Level level, BlockPos pos) {
        var soil = level.getBlockState(pos.below());
        return !trunk(soil) && (soil.is(BlockTags.DIRT) || (!soil.isAir() && sapling.defaultBlockState().canSurvive(level, pos)));
    }

    Set<BlockPos> bases(Level level, BlockPos root) {
        if (!timber.wideTrunk()) return Set.of(root.immutable());
        var known = SapReserves.recordedBases(level, root);
        if (!known.isEmpty()) {
            if (known.size() == 1) return known;
            var surviving = new HashSet<BlockPos>();
            for (var base : known) {
                if (!level.hasChunkAt(base)) return Set.of();
                if (trunk(level.getBlockState(base)) && known.equals(SapReserves.recordedBases(level, base)))
                    surviving.add(base);
            }
            return Set.copyOf(surviving);
        }
        // Two touching 2x2 trunks also form a third square across the seam. Claim disjoint
        // squares in the same order no matter which shaft was scanned or tapped first.
        var stand = ROOTS.find(level, root, p -> true, (p, state) ->
            trunk(state) && rooted(level, p) && SapReserves.recordedBases(level, p).isEmpty());
        if (!stand.complete()) return Set.of();
        if (stand.blocks().size() >= 4) {
            var free = new HashSet<>(stand.blocks());
            for (var corner : stand.blocks().stream().sorted().toList()) {
                if (!free.contains(corner)) continue;
                var square = Set.of(corner, corner.east(), corner.south(), corner.east().south());
                if (!free.containsAll(square)) continue;
                if (square.contains(root)) return square;
                free.removeAll(square);
            }
        }
        return Set.of(root.immutable());
    }

    // Older saves kept only the unfinished block list. Recover sites from that list once.
    List<BlockPos> legacyBases(Level level, BlockPos root, List<BlockPos> blocks) {
        if (!timber.wideTrunk()) return List.of(root);
        var sites = new ArrayList<BlockPos>();
        sites.add(root);
        for (var pos : blocks) {
            if (sites.size() == 4) break;
            if (!pos.equals(root) && pos.getY() == root.getY()
                    && Math.abs(pos.getX() - root.getX()) <= 1 && Math.abs(pos.getZ() - root.getZ()) <= 1
                    && level.hasChunkAt(pos) && trunk(level.getBlockState(pos)) && rooted(level, pos))
                sites.add(pos);
        }
        return List.copyOf(sites);
    }

    record Plan(List<BlockPos> blocks, int leaves, List<BlockPos> bases) {
        static final Plan EMPTY = new Plan(List.of(), 0, List.of());
    }

    record Selection(OrchardTree kind, Plan plan) {}

    static Selection select(Level level, BlockPos stump, List<OrchardTree> kinds) {
        Selection best = null;
        for (var candidate : kinds) {
            var plan = candidate.plan(level, stump);
            if (!plan.blocks().isEmpty() && (best == null || plan.leaves() > best.plan.leaves()))
                best = new Selection(candidate, plan);
        }
        return best;
    }

    Plan plan(Level level, BlockPos root) {
        if (!rooted(level, root)) return Plan.EMPTY;
        var bases = bases(level, root);
        if (bases.isEmpty()) return Plan.EMPTY;
        var result = TRUNKS.find(level, root, p -> true, (p, state) -> trunk(state));
        if (!result.complete()) return Plan.EMPTY;
        var connected = result.blocks();

        // Vertical shafts belong to their own rooted bases. Split any touching branches at the watershed.
        var ours = new HashSet<BlockPos>();
        var others = new HashSet<BlockPos>();
        for (var p : connected) {
            if (!rooted(level, p)) continue;
            var shaft = bases.contains(p) ? ours : others;
            for (var log = p; connected.contains(log); log = log.above()) shaft.add(log);
        }
        var logs = owned(connected, ours, others, OrchardTree::neighbors);
        if (!logs.contains(root) || logs.size() > MAX_TREE_BLOCKS) return Plan.EMPTY;
        var queue = new ArrayDeque<BlockPos>();
        var depth = new HashMap<BlockPos, Integer>();
        var competing = new HashSet<BlockPos>();
        for (var log : logs) {
            depth.put(log, 0);
            queue.add(log);
        }
        while (!queue.isEmpty()) {
            var at = queue.removeFirst();
            int distance = depth.get(at);
            for (var p : faces(at)) {
                if (!level.hasChunkAt(p)) return Plan.EMPTY;
                var state = level.getBlockState(p);
                if (distance > 0 && !logs.contains(p)) {
                    for (var neighbor : TreeProducts.forLog(state)) {
                        if (neighbor.canopy(level.getBlockState(at))) {
                            competing.add(p);
                            break;
                        }
                    }
                }
                if (distance >= LEAF_REACH || depth.containsKey(p) || !canopy(state)) continue;
                int next = distance + 1;
                if (state.getOptionalValue(BlockStateProperties.DISTANCE).orElse(next) < next) continue;
                if (connected.size() + depth.size() - logs.size() >= MAX_SEARCH_BLOCKS) return Plan.EMPTY;
                depth.put(p, next);
                queue.add(p);
            }
        }
        depth.keySet().removeAll(logs);
        var leaves = owned(depth.keySet(), logs, competing, OrchardTree::faces);
        if (logs.size() + leaves.size() > MAX_TREE_BLOCKS) return Plan.EMPTY;
        if (leaves.isEmpty() && (timber.needsLeaves() || logs.size() < 2 || !ours.containsAll(logs))) return Plan.EMPTY;
        var blocks = new ArrayList<>(leaves);
        blocks.sort(Comparator.comparingInt((BlockPos p) -> depth.get(p)).reversed().thenComparing(BlockPos::compareTo));
        logs.stream().filter(p -> !p.equals(root)).sorted(Comparator.comparingInt((BlockPos p) -> p.getY()).reversed()
            .thenComparing(BlockPos::compareTo)).forEach(blocks::add);
        blocks.add(root);
        return new Plan(List.copyOf(blocks), leaves.size(), List.copyOf(bases));
    }

    private static Set<BlockPos> owned(Set<BlockPos> cells, Set<BlockPos> ours, Set<BlockPos> others,
        Function<BlockPos, List<BlockPos>> adjacent) {
        if (others.isEmpty()) return cells;
        // Both rigs must break equal-distance ties the same way, even if they plan before either cuts.
        var visited = new HashSet<>(ours);
        visited.addAll(others);
        var queue = new ArrayDeque<>(visited.stream().sorted(Comparator.reverseOrder()).toList());
        var result = new HashSet<>(ours);
        while (!queue.isEmpty()) {
            var at = queue.removeFirst();
            for (var p : adjacent.apply(at)) {
                if (!cells.contains(p) || !visited.add(p)) continue;
                if (result.contains(at)) result.add(p);
                queue.addLast(p);
            }
        }
        result.retainAll(cells);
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
