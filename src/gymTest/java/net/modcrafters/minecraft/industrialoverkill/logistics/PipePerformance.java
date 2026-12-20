package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.common.item.BasicTransferModules;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;

/** Opt in with runGameTestServer -PpipePerformance. No timing thresholds in routine CI. */
@GameTestHolder("industrial_overkill_pipe_perf")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = "industrial_overkill")
public final class PipePerformance {
    private static final int TICKS = 3000;
    private static final int BATCH = BasicTransferModules.ITEM_BATCH;
    private static final int PERIOD = BasicTransferModules.INTERVAL;
    private static Samples recording;

    private static final class Samples {
        final ServerLevel level;
        final long[] ticks = new long[TICKS];
        final long[] pulses = new long[TICKS / PERIOD];
        final long[] handlers = new long[TICKS / PERIOD];
        int count, pulseCount, saveTick = -1, worstTick;
        long start, handlerTime, worst, worstHandler;
        boolean worstSave;

        Samples(ServerLevel level) { this.level = level; }

        void report(GameTestHelper h, String name) {
            h.assertTrue(count == ticks.length && pulseCount == pulses.length, "Incomplete sample " + count + "/" + pulseCount);
            Arrays.sort(ticks);
            Arrays.sort(pulses);
            Arrays.sort(handlers);
            LogUtils.getLogger().info(String.format(Locale.ROOT,
                "PIPE_PERF %s pulsePostMean=%.5f pulsePostMedian=%.5f pulsePostP95=%.5f pulsePostMax=%.5f worstServerTick=%d worstPost=%.5f save=%s",
                name, mean(handlers), percentile(handlers, 50), percentile(handlers, 95), percentile(handlers, 100),
                worstTick, worstHandler / 1e6, worstSave));
            LogUtils.getLogger().info(String.format(Locale.ROOT,
                "PIPE_PERF %s ticks=%d mean=%.5f median=%.5f p95=%.5f p99=%.5f max=%.5f pulses=%d pulseMean=%.5f pulseMedian=%.5f pulseP95=%.5f pulseMax=%.5f ms",
                name, count, mean(ticks), percentile(ticks, 50), percentile(ticks, 95), percentile(ticks, 99),
                percentile(ticks, 100), pulseCount, mean(pulses), percentile(pulses, 50), percentile(pulses, 95),
                percentile(pulses, 100)));
        }

        static double mean(long[] times) { return Arrays.stream(times).average().orElseThrow() / 1e6; }
        static double percentile(long[] times, int p) { return times[(times.length * p + 99) / 100 - 1] / 1e6; }
    }

    // Bracket the overworld post-tick handlers, including the real PipeNetwork tick, without changing production code.
    @SubscribeEvent(priority = EventPriority.HIGHEST) public static void begin(LevelTickEvent.Post event) {
        if (recording != null && event.getLevel() == recording.level) recording.start = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void end(LevelTickEvent.Post event) {
        if (recording != null && event.getLevel() == recording.level)
            recording.handlerTime = System.nanoTime() - recording.start;
    }

    @SubscribeEvent public static void save(LevelEvent.Save event) {
        if (recording != null && event.getLevel() == recording.level)
            recording.saveTick = recording.level.getServer().getTickCount();
    }

    @SubscribeEvent public static void record(ServerTickEvent.Post event) {
        var s = recording;
        if (s == null || s.count >= TICKS) return;
        var server = event.getServer();
        var times = server.getTickTimesNanos();
        long elapsed = times[server.getTickCount() % times.length];
        s.ticks[s.count++] = elapsed;
        if (s.level.getGameTime() % PERIOD == 0) {
            s.handlers[s.pulseCount] = s.handlerTime;
            s.pulses[s.pulseCount++] = elapsed;
        }
        if (elapsed > s.worst) {
            s.worst = elapsed;
            s.worstTick = server.getTickCount();
            s.worstHandler = s.handlerTime;
            s.worstSave = s.worstTick == s.saveTick;
        }
    }

    private record Lane(BarrelBlockEntity source, BarrelBlockEntity sink, AutomationInventory sender) {}

    private final List<Lane> lanes = new ArrayList<>();
    private final List<BlockPos> placed = new ArrayList<>();
    private final GameTestHelper h;
    private final ServerLevel level;
    private final BlockPos base;
    private long at = 600;
    private int before;

    private PipePerformance(GameTestHelper h) {
        this.h = h;
        level = h.getLevel();
        var chunk = new ChunkPos(h.absolutePos(new BlockPos(3, 2, 3)));
        base = new BlockPos(chunk.getMinBlockX(), 32, chunk.getMinBlockZ());
    }

    @GameTest(template = "gym_empty", timeoutTicks = 40000)
    public static void measureTwoHundredPipes(GameTestHelper h) {
        var run = new PipePerformance(h);
        run.schedule(20);
        run.schedule(1);
        h.runAtTickTime(run.at, h::succeed);
    }

    private void schedule(int routes) {
        int length = 200 / routes;
        String name = routes + "x" + length;
        h.runAtTickTime(at, () -> setup(routes));
        at += 500;
        sample(name + "_idle", false);
        h.runAtTickTime(at, () -> {
            for (var lane : lanes) {
                var pusher = new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.ITEM_PUSHER.type()));
                h.assertTrue(lane.sender.slots().insertItem(0, pusher, false).isEmpty(), "Cannot install pusher");
            }
        });
        at += (length + 40) * PERIOD;
        sample(name + "_active", true);
        h.runAtTickTime(at, () -> lanes.forEach(l -> l.sender.slots().extractItem(0, 1, false)));
        at += (length + 10) * PERIOD;
        h.runAtTickTime(at, () -> {
            h.assertTrue(PipeNetwork.in(level).shipmentCount() == 0, "Shipments did not drain");
            for (var lane : lanes) {
                int original = lane.source.getContainerSize() * 64;
                h.assertTrue(lane.source.countItem(Items.IRON_INGOT) + lane.sink.countItem(Items.IRON_INGOT) == original,
                    "Missing or duplicated ingots");
            }
            LogUtils.getLogger().info("PIPE_PERF {} drained={} items, conservation verified", name, delivered());
        });
        at += 100;
        sample(name + "_idle_after", false);
        h.runAtTickTime(at, () -> {
            for (var lane : lanes) {
                lane.source.clearContent();
                lane.sink.clearContent();
            }
            for (var pos : placed) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            placed.clear();
            lanes.clear();
        });
        at += 200;
    }

    private int delivered() {
        return lanes.stream().mapToInt(l -> l.sink.countItem(Items.IRON_INGOT)).sum();
    }

    private void sample(String name, boolean active) {
        h.runAtTickTime(at, () -> {
            int fields = PipeNetwork.in(level).shipmentCount();
            h.assertTrue(fields == (active ? 200 : 0), name + " started with " + fields + " shipments");
            before = delivered();
            recording = new Samples(level);
        });
        at += TICKS;
        h.runAtTickTime(at, () -> {
            var sample = recording;
            recording = null;
            sample.report(h, name);
            int fields = PipeNetwork.in(level).shipmentCount();
            int items = delivered() - before;
            LogUtils.getLogger().info("PIPE_PERF {} fields={} delivered={}", name, fields, items);
            h.assertTrue(items == (active ? lanes.size() * BATCH * TICKS / PERIOD : 0)
                && fields == (active ? 200 : 0), "Unexpected throughput on " + name);
        });
        at += PERIOD;
    }

    private void setup(int routes) {
        var pipe = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        h.assertTrue(level.shouldTickBlocksAt(base), "Benchmark chunk is not ticking");
        for (int lane = 0; lane < routes; lane++) {
            var path = new ArrayList<BlockPos>();
            if (routes == 1) {
                // Fold a single route into one chunk. Leave an air gap between adjacent runs.
                for (int row = 0; row < 20; row++) {
                    boolean east = row % 2 == 0;
                    int y = row * 2;
                    if (row > 0) path.add(base.offset(east ? 3 : 11, y - 1, 3));
                    if (row == 0) path.add(base.offset(2, y, 3));
                    for (int i = 0; i < 9; i++) path.add(base.offset(east ? 3 + i : 11 - i, y, 3));
                }
            } else {
                for (int i = 0; i < 10; i++) path.add(base.offset(2 + i, lane * 2, 3));
            }
            for (var pos : path) {
                level.setBlockAndUpdate(pos, Block.updateFromNeighbourShapes(pipe.defaultBlockState(), level, pos));
                placed.add(pos);
            }
            var start = path.getFirst();
            var end = path.getLast();
            var exit = routes == 1 ? Direction.WEST : Direction.EAST;
            var source = barrel(start.west());
            var sink = barrel(end.relative(exit));
            for (int i = 0; i < source.getContainerSize(); i++) source.setItem(i, new ItemStack(Items.IRON_INGOT, 64));
            var sender = ((CollarEntity) level.getBlockEntity(start)).configuration(Direction.WEST);
            var receiver = ((CollarEntity) level.getBlockEntity(end)).configuration(exit);
            for (var face : RelativeFace.values()) {
                sender.group(0).sides().set(face, IoMode.OUTPUT);
                receiver.group(0).sides().set(face, IoMode.INPUT);
            }
            lanes.add(new Lane(source, sink, sender));
        }
        h.assertTrue(placed.size() == 200 + 2 * routes, "Incorrect pipe count");
    }

    private BarrelBlockEntity barrel(BlockPos pos) {
        level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        placed.add(pos);
        return (BarrelBlockEntity) level.getBlockEntity(pos);
    }
}
