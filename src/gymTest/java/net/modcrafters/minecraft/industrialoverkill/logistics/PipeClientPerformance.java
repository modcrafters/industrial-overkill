package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.common.item.BasicTransferModules;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.client.PipeRenderProbe;
import net.modcrafters.minecraft.industrialoverkill.client.PipeCargoLodTest;
import org.lwjgl.glfw.GLFW;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;

/** Opt-in integrated-client run. Only the initial fill and final drain are fast-forwarded. */
@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, value = Dist.CLIENT)
public final class PipeClientPerformance {
    private enum Layer { EMPTY, FIELDS, ITEMS, BOTH, HIDDEN }

    private record Scene(int routes, Layer layer) {
        boolean active() { return routes != 0 && layer != Layer.EMPTY; }
        @Override public String toString() {
            if (routes == 0) return "no_pipes";
            String layout = routes == 1 ? "series_200" : "parallel_20x10";
            return layer == Layer.BOTH ? layout : layout + "_" + layer.name().toLowerCase(Locale.ROOT);
        }
    }

    private static final Scene[] CASES = scenes();

    private static Scene[] scenes() {
        var cases = new ArrayList<Scene>();
        cases.add(new Scene(0, Layer.EMPTY));
        for (int routes : new int[] {1, 20}) {
            if (Boolean.getBoolean("industrialoverkill.pipeLayers")) {
                for (var layer : Layer.values()) cases.add(new Scene(routes, layer));
            } else cases.add(new Scene(routes, Layer.BOTH));
        }
        return cases.toArray(Scene[]::new);
    }
    private static final List<String> REPORT = new ArrayList<>();
    private static final List<BlockPos> PLACED = new ArrayList<>(), ENDS = new ArrayList<>();
    private static final List<BarrelBlockEntity> BARRELS = new ArrayList<>();
    private static final List<AutomationInventory> SENDERS = new ArrayList<>();
    private static final List<Double> FRAMES = new ArrayList<>(), RENDER = new ArrayList<>();
    private static final boolean ENABLED = Boolean.getBoolean("industrialoverkill.pipeClientPerformance");
    private static final long DEADLINE = System.currentTimeMillis() + 600000;
    private static volatile boolean ready, finished;
    private static boolean started, initialized, measuring;
    private static int phase, ticks, full, min, max, fields, before;
    private static long start, last, orbitStart;
    private static final AABB[] CORNERS = {
        corner(-14, 100), corner(-14, 121), corner(15, 100), corner(15, 121)
    };

    private static AABB corner(int x, int y) {
        return new AABB(x, y, 10, x + .01, y + .01, 10.01);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (!ENABLED || finished) return;
        var mc = Minecraft.getInstance();
        try {
            if (System.currentTimeMillis() > DEADLINE) throw new AssertionError("Client benchmark timeout");
            if (!started && mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen) {
                PipeCargoLodTest.main(new String[0]);
                checkWindow(mc);
                PipeRenderProbe.checkFluidCache();
                started = true;
                mc.createWorldOpenFlows().createFreshLevel("pipes-" + System.currentTimeMillis(),
                    new LevelSettings("Pipe performance", GameType.CREATIVE, false, Difficulty.PEACEFUL,
                        true, new GameRules(), WorldDataConfiguration.DEFAULT), new WorldOptions(1, false, false),
                    r -> r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                        .value().createWorldDimensions(), mc.screen);
            }
            if (mc.level == null || mc.player == null) return;
            if (!initialized) {
                initialized = true;
                mc.options.hideGui = true;
                REPORT.add("scene,frames,fps,mean_ms,p95_ms,p99_ms,render_mean_ms,render_p95_ms,exact_frames,min_fields,max_fields");
                change(mc);
                return;
            }
            if (mc.player.tickCount % 20 == 0) checkWindow(mc);
            if (!ready || mc.screen != null || mc.getOverlay() != null) return;
            if (ticks == 0) orbitStart = System.nanoTime();
            ticks++;
            if (ticks == 120) {
                var window = mc.getWindow();
                if (window.getFramerateLimit() != Integer.getInteger("industrialoverkill.pipeFps", 240) || mc.options.enableVsync().get())
                    throw new AssertionError("Unexpected frame limiter " + window.getFramerateLimit());
                LogUtils.getLogger().info("PIPE_CLIENT {} {}x{} cap={} vsync={} fields={}", CASES[phase],
                    window.getWidth(), window.getHeight(), window.getFramerateLimit() >= 260 ? "unlimited" : window.getFramerateLimit(), mc.options.enableVsync().get(), PipeRenderProbe.samples());
                Screenshot.grab(mc.gameDirectory, CASES[phase] + ".png", mc.getMainRenderTarget(), ignored -> {});
            }
            if (ticks == 180) {
                FRAMES.clear();
                RENDER.clear();
                last = 0;
                min = Integer.MAX_VALUE;
                max = full = 0;
                measuring = true;
            }
            if (ticks == 580) {
                measuring = false;
                report(mc);
                ready = false;
                ticks = 0;
                phase++;
                change(mc);
            }
        } catch (Throwable t) { fail(t); }
    }

    private static void checkWindow(Minecraft mc) {
        var w = mc.getWindow();
        long handle = w.getWindow();
        var monitor = w.findBestMonitor();
        boolean visible = GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_VISIBLE) != 0;
        boolean minimized = GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_ICONIFIED) != 0;
        boolean focused = GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_FOCUSED) != 0;
        int x = w.getX() + w.getScreenWidth() / 2, y = w.getY() + w.getScreenHeight() / 2;
        boolean onScreen = monitor != null && x >= monitor.getX() && y >= monitor.getY()
            && x < monitor.getX() + monitor.getCurrentMode().getWidth()
            && y < monitor.getY() + monitor.getCurrentMode().getHeight();
        if (!started || !visible || minimized || !onScreen || !focused)
            LogUtils.getLogger().info("PIPE_WINDOW center={},{} visible={} minimized={} focused={} monitor={}",
                x, y, visible, minimized, focused, monitor);
        if (!visible || minimized || !onScreen || !focused)
            throw new AssertionError("Benchmark requires a focused, visible window on a monitor");
    }

    private static void change(Minecraft mc) {
        if (phase < CASES.length) {
            var layer = CASES[phase].layer();
            PipeRenderProbe.layers(layer == Layer.ITEMS || layer == Layer.BOTH, layer == Layer.FIELDS || layer == Layer.BOTH);
        }
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            try {
                var player = server.getPlayerList().getPlayers().getFirst();
                var level = player.serverLevel();
                if (phase == 0) {
                    level.setDayTime(6000);
                    level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
                    level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
                    level.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
                    level.setBlockAndUpdate(new BlockPos(0, 108, -12), Blocks.STONE.defaultBlockState());
                    for (int x = -26; x <= 26; x++) for (int y = 94; y <= 126; y++)
                        level.setBlock(new BlockPos(x, y, 12), Blocks.GRAY_CONCRETE.defaultBlockState(), 2);
                    player.connection.teleport(0.5, 109, -11.5, 0, 0);
                }
                if (phase > 0 && CASES[phase - 1].active()) {
                    int count = delivered() - before;
                    LogUtils.getLogger().info("PIPE_CLIENT {} live deliveries={} items", CASES[phase - 1], count);
                    if (count <= 0 || PipeNetwork.in(level).shipmentCount() != 200)
                        throw new AssertionError("Traffic stopped");
                }
                if (phase == CASES.length) {
                    finished = true;
                    LogUtils.getLogger().info("PIPE_CLIENT_PASS");
                    mc.execute(mc::stop);
                    return;
                }
                var scene = CASES[phase];
                if (phase > 0 && scene.routes() != CASES[phase - 1].routes()) {
                    if (!PLACED.isEmpty()) clear(level);
                    setup(level, scene.routes());
                }
                if (scene.active() && !CASES[phase - 1].active()) fill(level, scene.routes());
                if (!scene.active() && PipeNetwork.in(level).shipmentCount() != 0)
                    throw new AssertionError("Unexpected traffic in empty scene");
                before = delivered();
                ready = true;
            } catch (Throwable t) { fail(t); }
        });
    }

    private static int delivered() {
        int total = 0;
        for (int i = 1; i < BARRELS.size(); i += 2) total += BARRELS.get(i).countItem(Items.IRON_INGOT);
        return total;
    }

    private static void clear(ServerLevel level) {
        var network = PipeNetwork.in(level);
        for (var sender : SENDERS) sender.slots().extractItem(0, 1, false);
        for (int i = 0; i < 200; i++) network.advance(level);
        if (network.shipmentCount() != 0) throw new AssertionError("Failed to drain series");
        BARRELS.forEach(BarrelBlockEntity::clearContent);
        for (var pos : PLACED) level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        BARRELS.clear();
        SENDERS.clear();
        PLACED.clear();
        ENDS.clear();
    }

    private static void setup(ServerLevel level, int routes) {
        var pipe = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        for (int lane = 0; lane < routes; lane++) {
            var path = new ArrayList<BlockPos>();
            if (routes == 1) {
                for (int row = 0; row < 10; row++) {
                    int y = 101 + 2 * row;
                    boolean east = row % 2 == 0;
                    if (row > 0) path.add(new BlockPos(east ? -9 : 9, y - 1, 10));
                    if (row == 0) path.add(new BlockPos(-10, y, 10));
                    for (int i = 0; i < 19; i++) path.add(new BlockPos(east ? i - 9 : 9 - i, y, 10));
                }
            } else {
                for (int i = 0; i < 10; i++) path.add(new BlockPos((lane < 10 ? -12 : 3) + i, 101 + 2 * (lane % 10), 10));
            }
            for (var pos : path) {
                level.setBlockAndUpdate(pos, Block.updateFromNeighbourShapes(pipe.defaultBlockState(), level, pos));
                PLACED.add(pos);
            }
            var first = path.getFirst();
            var last = path.getLast();
            var exit = routes == 1 ? Direction.WEST : Direction.EAST;
            var source = barrel(level, first.west());
            barrel(level, last.relative(exit));
            for (int i = 0; i < source.getContainerSize(); i++) source.setItem(i, new ItemStack(Items.IRON_INGOT, 64));
            var sender = ((CollarEntity) level.getBlockEntity(first)).configuration(Direction.WEST);
            var receiver = ((CollarEntity) level.getBlockEntity(last)).configuration(exit);
            for (var face : RelativeFace.values()) {
                sender.group(0).sides().set(face, IoMode.OUTPUT);
                receiver.group(0).sides().set(face, IoMode.INPUT);
            }
            SENDERS.add(sender);
            ENDS.add(first);
            ENDS.add(last);
        }
    }

    private static void fill(ServerLevel level, int routes) {
        for (var sender : SENDERS) {
            var module = new ItemStack(BuiltInRegistries.ITEM.get(BasicTransferModules.ITEM_PUSHER.type()));
            if (!sender.slots().insertItem(0, module, false).isEmpty()) throw new AssertionError("No pusher");
        }
        var network = PipeNetwork.in(level);
        for (int i = 0; i < 200 / routes; i++) {
            network.advance(level);
            ENDS.forEach(network::offer);
            network.dispatch(level);
        }
        if (network.shipmentCount() != 200) throw new AssertionError("Incomplete load " + network.shipmentCount());
    }

    private static BarrelBlockEntity barrel(ServerLevel level, BlockPos pos) {
        level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        PLACED.add(pos);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos);
        BARRELS.add(barrel);
        return barrel;
    }

    @SubscribeEvent public static void pre(RenderFrameEvent.Pre event) {
        if (!ENABLED || finished || !ready || ticks == 0) return;
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        // Same yaw/pitch path as MouseHandler.turnPlayer, independent of desktop input and frame rate.
        double angle = (System.nanoTime() - orbitStart) * (2 * Math.PI / 4e9);
        player.turn((4 * Math.cos(angle) - player.getYRot()) / .15, (4 * Math.sin(angle) - player.getXRot()) / .15);
        if (!measuring) return;
        fields = -1;
        start = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void visible(RenderLevelStageEvent event) {
        if (!measuring || event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        // The renderer has discarded expired samples. Check the bounds of the entire fixed, single-plane fixture.
        fields = PipeRenderProbe.samples();
        var layer = CASES[phase].layer();
        if ((layer == Layer.ITEMS || layer == Layer.BOTH)
            && (PipeRenderProbe.batchedItems() != fields || PipeRenderProbe.spriteItems() != fields)) {
            fail(new AssertionError("Expected " + fields + " batched sprites, got " + PipeRenderProbe.spriteItems()));
            return;
        }
        for (var corner : CORNERS) {
            if (!event.getFrustum().isVisible(corner)
                || event.getCamera().getPosition().distanceToSqr(corner.minX, corner.minY, corner.minZ) >= 64 * 64) {
                fail(new AssertionError("Fixture outside view"));
                return;
            }
        }
    }

    @SubscribeEvent public static void post(RenderFrameEvent.Post event) {
        if (!measuring) return;
        long now = System.nanoTime();
        if (last != 0) {
            FRAMES.add((now - last) / 1e6);
            RENDER.add((now - start) / 1e6);
            min = Math.min(min, fields);
            max = Math.max(max, fields);
            if (fields == (CASES[phase].active() ? 200 : 0)) full++;
        }
        last = now;
    }

    private static void report(Minecraft mc) throws Exception {
        double total = FRAMES.stream().mapToDouble(v -> v).sum();
        double[] frames = FRAMES.stream().mapToDouble(v -> v).sorted().toArray();
        double[] render = RENDER.stream().mapToDouble(v -> v).sorted().toArray();
        String row = String.format(Locale.ROOT, "%s,%d,%.2f,%.4f,%.4f,%.4f,%.4f,%.4f,%d,%d,%d",
            CASES[phase], frames.length, frames.length * 1000 / total, total / frames.length, p(frames, .95),
            p(frames, .99), Arrays.stream(render).average().orElseThrow(), p(render, .95), full, min, max);
        REPORT.add(row);
        Files.write(mc.gameDirectory.toPath().resolve("results.csv"), REPORT);
        LogUtils.getLogger().info("PIPE_CLIENT {}", row);
        if (full == 0 || min < 0 || (!CASES[phase].active() && max != 0)) throw new AssertionError("No complete view of " + CASES[phase]);
    }

    private static double p(double[] times, double fraction) { return times[(int) Math.ceil(times.length * fraction) - 1]; }

    private static void fail(Throwable t) {
        finished = true;
        measuring = false;
        LogUtils.getLogger().error("PIPE_CLIENT_FAIL", t);
        Minecraft.getInstance().execute(() -> Minecraft.getInstance().stop());
    }
}
