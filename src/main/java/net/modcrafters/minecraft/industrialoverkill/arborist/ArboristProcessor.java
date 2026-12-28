package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.modcrafters.minecraft.industrialoverkill.agri.AgriBrainProcessor;
import net.modcrafters.minecraft.industrialoverkill.arborist.ArboristHarvest.HiveProduct;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.machine.neoforge.FluidContainers;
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
    // A roughly 60-block oak takes about 20 pecks from the trunk.
    private static final int BLOCKS_PER_CUT_PECK = 3;
    // Six cells in the time Agri-Brain spends travelling to and checking five empty plots.
    private static final int SCAN_UNITS_PER_WORK_TICK = 6;
    private static final int SCAN_UNITS_PER_CELL = 5 * (AgriBrainProcessor.TRAVEL_TICKS + AgriBrainProcessor.PHASE_TICKS);
    static final int ACTION_FE = 100;
    private static final int SUSTAINABLE = 3;
    private final ProcessorState.Key<Integer> cutting = mode("cutting", SUSTAINABLE, 0);
    private final ProcessorState.Key<Integer> fruit = mode("fruit", 1, 1);
    private final ProcessorState.Key<Integer> sap = mode("sap", 1, 1);
    private final ProcessorState.Key<Integer> hive = mode("hive", 3, 0);
    private final ProcessorState.Key<Boolean> combNext = variables.define("hive_comb_next", Codec.BOOL, false);
    private final Map<ResourceLocation, ProcessorAction> actions = new HashMap<>();
    // Positions for the renderer are relative to the open cell above the rig.
    private final ProcessorState.Key<BlockPos> bird = position("bird", true);
    private final ProcessorState.Key<BlockPos> next = position("next", true);
    // Previous waypoint, departure cell, then up to four upcoming waypoints.
    private final ProcessorState.Key<List<BlockPos>> flightPath = variables.value("flight_path", BlockPos.CODEC.listOf(),
        List.<BlockPos>of(), List::copyOf).synced().define();
    private final ProcessorState.Key<Long> departure = variables.value("departure", Codec.LONG, 0L, UnaryOperator.identity()).synced().define();
    private final ProcessorState.Key<Integer> heading = variables.integer("heading", 0, 5, Direction.SOUTH.get3DDataValue()).synced().define();
    private final ProcessorState.Key<Long> peck = variables.value("peck", Codec.LONG, -100L, UnaryOperator.identity()).synced().define();
    public enum Bucket { NONE, EMPTY, FULL }
    private final ProcessorState.Key<Integer> partialSap = variables.integer("partial_sap", 0, TreeTapEntity.CAPACITY - 1, 0).define();
    private final ProcessorState.Key<Bucket> bucket = variables.value("bucket", Codec.STRING.xmap(Bucket::valueOf, Bucket::name),
        Bucket.NONE, UnaryOperator.identity()).synced().define();
    private boolean pecking;
    private final ProcessorState.Key<BlockPos> root = position("root", false);
    private static final ResourceLocation OAK = ResourceLocation.withDefaultNamespace("oak_sapling");
    // The first saves used enum ordinals for oak and birch.
    private static final Codec<ResourceLocation> SPECIES = Codec.withAlternative(ResourceLocation.CODEC, Codec.intRange(0, 1),
        old -> old == 0 ? OAK : ResourceLocation.withDefaultNamespace("birch_sapling"));
    private final ProcessorState.Key<ResourceLocation> species = variables.value("species", SPECIES, OAK, UnaryOperator.identity()).define();
    private final ProcessorState.Key<List<BlockPos>> tree = variables.value("tree", BlockPos.CODEC.listOf(),
        List.<BlockPos>of(), List::copyOf).define();
    // The pending list shrinks as we cut. The original one or four planting sites never expand.
    private final ProcessorState.Key<List<BlockPos>> treeBases = variables.value("tree_bases", BlockPos.CODEC.listOf(),
        List.<BlockPos>of(), List::copyOf).define();
    // Keep partially harvested trees recoverable even after the crown used to identify them is gone.
    private record DeferredCut(BlockPos root, ResourceLocation species, List<BlockPos> blocks, List<BlockPos> bases) {
        static final Codec<DeferredCut> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("root").forGetter(DeferredCut::root),
            SPECIES.fieldOf("species").forGetter(DeferredCut::species),
            BlockPos.CODEC.listOf().fieldOf("blocks").forGetter(DeferredCut::blocks),
            BlockPos.CODEC.listOf().optionalFieldOf("bases", List.of()).forGetter(DeferredCut::bases)).apply(i, DeferredCut::new));
    }
    private final ProcessorState.Key<List<DeferredCut>> deferredCuts = variables.value("deferred_cuts",
        DeferredCut.CODEC.listOf(), List.<DeferredCut>of(), List::copyOf).define();
    private final ProcessorState.Key<Integer> cursor = variables.integer("scan_cursor", 0, Integer.MAX_VALUE, 0).define();
    private final ProcessorState.Key<Integer> scanCell = variables.integer("scan_cell", -1, Integer.MAX_VALUE, -1).synced().define();
    private final ProcessorState.Key<Integer> scanRadius = variables.integer("scan_radius", 0, 128, 0).synced().define();
    private final ProcessorState.Key<Integer> scanWork = variables.integer("scan_work", 0, SCAN_UNITS_PER_CELL - 1, 0).define();

    private enum Job { CUT, CUT_LEAF, PICK, TAP, COLLECT, INSTALL, RECOVER, HIVE, RETURN }
    private record Target(Job job, BlockPos pos) {}
    private Target target;
    private BirdRoute search;
    private Deque<BlockPos> route;
    private final Map<Target, Long> retryAfter = new HashMap<>();
    private final HashSet<BlockPos> failedCuts = new HashSet<>();
    private final HashSet<BlockPos> blockedApproaches = new HashSet<>();
    private BlockPos cutApproach;
    private final Deque<Target> collection = new ArrayDeque<>();
    private BlockPos visitRoot;
    private long lastTick = Long.MIN_VALUE;

    public ArboristProcessor() {
        choices("cutting", cutting, SUSTAINABLE + 1);
        choices("fruit", fruit, 2);
        choices("sap", sap, 2);
        choices("hive", hive, 4);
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
            actions.put(FarmSupplies.id("arborist_" + name + "_" + i), new ProcessorAction(
                (s, c) -> key == cutting || s.get(cutting) == 0,
                (s, c) -> {
                    s.set(key, value);
                    return ProcessorAction.Result.success();
                }));
        }
    }

    @Override public Map<ResourceLocation, ProcessorAction> actions() { return actions; }
    @Override public WorkingArea baseWorkingArea() { return new WorkingArea(-3, 0, -7, 3, 47, -1); }

    public static ArboristProcessor from(Object host) {
        return Processors.find(host, "arborist", ArboristProcessor.class).orElseThrow();
    }

    public BlockPos bird(BlockPos dock) { return dock.offset(variables.get(bird)); }
    public BlockPos next(BlockPos dock) { return dock.offset(variables.get(next)); }
    public List<BlockPos> flightPath() { return variables.get(flightPath); }
    public Direction heading() { return Direction.from3DDataValue(variables.get(heading)); }
    public long peck() { return variables.get(peck); }
    public long departure() { return variables.get(departure); }
    public Bucket bucket() { return variables.get(bucket); }
    boolean collectionEnabled() { return variables.get(cutting) == 0; }
    boolean sustainable() { return variables.get(cutting) == SUSTAINABLE; }

    public BlockPos scannedBlock() {
        int index = variables.get(scanCell);
        if (index < 0 || executionStatus() != ProcessState.RUNNING) return null;
        var area = baseWorkingArea().expandHorizontal(variables.get(scanRadius));
        var ground = area.snakeBlockAt(machine.position(), machine.blockState().getValue(BlockStateProperties.HORIZONTAL_FACING),
            index % (area.width() * area.depth()));
        var level = machine.level();
        if (!level.hasChunkAt(ground)) return null;
        for (int y = 0; y < area.height(); y++) {
            var floor = level.getBlockState(ground);
            if (TreeVisit.trunk(floor) || floor.is(BlockTags.LEAVES) || !floor.isFaceSturdy(level, ground, Direction.UP)) break;
            ground = ground.above();
        }
        return ground;
    }

    @Override
    public boolean acceptsItem(ProcessorMachine host, String member, ItemStack stack) {
        return switch (member) {
            case "axe/0" -> variables.get(cutting) != 0;
            case "containers/0" -> FluidContainers.containerHandler(stack) != null;
            case "fruit_shears/0" -> true;
            case "bottles/0" -> stack.is(Items.GLASS_BOTTLE);
            case "tree_taps/0" -> stack.is(TreeTapBlock.BLOCK.get().asItem());
            case "saplings/0", "saplings/1", "saplings/2" -> TreeProducts.isSapling(stack);
            default -> false;
        };
    }

    public static boolean open(Level level, BlockPos from, BlockPos to) {
        var a = Vec3.atCenterOf(from);
        var b = Vec3.atCenterOf(to);
        int steps = Math.max(1, (int)Math.ceil(a.distanceTo(b) * 2));
        var previous = a;
        for (int i = 1; i <= steps; i++) {
            var point = a.lerp(b, (double)i / steps);
            if (!clearFlightSpace(level, previous, point)) return false;
            previous = point;
        }
        return true;
    }

    public static boolean clearFlightSpace(Level level, Vec3 from, Vec3 to) {
        var swept = new AABB(from, to).inflate(.34);
        var min = BlockPos.containing(swept.minX, swept.minY, swept.minZ);
        var max = BlockPos.containing(swept.maxX, swept.maxY, swept.maxZ);
        if (level.isOutsideBuildHeight(min) || level.isOutsideBuildHeight(max)
            || !level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)
            || !level.hasChunksAt(min, max) || level.containsAnyLiquid(swept)) return false;
        var collisions = new BlockCollisions<>(level, null, swept, false, (pos, shape) -> pos);
        while (collisions.hasNext()) {
            if (!level.getBlockState(collisions.next()).is(BlockTags.LEAVES)) return false;
        }
        return level.getEntityCollisions(null, swept).isEmpty();
    }

    @Override
    public boolean canStart(ProcessorState state, ProcessorMachine host) {
        return !state.get(bird).equals(BlockPos.ZERO) || !state.get(next).equals(BlockPos.ZERO)
            || !host.resources().items("beak").peek(0).isEmpty()
            || host.resources().energy("energy").stored() >= ACTION_FE;
    }

    @Override
    public ProcessState process(ProcessorState state, ProcessorMachine host, int deltaTicks) {
        if (!(host.level() instanceof ServerLevel level)) return ProcessState.IDLE;
        long time = level.getGameTime();
        // Gearboxes can schedule a second work tick. Only the perched scanner uses it.
        if (lastTick == time && state.get(scanCell) < 0) return executionStatus();
        lastTick = time;
        var dock = host.position().above();
        var at = bird(dock);
        var incoming = at;
        var to = next(dock);
        if (!open(level, at, at)) {
            stopScan(host);
            // Growth can replace the cell containing the virtual bird. Recall it without drawing a flight through solids.
            if (!open(level, dock, dock)) return ProcessState.IDLE;
            state.set(bird, BlockPos.ZERO);
            state.set(next, BlockPos.ZERO);
            state.set(flightPath, List.of());
            search = null;
            route = null;
            pecking = false;
            syncFlight(host);
            return ProcessState.RUNNING;
        }
        if (!at.equals(to)) {
            int ticks = WoodpeckerFlight.duration(at, to);
            if (!open(level, at, to)) {
                // If growth interrupts a long leg, resume from the last clear cell already reached.
                for (int t = (int)Math.clamp(time - departure() - 1, 0, ticks); t > 0; t--) {
                    var reached = BlockPos.containing(Vec3.atCenterOf(at).lerp(Vec3.atCenterOf(to), (double)t / ticks));
                    if (open(level, reached, reached)) {
                        at = reached;
                        break;
                    }
                }
                state.set(bird, at.subtract(dock));
                state.set(next, at.subtract(dock));
                state.set(flightPath, List.of());
                search = null;
                route = null;
                syncFlight(host);
            } else {
                if (time - departure() < ticks) return ProcessState.RUNNING;
                state.set(bird, to.subtract(dock));
                at = to;
            }
        }
        var facing = host.blockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
        var area = workingArea();
        var bounds = area.bounds(host.position(), facing);
        if (!state.get(tree).isEmpty() && !enabled(host, Job.CUT)) suspendCut();
        ArboristHarvest.releaseLegacySeed(host.resources());
        boolean powered = host.resources().energy("energy").stored() >= ACTION_FE;
        if (target != null && target.job != Job.RETURN && (!powered || !rootInRange(target, bounds)
            || !enabled(host, target.job))) {
            resetRoute();
            syncFlight(host);
        }
        // The inventory survives a reload even when the transient target and path do not.
        var cargo = host.resources().items("beak").peek(0);
        // Finish the dry tree with the last load still in the beak, even across multiple cut pecks.
        if (target == null && powered && !state.get(tree).isEmpty()
                && (cargo.isEmpty() || sustainable() && state.get(bucket) == Bucket.FULL)) {
            target = cutTarget(level, bounds);
        }
        if (!cargo.isEmpty() && (target == null || target.job == Job.RETURN)) {
            if (at.equals(dock)) {
                resetRoute();
                if (!ArboristHarvest.unloadBucket(host.resources(), state.get(partialSap))) return ProcessState.BLOCKED;
                state.set(partialSap, 0);
                state.set(bucket, Bucket.NONE);
                syncFlight(host);
                return ProcessState.RUNNING;
            }
            if (target == null) target = new Target(Job.RETURN, dock);
        }
        if (target == null) {
            if (time % 100 == 0) retryAfter.values().removeIf(expiry -> expiry <= time);
            while (powered && target == null && !collection.isEmpty()) {
                var candidate = collection.removeFirst();
                if (!enabled(host, candidate.job) || !rootInRange(candidate, bounds)) continue;
                if (candidate.job == Job.COLLECT) {
                    if (!at.equals(dock) || !level.hasChunkAt(candidate.pos)
                            || !(level.getBlockEntity(candidate.pos) instanceof TreeTapEntity tap) || !tap.ready(level)
                            || !ArboristHarvest.sendBucket(host.resources(), tap.amount())) continue;
                    state.set(bucket, Bucket.EMPTY);
                }
                target = candidate;
            }
            if (target == null && !at.equals(dock)) target = available(level, Job.RETURN, dock);
            if (target == null) {
                if (powered && at.equals(dock)) {
                    scan(level, host, area, facing, bounds);
                    return ProcessState.RUNNING;
                }
                stopScan(host);
                return ProcessState.IDLE;
            }
        }
        // A pending cut can supply the target before the collection queue is checked.
        stopScan(host);
        boolean newRoute = route == null;
        if (newRoute) {
            if (search == null) {
                var goal = target.pos;
                if (target.job == Job.CUT) {
                    cutApproach = chooseCutApproach(level, at, goal);
                    if (cutApproach == null) {
                        defer(level);
                        return ProcessState.RUNNING;
                    }
                    goal = cutApproach;
                }
                var flightBounds = bounds.minmax(new AABB(dock)).minmax(new AABB(at)).minmax(new AABB(goal)).inflate(2);
                search = new BirdRoute(at, goal, target.job != Job.RETURN, flightBounds);
            }
            route = search.flight((a, b) -> open(level, a, b), 96);
            if (route == null) {
                if (search.finished()) {
                    if (target.job == Job.CUT) {
                        blockedApproaches.add(cutApproach);
                        search = null;
                    } else if (target.job == Job.RETURN && open(level, dock, dock)) {
                        // The canopy can also seal all exits around a still-empty flight cell.
                        state.set(bird, BlockPos.ZERO);
                        state.set(next, BlockPos.ZERO);
                        state.set(flightPath, List.of());
                        resetRoute();
                        syncFlight(host);
                    } else defer(level);
                }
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
        var workPoint = target.job == Job.CUT ? cutApproach : target.pos;
        if (target.job != Job.RETURN && at.distManhattan(workPoint) == 1 && level.hasChunkAt(workPoint)) {
            if (!pecking) {
                pecking = true;
                look(at, workPoint);
                state.set(peck, time);
                syncFlight(host);
                return ProcessState.RUNNING;
            }
            if (time - peck() < HOP_TICKS) return ProcessState.RUNNING;
            if (!work(level, host, bounds)) defer(level);
        }
        resetRoute();
        return ProcessState.RUNNING;
    }

    private boolean enabled(ProcessorMachine host, Job job) {
        var inventory = host.resources();
        return switch (job) {
            case CUT, CUT_LEAF -> variables.get(cutting) != 0 && inventory.items("tools").free(0) > 0;
            case PICK -> variables.get(cutting) == 0 && variables.get(fruit) != 0 && inventory.items("tools").free(1) > 0;
            case TAP -> variables.get(cutting) == 0 && variables.get(sap) != 0 && inventory.items("tools").free(2) > 0;
            case COLLECT -> sustainable() || collectionEnabled() && variables.get(sap) != 0;
            case INSTALL -> sustainable() && inventory.items("tools").free(5) > 0;
            case RECOVER -> sustainable();
            case HIVE -> variables.get(cutting) == 0 && hiveProduct(host) != null;
            case RETURN -> true;
        };
    }

    private HiveProduct hiveProduct(ProcessorMachine host) {
        int mode = variables.get(hive);
        if (mode == 0) return null;
        var first = mode == 2 || mode == 3 && variables.get(combNext) ? HiveProduct.COMB : HiveProduct.BOTTLE;
        if (first.available(host.resources())) return first;
        var other = first == HiveProduct.BOTTLE ? HiveProduct.COMB : HiveProduct.BOTTLE;
        return mode == 3 && other.available(host.resources()) ? other : null;
    }

    private boolean rootInRange(Target job, AABB bounds) {
        var anchor = job.job == Job.CUT || job.job == Job.CUT_LEAF ? job.pos : visitRoot;
        return anchor != null && bounds.contains(Vec3.atCenterOf(anchor));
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
        if (target.job == Job.CUT && !variables.get(tree).isEmpty()) suspendCut();
        retryAfter.put(target, level.getGameTime() + 100);
        resetRoute();
    }

    private void stopScan(ProcessorMachine host) {
        if (variables.get(scanCell) < 0) return;
        variables.set(scanCell, -1);
        syncFlight(host);
    }

    private void scan(ServerLevel level, ProcessorMachine host, WorkingArea area, Direction facing, AABB bounds) {
        int radius = rangeUpgrades();
        int columns = area.width() * area.depth();
        int index = variables.get(cursor) % columns;
        boolean resized = variables.get(scanRadius) != radius;
        if (resized) {
            index = 0;
            variables.set(cursor, index);
            variables.set(scanWork, 0);
            variables.set(scanRadius, radius);
        }
        if (resized || variables.get(scanCell) != index) {
            variables.set(scanCell, index);
            syncFlight(host);
        }
        int work = variables.get(scanWork) + SCAN_UNITS_PER_WORK_TICK;
        variables.set(scanWork, work % SCAN_UNITS_PER_CELL);
        if (work < SCAN_UNITS_PER_CELL) return;
        variables.set(cursor, (index + 1) % columns);
        if (index == 0) {
            var saved = variables.get(deferredCuts);
            var remaining = saved.stream().filter(cut -> {
                var kind = TreeProducts.forSapling(cut.species);
                return !level.hasChunkAt(cut.root) || kind != null && kind.trunk(level.getBlockState(cut.root));
            }).toList();
            if (saved.size() != remaining.size()) variables.set(deferredCuts, remaining);
        }
        var pos = area.snakeBlockAt(host.position(), facing, index);
        if (!level.hasChunkAt(pos)) return;
        boolean cut = enabled(host, Job.CUT), tap = enabled(host, Job.TAP), pick = enabled(host, Job.PICK);
        boolean tendHives = enabled(host, Job.HIVE);
        if (!sustainable() && !cut && !tap && !pick && !tendHives) return;
        for (int y = 0; y < area.height(); y++) {
            var cell = pos.above(y);
            if (level.isOutsideBuildHeight(cell)) continue;
            var state = level.getBlockState(cell);
            if (state.isAir()) continue;
            // A trunk only needs one inspection, at its lowest in-range log.
            if (TreeVisit.trunk(state) && level.getBlockState(cell.below()).is(state.getBlock())) continue;
            if (sustainable()) {
                if (TreeVisit.trunk(state) && selectSustainable(level, cell, cut)) return;
            } else if (cut) {
                var kinds = TreeProducts.forLog(state);
                if (!kinds.isEmpty() && selectCut(level, cell, kinds)) return;
                if (TreeProducts.forDecayingLeaf(state) != null) {
                    var candidate = available(level, Job.CUT_LEAF, cell);
                    if (candidate != null) collection.addLast(candidate);
                }
            } else {
                if (tendHives && TreeVisit.readyHive(level, cell, state)) {
                    var candidate = available(level, Job.HIVE, cell);
                    if (candidate != null) {
                        visitRoot = cell;
                        collection.addLast(candidate);
                        return;
                    }
                }
                var stump = TreeVisit.collectingRoot(level, cell, state);
                if (stump != null && bounds.contains(Vec3.atCenterOf(stump))) {
                    selectProducts(level, stump, tap, pick, tendHives);
                    if (!collection.isEmpty()) return;
                }
            }
        }
    }

    private boolean selectSustainable(ServerLevel level, BlockPos stump, boolean canCut) {
        var site = TapSite.inspect(level, stump);
        if (site.remaining() < 0) return false;
        visitRoot = stump;
        if (queueCollection(level, site.taps())) return true;
        if (site.remaining() > 0) {
            if (!site.taps().isEmpty() || !enabled(machine, Job.INSTALL)) return false;
            var mount = site.mounts().keySet().stream()
                .filter(p -> available(level, Job.INSTALL, p) != null)
                .min(Comparator.comparingDouble(p -> p.distSqr(machine.position())));
            if (mount.isEmpty()) return false;
            collection.addLast(new Target(Job.INSTALL, mount.get()));
            return true;
        }
        for (var pos : site.taps()) {
            var job = available(level, Job.RECOVER, pos);
            if (job != null && level.getBlockEntity(pos) instanceof TreeTapEntity tap && tap.amount() == 0) {
                collection.addLast(job);
                return true;
            }
        }
        return canCut && site.readyToCut() && selectCut(level, stump, TreeProducts.forLog(level.getBlockState(stump)));
    }

    private boolean queueCollection(ServerLevel level, List<BlockPos> taps) {
        for (var point : taps) {
            var candidate = available(level, Job.COLLECT, point);
            if (candidate != null && level.getBlockEntity(point) instanceof TreeTapEntity tap && tap.ready(level)
                    && ArboristHarvest.canSendBucket(machine.resources(), tap.amount())) {
                collection.addLast(candidate);
                return true;
            }
        }
        return false;
    }

    private boolean selectCut(ServerLevel level, BlockPos stump, List<OrchardTree> kinds) {
        if (available(level, Job.CUT, stump) == null) return false;
        var saved = new ArrayList<>(variables.get(deferredCuts));
        var previous = saved.stream().filter(c -> c.root.equals(stump) && kinds.stream().anyMatch(k -> k.id().equals(c.species))).findFirst();
        // A later sweep may reach another shaft of a paused wide tree first.
        if (previous.isEmpty() && saved.stream().anyMatch(c -> c.bases.contains(stump) && c.blocks.contains(stump)))
            return false;
        OrchardTree kind;
        List<BlockPos> blocks;
        List<BlockPos> bases;
        if (previous.isPresent()) {
            var cut = previous.get();
            kind = TreeProducts.forSapling(cut.species);
            blocks = cut.blocks;
            bases = cut.bases.isEmpty() ? kind.legacyBases(level, stump, blocks) : cut.bases;
        } else {
            var selected = OrchardTree.select(level, stump, kinds);
            if (selected == null) return false;
            kind = selected.kind();
            blocks = selected.plan().blocks();
            bases = selected.plan().bases();
        }
        if (sustainable() && !canReplant(level, kind, bases, blocks)) return false;
        if (previous.isPresent()) {
            saved.remove(previous.get());
            variables.set(deferredCuts, List.copyOf(saved));
        }
        variables.set(root, stump);
        variables.set(species, kind.id());
        variables.set(tree, blocks);
        variables.set(treeBases, bases);
        failedCuts.clear();
        blockedApproaches.clear();
        return true;
    }

    private void selectProducts(ServerLevel level, BlockPos stump, boolean tap, boolean pick, boolean tendHives) {
        var visit = TreeVisit.inspect(level, stump);
        visitRoot = stump;
        if (tap && queueCollection(level, visit.taps())) return;
        if (tap && !visit.bareLogs().isEmpty() && SapReserves.remaining(level, stump) > 0
                && SapCooldowns.in(level).ready(stump, level.getGameTime())) {
            for (var point : visit.bareLogs()) {
                var candidate = available(level, Job.TAP, point);
                if (candidate != null) collection.addLast(candidate);
            }
        }
        if (pick) for (var pod : visit.fruits()) {
            var candidate = available(level, Job.PICK, pod);
            if (candidate != null) collection.addLast(candidate);
        }
        if (tendHives) for (var pos : TreeVisit.attachedHives(level, stump)) {
            var candidate = available(level, Job.HIVE, pos);
            if (candidate != null) collection.addLast(candidate);
        }
    }

    private void suspendCut() {
        var stump = variables.get(root);
        var saved = new ArrayList<>(variables.get(deferredCuts));
        saved.removeIf(c -> c.root.equals(stump));
        saved.add(new DeferredCut(stump, variables.get(species), variables.get(tree), variables.get(treeBases)));
        variables.set(deferredCuts, List.copyOf(saved));
        variables.set(tree, List.of());
        variables.set(treeBases, List.of());
        failedCuts.clear();
    }

    private boolean canReplant(ServerLevel level, OrchardTree kind, List<BlockPos> bases, List<BlockPos> blocks) {
        int needed = 0;
        for (var block : blocks) {
            if (!level.hasChunkAt(block)) return false;
            if (!kind.trunk(level.getBlockState(block))) continue;
            if (SapReserves.placedLog(level, block)) return false;
            if (!bases.contains(block)) continue;
            if (!kind.sapling().defaultBlockState().canSurvive(level, block) || !SapReserves.exhaustedBase(level, block))
                return false;
            needed++;
        }
        var inventory = machine.resources();
        for (var name : List.of("saplings", "seed_reserve", "output")) {
            var group = inventory.items(name);
            for (int slot = 0; slot < group.size(); slot++)
                if (group.peek(slot).is(kind.sapling().asItem())) needed -= group.free(slot);
        }
        return needed <= 0;
    }

    private Target cutTarget(ServerLevel level, AABB bounds) {
        var kind = TreeProducts.forSapling(variables.get(species));
        var stump = variables.get(root);
        if (!level.hasChunkAt(stump) || !bounds.contains(Vec3.atCenterOf(stump))) {
            suspendCut();
            return null;
        }
        if (kind == null || !kind.trunk(level.getBlockState(stump))) {
            variables.set(tree, List.of());
            variables.set(treeBases, List.of());
            return null;
        }
        if (variables.get(treeBases).isEmpty())
            variables.set(treeBases, kind.legacyBases(level, stump, variables.get(tree)));
        if (sustainable() && (!TapSite.inspect(level, stump).readyToCut()
                || !canReplant(level, kind, variables.get(treeBases), variables.get(tree)))) {
            suspendCut();
            return null;
        }
        return new Target(Job.CUT, stump);
    }

    private BlockPos chooseCutApproach(ServerLevel level, BlockPos at, BlockPos stump) {
        if (!blockedApproaches.contains(stump) && hasOpenFace(level, stump)) return stump;
        var kind = TreeProducts.forSapling(variables.get(species));
        if (kind == null) return null;
        return variables.get(tree).stream()
            .filter(p -> p.getY() == stump.getY() && !blockedApproaches.contains(p) && !failedCuts.contains(p)
                && level.hasChunkAt(p) && kind.canopy(level.getBlockState(p)) && hasOpenFace(level, p))
            .min(Comparator.comparingDouble(at::distSqr)).orElse(null);
    }

    private static boolean hasOpenFace(ServerLevel level, BlockPos block) {
        for (var direction : Direction.values()) {
            var face = block.relative(direction);
            if (open(level, face, face)) return true;
        }
        return false;
    }

    private boolean cutFromTrunk(ServerLevel level, ProcessorMachine host, AABB bounds) {
        if (!target.equals(cutTarget(level, bounds))) return false;
        var kind = TreeProducts.forSapling(variables.get(species));
        var stump = target.pos;
        var pending = new ArrayList<>(variables.get(tree));
        if (!cutApproach.equals(stump)) {
            if (!kind.canopy(level.getBlockState(cutApproach)) || !pending.remove(cutApproach)) return true;
            pending.addFirst(cutApproach);
        }
        var bases = variables.get(treeBases);
        boolean replant = variables.get(cutting) == 1 || sustainable();
        int seeds = replant ? (int)bases.stream().filter(pending::contains).count() : 0;
        int attempts = 0;
        for (var it = pending.iterator(); it.hasNext() && attempts < BLOCKS_PER_CUT_PECK;) {
            var pos = it.next();
            if (pos.equals(stump) && pending.size() > 1) break;
            if (failedCuts.contains(pos) || !level.hasChunkAt(pos)) continue;
            var block = level.getBlockState(pos);
            boolean base = bases.contains(pos);
            boolean trunk = kind.trunk(block);
            if ((!trunk && (base || !kind.canopy(block)))
                    || (sustainable() && !base && trunk && kind.rooted(level, pos))) {
                // A missing stump or a newly rooted neighbor is no longer part of this harvest.
                it.remove();
                continue;
            }
            if (!enabled(host, Job.CUT) || host.resources().energy("energy").stored() < ACTION_FE) break;
            attempts++;
            if (ArboristHarvest.cut(level, host, pos, base, block, kind, replant, seeds, sustainable())) {
                it.remove();
                blockedApproaches.clear();
            } else {
                failedCuts.add(pos);
            }
        }
        variables.set(tree, List.copyOf(pending));
        if (pending.isEmpty()) variables.set(treeBases, List.of());
        // An inaccessible block keeps the stump and the unfinished plan for a later visit.
        return pending.isEmpty() || attempts > 0;
    }

    private boolean belongsToVisit(ServerLevel level, BlockPos pos, Job job) {
        if (visitRoot == null || !level.hasChunkAt(visitRoot)
            || !visitRoot.equals(TreeVisit.collectingRoot(level, visitRoot, level.getBlockState(visitRoot)))) return false;
        var visit = TreeVisit.inspect(level, visitRoot);
        return switch (job) {
            case TAP -> visit.bareLogs().contains(pos);
            case PICK -> visit.fruits().contains(pos);
            default -> false;
        };
    }

    private boolean recoverDryTap(ServerLevel level, ProcessorMachine host, BlockPos pos, TapSite site) {
        if (site.remaining() != 0 || !site.taps().contains(pos)
                || host.resources().energy("energy").stored() < ACTION_FE
                || !ArboristHarvest.recoverTap(level, host, pos)) return false;
        if (site.taps().size() == 1 && enabled(host, Job.CUT)) {
            selectCut(level, visitRoot, TreeProducts.forLog(level.getBlockState(visitRoot)));
        }
        return true;
    }

    private boolean work(ServerLevel level, ProcessorMachine host, AABB bounds) {
        var pos = target.pos;
        var state = level.getBlockState(pos);
        switch (target.job) {
            case INSTALL, RECOVER -> {
                if (visitRoot == null || !level.hasChunkAt(visitRoot)) return false;
                var site = TapSite.inspect(level, visitRoot);
                if (target.job == Job.RECOVER) return recoverDryTap(level, host, pos, site);
                var face = site.mounts().get(pos);
                return face != null && site.taps().isEmpty() && ArboristHarvest.installTap(level, host, pos, face);
            }
            case COLLECT -> {
                if (visitRoot == null || !level.hasChunkAt(visitRoot)) return false;
                var site = TapSite.inspect(level, visitRoot);
                if (!site.taps().contains(pos)) return false;
                int amount = ArboristHarvest.collectTap(level, host, pos);
                if (amount <= 0) return false;
                variables.set(partialSap, amount < TreeTapEntity.CAPACITY ? amount : 0);
                variables.set(bucket, Bucket.FULL);
                // A failed recovery leaves the empty tap for a later visit without undoing pickup.
                if (sustainable()) recoverDryTap(level, host, pos, site);
                syncFlight(host);
                return true;
            }
            case PICK -> {
                if (!belongsToVisit(level, pos, Job.PICK)) return false;
                var rule = state.getBlockHolder().getData(TreeProducts.FRUIT);
                var after = rule == null ? null : rule.pick(state);
                return after != null && ArboristHarvest.pick(level, host, pos, state, after, rule.drop());
            }
            case TAP -> {
                var rule = state.getBlockHolder().getData(TreeProducts.SAP);
                var cooldowns = SapCooldowns.in(level);
                if (rule == null || !belongsToVisit(level, pos, Job.TAP)
                    || !cooldowns.ready(visitRoot, level.getGameTime()) || !ArboristHarvest.tap(level, host, pos, visitRoot, rule)) return false;
                collection.removeIf(candidate -> candidate.job == Job.TAP);
                cooldowns.setUntil(visitRoot, level.getGameTime() + rule.cooldown());
                return true;
            }
            case CUT -> {
                return cutFromTrunk(level, host, bounds);
            }
            case CUT_LEAF -> {
                var kind = TreeProducts.forDecayingLeaf(state);
                return kind != null && kind.detached(level, pos) && ArboristHarvest.cut(level, host, pos, false, state,
                    kind, variables.get(cutting) == 1, kind.timber().wideTrunk() ? 4 : 1, false);
            }
            case HIVE -> {
                if (visitRoot == null || !level.hasChunkAt(visitRoot)
                    || !pos.equals(visitRoot) && !TreeVisit.attachedHives(level, visitRoot).contains(pos)) return false;
                var product = hiveProduct(host);
                if (product == null || !ArboristHarvest.harvestHive(level, host, pos, product)) return false;
                if (variables.get(hive) == 3) variables.set(combNext, product == HiveProduct.BOTTLE);
                return true;
            }
            default -> { return false; }
        }
    }
}
