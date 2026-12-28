package net.modcrafters.minecraft.industrialoverkill.client;

import zone.moddev.mc.lib.client.WorldLink;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Collections;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.modcrafters.minecraft.industrialoverkill.wireless.EmitterEntity;
import net.modcrafters.minecraft.industrialoverkill.wireless.TransmitterState;
import net.modcrafters.minecraft.industrialoverkill.wireless.WirelessScreenElements.Overlay;
import net.modcrafters.minecraft.industrialoverkill.wireless.WirelessScreenElements.OverlayButton;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;
import zone.moddev.mc.lib.gui.client.ElementBehavior;
import zone.moddev.mc.lib.gui.client.ElementBehaviors;
import zone.moddev.mc.lib.gui.client.ElementRenderers;
import zone.moddev.mc.lib.gui.client.WorkingAreaDisplay;
import zone.moddev.mc.lib.gui.runtime.MachineMenu;

/** Per-client selections live as long as the particular loaded transmitter. */
final class TransmitterOverlay implements ElementBehavior {
    private static final int SPARK_INTERVAL_TICKS = 24;
    private static final double SPARK_BLOCKS_PER_TICK = .14;
    private static final Set<TransmitterState> VISIBLE_LINKS = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<TransmitterState, CompoundTag> ACTIVE_AREAS = new WeakHashMap<>();
    private final Overlay mode;

    private TransmitterOverlay(Overlay mode) { this.mode = mode; }

    static void register() {
        NeoForge.EVENT_BUS.addListener(TransmitterOverlay::drawOverlays);
        ElementBehaviors.GLOBAL.register(OverlayButton.class, (button, access) -> new TransmitterOverlay(button.mode));
        ElementRenderers.GLOBAL.registerOverlay(OverlayButton.class, (button, context) -> {
            var emitter = openEmitter();
            if (emitter != null && (button.mode == Overlay.RANGE
                ? ACTIVE_AREAS.containsKey(emitter) : VISIBLE_LINKS.contains(emitter))) {
                var r = context.bounds();
                context.graphics().renderOutline(r.x() + 1, r.y() + 1, r.width() - 2, r.height() - 2, channelColor(emitter));
            }
        });
    }

    private static TransmitterState openEmitter() {
        var player = Minecraft.getInstance().player;
        return player != null && player.containerMenu instanceof MachineMenu menu
            && menu.blockEntity instanceof TransmitterState.Source source && source.transmitter().channel() != null
            ? source.transmitter() : null;
    }

    private void toggle() {
        var emitter = openEmitter();
        if (emitter == null) return;
        if (mode == Overlay.RANGE) {
            var data = areaData(emitter);
            WorkingAreaDisplay.toggle(data);
            if (WorkingAreaDisplay.visible(data)) ACTIVE_AREAS.put(emitter, data);
            else ACTIVE_AREAS.remove(emitter);
        }
        else if (!VISIBLE_LINKS.add(emitter)) VISIBLE_LINKS.remove(emitter);
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
    }

    @Override public boolean focusable() { return true; }
    @Override public Click mouseClicked(double x, double y, int button) {
        if (button != 0) return Click.PASS;
        toggle();
        return Click.CONSUME;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            // MMDLib consumes unhandled keys while this toggle has keyboard focus.
            Minecraft.getInstance().screen.onClose();
            return true;
        }
        if (key != GLFW.GLFW_KEY_ENTER && key != GLFW.GLFW_KEY_SPACE) return false;
        toggle();
        return true;
    }

    private static CompoundTag areaData(TransmitterState emitter) {
        var pos = emitter.owner().getBlockPos();
        var bounds = emitter.workBounds();
        var data = new CompoundTag();
        data.putString("dimension", emitter.owner().getLevel().dimension().location().toString());
        data.putLong("origin", pos.asLong());
        data.putString("processor", "wireless_transmission");
        data.putBoolean("available", true);
        data.putInt("color", channelColor(emitter));
        data.putDouble("minX", bounds.minX);
        data.putDouble("minY", bounds.minY);
        data.putDouble("minZ", bounds.minZ);
        data.putDouble("maxX", bounds.maxX);
        data.putDouble("maxY", bounds.maxY);
        data.putDouble("maxZ", bounds.maxZ);
        return data;
    }

    private static int channelColor(TransmitterState emitter) {
        return FastColor.ARGB32.lerp(.3f, emitter.channel().getTextureDiffuseColor() | 0xff000000, -1);
    }

    private static void drawOverlays(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || (ACTIVE_AREAS.isEmpty() && VISIBLE_LINKS.isEmpty())) return;
        var client = Minecraft.getInstance();
        var camera = event.getCamera().getPosition();
        var buffers = client.renderBuffers().bufferSource();
        var layer = RenderType.debugStructureQuads();
        var pose = event.getPoseStack();
        var areas = ACTIVE_AREAS.entrySet().iterator();
        while (areas.hasNext()) {
            var entry = areas.next();
            var emitter = entry.getKey();
            var data = entry.getValue();
            if (emitter.owner().isRemoved() || emitter.owner().getLevel() != client.level || !WorkingAreaDisplay.visible(data)) {
                areas.remove();
                continue;
            }
            if (emitter.channel() == null) {
                data.putBoolean("available", false);
                WorkingAreaDisplay.update(data);
                areas.remove();
                continue;
            }
            int color = channelColor(emitter);
            var bounds = emitter.workBounds();
            if (data.getInt("color") != color || data.getDouble("minX") != bounds.minX) {
                data = areaData(emitter);
                entry.setValue(data);
                WorkingAreaDisplay.update(data);
            }
            var pos = emitter.owner().getBlockPos();
            if (pos.distToCenterSqr(camera) > 128 * 128) continue;
            var box = bounds.inflate(.002).move(-camera.x, -camera.y, -camera.z);
            var faces = buffers.getBuffer(layer);
            for (var face : Direction.values()) {
                LevelRenderer.renderFace(pose, faces, face, (float) box.minX, (float) box.minY, (float) box.minZ,
                    (float) box.maxX, (float) box.maxY, (float) box.maxZ, FastColor.ARGB32.red(color) / 255f,
                    FastColor.ARGB32.green(color) / 255f, FastColor.ARGB32.blue(color) / 255f, .18f);
            }
        }
        buffers.endBatch(layer);
        var links = VISIBLE_LINKS.iterator();
        while (links.hasNext()) {
            var emitter = links.next();
            var owner = emitter.owner();
            if (owner.isRemoved() || owner.getLevel() != client.level || emitter.channel() == null) {
                links.remove();
                continue;
            }
            var origin = owner.getBlockPos();
            if (emitter.receivers().isEmpty() || origin.distToCenterSqr(camera) > 128 * 128) continue;
            pose.pushPose();
            pose.translate(origin.getX() - camera.x, origin.getY() - camera.y, origin.getZ() - camera.z);
            drawLinks(emitter, pose, buffers.getBuffer(RenderType.lightning()), channelColor(emitter),
                event.getPartialTick().getGameTimeDeltaPartialTick(false));
            pose.popPose();
        }
        buffers.endBatch(RenderType.lightning());
    }

    private static void drawLinks(TransmitterState emitter, PoseStack pose, VertexConsumer vertices, int color, float partialTick) {
        var start = new Vec3(.5, .5, .5);
        if (emitter.owner() instanceof EmitterEntity antenna) {
            var tip = new PoseStack();
            TeslaArcRenderer.moveToEmitterTip(tip, antenna.getBlockState().getValue(BlockStateProperties.FACING));
            start = new Vec3(tip.last().pose().getTranslation(new Vector3f()));
        }
        int core = (FastColor.ARGB32.lerp(.55f, color, -1) & 0x00ffffff) | 0x80000000;
        int glow = (color & 0x00ffffff) | 0x30000000;
        int sparkGlow = (emitter.channel().getTextureDiffuseColor() & 0x00ffffff) | 0xa0000000;
        long tick = emitter.owner().getLevel().getGameTime();
        for (var pos : emitter.receivers()) {
            if (!emitter.owner().getLevel().hasChunkAt(pos)) continue;
            var end = Vec3.atCenterOf(pos.subtract(emitter.owner().getBlockPos()));
            var delta = end.subtract(start);
            var axis = delta.normalize();
            pose.pushPose();
            pose.translate(start.x, start.y, start.z);
            pose.mulPose(new Quaternionf().rotationTo(0, 1, 0, (float) axis.x, (float) axis.y, (float) axis.z));
            var beamEnd = new Vec3(0, delta.length(), 0);
            var matrix = pose.last().pose();
            var beam = new WorldLink(Vec3.ZERO, beamEnd);
            beam.tube(vertices, matrix, .0306f, core);
            beam.tube(vertices, matrix, .0504f, glow);
            drawSparks(vertices, matrix, beamEnd.y, tick, partialTick, Mth.getSeed(pos) ^ emitter.owner().getBlockPos().asLong(),
                color, sparkGlow);
            pose.popPose();
        }
    }

    private static void drawSparks(VertexConsumer vertices, Matrix4f matrix, double length, long tick, float partialTick,
                                   long seed, int core, int glow) {
        long linkTick = tick + Math.floorMod(seed, SPARK_INTERVAL_TICKS);
        double age = Math.floorMod(linkTick, SPARK_INTERVAL_TICKS) + (double) partialTick;
        long launch = Math.floorDiv(linkTick, SPARK_INTERVAL_TICKS);
        for (; age * SPARK_BLOCKS_PER_TICK < length; age += SPARK_INTERVAL_TICKS, launch--) {
            double y = age * SPARK_BLOCKS_PER_TICK;
            double reach = Math.min(.18, Math.min(y, length - y));
            if (reach < .03) continue;
            var random = new Random(seed ^ (launch * 0x9E3779B97F4A7C15L));
            double angle = random.nextDouble() * Math.PI * 2;
            var peak = new Vec3(reach * Math.cos(angle), y, reach * Math.sin(angle));
            // Keep the discharge on the same side of the beam while its smaller bends flicker.
            random.setSeed(random.nextLong() ^ (long) (age / 3));
            TeslaArcRenderer.arc(vertices, matrix, random, new Vec3(0, y - reach, 0), peak, 3, .005f, core, glow);
            TeslaArcRenderer.arc(vertices, matrix, random, peak, new Vec3(0, y + reach, 0), 3, .005f, core, glow);
        }
    }

}
