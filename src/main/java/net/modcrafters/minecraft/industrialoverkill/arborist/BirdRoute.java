package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.BiPredicate;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Incremental A*. Each edge is a single axis-aligned flight between cell centers. */
public final class BirdRoute {
    private record Step(BlockPos cell, int cost, int distance) {}
    private final PriorityQueue<Step> frontier = new PriorityQueue<>(Comparator
        .comparingInt((Step s) -> s.cost + s.distance).thenComparingInt(Step::distance));
    private final Map<BlockPos, BlockPos> parents = new HashMap<>();
    private final Map<BlockPos, Integer> costs = new HashMap<>();
    private final BlockPos goal;
    private final BlockPos start;
    private final boolean adjacent;
    private final AABB bounds;
    private boolean finished;
    private boolean checkedDirect;

    public BirdRoute(BlockPos start, BlockPos goal, boolean adjacent, AABB bounds) {
        this.goal = goal;
        this.start = start;
        this.adjacent = adjacent;
        this.bounds = bounds;
        costs.put(start, 0);
        frontier.add(new Step(start, 0, start.distManhattan(goal)));
    }

    public boolean finished() { return finished; }

    /** Prefer a single clear flight. The grid search supplies waypoints for a detour. */
    public Deque<BlockPos> flight(BiPredicate<BlockPos, BlockPos> clear, int budget) {
        if (!checkedDirect) {
            checkedDirect = true;
            var ends = new ArrayList<BlockPos>();
            if (adjacent) {
                for (var face : Direction.values()) ends.add(goal.relative(face));
                ends.sort(Comparator.comparingDouble(start::distSqr));
            } else ends.add(goal);
            for (var end : ends) {
                if (bounds.contains(Vec3.atCenterOf(end)) && clear.test(start, end)) {
                    finished = true;
                    return end.equals(start) ? new ArrayDeque<>() : new ArrayDeque<>(List.of(end));
                }
            }
        }
        var grid = advance(clear, budget);
        if (grid == null || grid.isEmpty()) return grid;
        var waypoints = new ArrayDeque<BlockPos>();
        var from = start;
        var previous = grid.removeFirst();
        for (var cell : grid) {
            if (!clear.test(from, cell)) {
                waypoints.addLast(previous);
                from = previous;
            }
            previous = cell;
        }
        waypoints.addLast(previous);
        return waypoints;
    }

    public Deque<BlockPos> advance(BiPredicate<BlockPos, BlockPos> clear, int budget) {
        while (budget-- > 0 && !frontier.isEmpty() && costs.size() < 8192) {
            var step = frontier.remove();
            if (step.cost != costs.get(step.cell)) continue;
            if (step.distance == (adjacent ? 1 : 0)) {
                var path = new ArrayDeque<BlockPos>();
                for (var cell = step.cell; parents.containsKey(cell); cell = parents.get(cell)) path.addFirst(cell);
                finished = true;
                return path;
            }
            for (var direction : Direction.values()) {
                var next = step.cell.relative(direction);
                int cost = step.cost + 1;
                if (cost >= costs.getOrDefault(next, Integer.MAX_VALUE)
                    || !bounds.contains(Vec3.atCenterOf(next)) || !clear.test(step.cell, next)) continue;
                parents.put(next, step.cell);
                costs.put(next, cost);
                frontier.add(new Step(next, cost, next.distManhattan(goal)));
            }
        }
        finished = frontier.isEmpty() || costs.size() >= 8192;
        return null;
    }
}
