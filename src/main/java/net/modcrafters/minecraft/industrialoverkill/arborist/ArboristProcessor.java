package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import net.modcrafters.minecraft.industrialoverkill.waste.HarvestContainers;
import zone.moddev.mc.lib.machine.feature.ProcessorAction;
import zone.moddev.mc.lib.machine.feature.ProcessorMachine;
import zone.moddev.mc.lib.machine.feature.ProcessorState;
import zone.moddev.mc.lib.machine.feature.Processors;
import zone.moddev.mc.lib.machine.feature.StorageAdmission;
import zone.moddev.mc.lib.machine.feature.StoredProcessor;
import zone.moddev.mc.lib.machine.feature.WorkingArea;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.FeatureSync;

public final class ArboristProcessor extends StoredProcessor implements StorageAdmission, WorkingArea.Provider {
    public static final int HOP_TICKS = 4;
    static final int ACTION_FE = 100;
    private final ProcessorState.Key<Integer> cutting = mode("cutting", 2, 0);
    private final ProcessorState.Key<Integer> fruit = mode("fruit", 1, 1);
    private final ProcessorState.Key<Integer> sap = mode("sap", 1, 1);
    private final Map<ResourceLocation, ProcessorAction> actions = new HashMap<>();
    // Positions for the renderer are relative to the open cell above the rig.
    private final ProcessorState.Key<BlockPos> bird = position("bird", true);
    private final ProcessorState.Key<BlockPos> next = position("next", true);
    // Incoming cell, departure cell, then four hops (16 ticks, covering the 10-tick feature sync).
    private final ProcessorState.Key<List<BlockPos>> flightPath = variables.value("flight_path", BlockPos.CODEC.listOf(),
        List.<BlockPos>of(), List::copyOf).synced().define();
    private final ProcessorState.Key<Long> departure = variables.value("departure", Codec.LONG, 0L, UnaryOperator.identity()).synced().define();
    private final ProcessorState.Key<Integer> heading = variables.integer("heading", 0, 5, Direction.SOUTH.get3DDataValue()).synced().define();
    private final ProcessorState.Key<Long> peck = variables.value("peck", Codec.LONG, -100L, UnaryOperator.identity()).synced().define();
    private boolean pecking;
    private final ProcessorState.Key<BlockPos> root = position("root", false);
    private final ProcessorState.Key<Integer> species = variables.integer("species", 0, OrchardTree.values().length - 1, 0).define();
    private final ProcessorState.Key<List<BlockPos>> tree = variables.value("tree", BlockPos.CODEC.listOf(),
        List.<BlockPos>of(), List::copyOf).define();

    private enum Job { CUT, PICK, TAP, RETURN }
    private record Target(Job job, BlockPos pos) {}
    private Target target;
    private BirdRoute search;
    private Deque<BlockPos> route;
    private final Map<Target, Long> retryAfter = new HashMap<>();
    private int cursor;
    private long lastTick = Long.MIN_VALUE;

    public ArboristProcessor() {
        choices("cutting", cutting, 3);
        choices("fruit", fruit, 2);
        choices("sap", sap, 2);
    }

    private ProcessorState.Key<Integer> mode(String name, int max, int initial) {
        return variables.integer(name, 0, max, initial).synced().define();
    }

    private ProcessorState.Key<BlockPos> position(String name, boolean synced) {
        var key = variables.value(name, BlockPos.CODEC, BlockPos.ZERO, UnaryOperator.identity());
        return (synced ? key.synced() : key).define();
    }

    private void choices(String name, ProcessorState.Key<Integer> key, int count) {
        for (int i = 0; i < count; i++) {
            int value = i;
            actions.put(FarmSupplies.id("arborist_" + name + "_" + i), new ProcessorAction((s, c) -> true, (s, c) -> {
                s.set(key, value);
                return ProcessorAction.Result.success();
            }));
        }
    }

    @Override public Map<ResourceLocation, ProcessorAction> actions() { return actions; }
    @Override public WorkingArea baseWorkingArea() { return new WorkingArea(-3, 0, -7, 3, 10, -1); }

    public static ArboristProcessor from(Object host) {
        return Processors.find(host, "arborist", ArboristProcessor.class).orElseThrow();
    }

    public BlockPos bird(BlockPos dock) { return dock.offset(variables.get(bird)); }
    public BlockPos next(BlockPos dock) { return dock.offset(variables.get(next)); }
    public List<BlockPos> flightPath() { return variables.get(flightPath); }
    public Direction heading() { return Direction.from3DDataValue(variables.get(heading)); }
    public long peck() { return variables.get(peck); }
    public long departure() { return variables.get(departure); }

    @Override
    public boolean acceptsItem(ProcessorMachine host, String member, ItemStack stack) {
        return switch (member) {
            case "axe/0", "leaf_shears/0" -> variables.get(cutting) != 0;
            case "containers/0" -> HarvestContainers.containerHandler(stack) != null;
            case "fruit_shears/0" -> true;
            default -> false;
        };
    }

    public static boolean open(Level level, BlockPos from, BlockPos to) {
        if (!level.hasChunkAt(from) || !level.hasChunkAt(to) || level.isOutsideBuildHeight(to)
            || !level.getWorldBorder().isWithinBounds(to) || !level.isEmptyBlock(from) || !level.isEmptyBlock(to)) return false;
        var a = Vec3.atCenterOf(from);
        var b = Vec3.atCenterOf(to);
        return level.noCollision(null, new AABB(a, b).inflate(.34));
    }

    @Override
    public boolean canStart(ProcessorState state, ProcessorMachine host) {
        return !state.get(bird).equals(BlockPos.ZERO) || !state.get(next).equals(BlockPos.ZERO)
            || host.resources().energy("energy").stored() >= ACTION_FE;
    }

    @Override
    public ProcessState process(ProcessorState state, ProcessorMachine host, int deltaTicks) {
        if (!(host.level() instanceof ServerLevel level)) return ProcessState.IDLE;
        long time = level.getGameTime();
        if (lastTick == time) return ProcessState.RUNNING;
        lastTick = time;
        var dock = host.position().above();
        var at = bird(dock);
        var incoming = at;
        var to = next(dock);
        if (!at.equals(to)) {
            if (!open(level, at, to)) {
                state.set(next, at.subtract(dock));
                resetRoute();
                syncFlight(host);
            } else {
                if (time - departure() < HOP_TICKS) return ProcessState.RUNNING;
                state.set(bird, to.subtract(dock));
                at = to;
            }
        }
        var facing = host.blockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
        var area = workingArea();
        var bounds = area.bounds(host.position(), facing);
        if (state.get(cutting) != 1 || state.get(tree).isEmpty()) ArboristHarvest.releaseSeed(host.resources());
        boolean powered = host.resources().energy("energy").stored() >= ACTION_FE;
        if (target != null && target.job != Job.RETURN && (!powered || !bounds.contains(Vec3.atCenterOf(target.pos))
            || !enabled(host, target.job))) {
            resetRoute();
            syncFlight(host);
        }
        if (target == null) {
            if (time % 100 == 0) retryAfter.values().removeIf(expiry -> expiry <= time);
            if (powered) target = findWork(level, host, area, facing, bounds);
            if (target == null && !at.equals(dock)) target = available(level, Job.RETURN, dock);
            if (target == null) return ProcessState.IDLE;
        }
        if (!open(level, at, at)) {
            defer(level);
            return ProcessState.IDLE;
        }
        boolean newRoute = route == null;
        if (newRoute) {
            if (search == null) {
                var flightBounds = bounds.minmax(new AABB(dock)).minmax(new AABB(at)).inflate(2);
                search = new BirdRoute(at, target.pos, target.job != Job.RETURN, flightBounds);
            }
            route = search.advance((a, b) -> open(level, a, b), 96);
            if (route == null) {
                if (search.finished()) defer(level);
                return ProcessState.RUNNING;
            }
        }
        if (!route.isEmpty()) {
            var step = route.removeFirst();
            if (!open(level, at, step)) {
                search = null;
                route = null;
                syncFlight(host);
            }
            else {
                look(at, step);
                state.set(next, step.subtract(dock));
                var path = new ArrayList<BlockPos>(6);
                path.add(incoming.subtract(dock));
                path.add(at.subtract(dock));
                path.add(step.subtract(dock));
                for (var upcoming : route) {
                    if (path.size() == 6) break;
                    path.add(upcoming.subtract(dock));
                }
                state.set(flightPath, List.copyOf(path));
                state.set(departure, time);
                if (newRoute) syncFlight(host);
            }
            return ProcessState.RUNNING;
        }
        if (target.job != Job.RETURN && at.distManhattan(target.pos) == 1 && level.hasChunkAt(target.pos)) {
            if (!pecking) {
                pecking = true;
                look(at, target.pos);
                state.set(peck, time);
                syncFlight(host);
                return ProcessState.RUNNING;
            }
            if (time - peck() < HOP_TICKS) return ProcessState.RUNNING;
            if (!work(level, host)) defer(level);
        }
        resetRoute();
        return ProcessState.RUNNING;
    }

    private boolean enabled(ProcessorMachine host, Job job) {
        var inventory = host.resources();
        return switch (job) {
            case CUT -> variables.get(cutting) != 0 && inventory.items("cutting_tools").free(0) > 0;
            case PICK -> variables.get(fruit) != 0 && inventory.items("collecting_tools").free(1) > 0;
            case TAP -> variables.get(sap) != 0 && inventory.items("collecting_tools").free(0) > 0;
            case RETURN -> true;
        };
    }

    private Target available(ServerLevel level, Job job, BlockPos pos) {
        var candidate = new Target(job, pos);
        return retryAfter.getOrDefault(candidate, 0L) > level.getGameTime() ? null : candidate;
    }

    private void look(BlockPos from, BlockPos to) {
        var delta = to.subtract(from);
        var direction = Direction.fromDelta(delta.getX(), delta.getY(), delta.getZ());
        if (direction != null) variables.set(heading, direction.get3DDataValue());
    }

    private void resetRoute() { target = null; route = null; search = null; pecking = false; }
    private static void syncFlight(ProcessorMachine host) {
        if (host instanceof DefinedMachineEntity rig) FeatureSync.send(rig);
    }
    private void defer(ServerLevel level) {
        retryAfter.put(target, level.getGameTime() + 100);
        resetRoute();
    }

    private Target findWork(ServerLevel level, ProcessorMachine host, WorkingArea area, Direction facing, AABB bounds) {
        boolean cut = enabled(host, Job.CUT), pick = enabled(host, Job.PICK), tap = enabled(host, Job.TAP);
        if (!cut && !pick && !tap) return null;
        if (cut && !variables.get(tree).isEmpty()) {
            var pending = pendingCut(level, bounds);
            if (pending != null) return pending;
        }
        for (int i = 0; i < Math.min(48, area.size()); i++) {
            cursor %= area.size();
            var pos = area.blockAt(host.position(), facing, cursor++);
            if (!level.hasChunkAt(pos) || level.isOutsideBuildHeight(pos)) continue;
            var state = level.getBlockState(pos);
            if (state.isAir()) continue;
            var fruitRule = state.getBlockHolder().getData(TreeProducts.FRUIT);
            if (pick && fruitRule != null && fruitRule.pick(state) != null) {
                var candidate = available(level, Job.PICK, pos);
                if (candidate != null) return candidate;
            }
            if (!level.getBlockState(pos.below()).is(BlockTags.DIRT)) continue;
            if (tap && state.getBlockHolder().getData(TreeProducts.SAP) != null && SapCooldowns.in(level).ready(pos, level.getGameTime())) {
                var candidate = available(level, Job.TAP, pos);
                if (candidate != null) return candidate;
            }
            var kind = OrchardTree.at(state);
            if (cut && kind != null && variables.get(tree).isEmpty()) {
                var plan = kind.plan(level, pos, bounds);
                if (!plan.isEmpty()) {
                    variables.set(root, pos);
                    variables.set(species, kind.ordinal());
                    variables.set(tree, plan);
                    return pendingCut(level, bounds);
                }
            }
        }
        return null;
    }

    private Target pendingCut(ServerLevel level, AABB bounds) {
        var kind = OrchardTree.values()[variables.get(species)];
        var stump = variables.get(root);
        if (variables.get(tree).stream().anyMatch(pos -> !bounds.contains(Vec3.atCenterOf(pos)))) {
            variables.set(tree, List.of());
            return null;
        }
        if (!level.hasChunkAt(stump)) return null;
        if (!kind.trunk(level.getBlockState(stump))) { variables.set(tree, List.of()); return null; }
        var pending = new ArrayList<>(variables.get(tree));
        for (var pos : variables.get(tree)) {
            if (!bounds.contains(Vec3.atCenterOf(pos)) || !level.hasChunkAt(pos)) continue;
            var state = level.getBlockState(pos);
            if (!kind.trunk(state) && !kind.canopy(state)) { pending.remove(pos); continue; }
            // Leave the stump until the rest of this tree has been handled.
            if (pos.equals(stump) && pending.size() > 1) break;
            var candidate = available(level, Job.CUT, pos);
            if (candidate != null) {
                if (pending.size() != variables.get(tree).size()) variables.set(tree, List.copyOf(pending));
                return candidate;
            }
        }
        if (pending.size() != variables.get(tree).size()) variables.set(tree, List.copyOf(pending));
        return null;
    }

    private boolean work(ServerLevel level, ProcessorMachine host) {
        var pos = target.pos;
        var state = level.getBlockState(pos);
        switch (target.job) {
            case PICK -> {
                var rule = state.getBlockHolder().getData(TreeProducts.FRUIT);
                var after = rule == null ? null : rule.pick(state);
                return after != null && ArboristHarvest.pick(level, host, pos, state, after, rule.drop());
            }
            case TAP -> {
                var rule = state.getBlockHolder().getData(TreeProducts.SAP);
                var cooldowns = SapCooldowns.in(level);
                if (rule == null || !level.getBlockState(pos.below()).is(BlockTags.DIRT)
                    || !cooldowns.ready(pos, level.getGameTime()) || !ArboristHarvest.tap(level, host, pos, rule)) return false;
                cooldowns.tapped(pos, level.getGameTime() + rule.cooldown());
                return true;
            }
            case CUT -> {
                var kind = OrchardTree.values()[variables.get(species)];
                var stump = variables.get(root);
                if (!level.hasChunkAt(stump) || !kind.trunk(level.getBlockState(stump)) || !variables.get(tree).contains(pos)) return false;
                if (!ArboristHarvest.cut(level, host, pos, stump, state, kind, variables.get(cutting) == 1)) return false;
                var remaining = new ArrayList<>(variables.get(tree));
                remaining.remove(pos);
                variables.set(tree, List.copyOf(remaining));
                return true;
            }
            default -> { return false; }
        }
    }
}
