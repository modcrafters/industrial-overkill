package net.modcrafters.minecraft.industrialoverkill.client;

import java.util.List;
import java.util.WeakHashMap;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.arborist.ArboristProcessor;
import net.modcrafters.minecraft.industrialoverkill.arborist.ArboristModeButton;
import net.modcrafters.minecraft.industrialoverkill.arborist.CuttingSlot;
import net.modcrafters.minecraft.industrialoverkill.arborist.WoodpeckerFlight;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import zone.moddev.mc.lib.gui.client.ButtonRenderer;
import zone.moddev.mc.lib.gui.client.ElementDrawing;
import zone.moddev.mc.lib.gui.client.ElementRenderers;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class WoodpeckerRenderer implements BlockEntityRenderer<DefinedMachineEntity> {
    private static final ModelResourceLocation BIRD = ModelResourceLocation.standalone(FarmSupplies.id("block/mechanical_woodpecker"));
    private static final ModelResourceLocation WING = ModelResourceLocation.standalone(FarmSupplies.id("block/woodpecker_wing"));
    private static final ModelResourceLocation BUCKET = ModelResourceLocation.standalone(FarmSupplies.id("block/woodpecker_bucket"));
    private static final ModelResourceLocation SAP = ModelResourceLocation.standalone(FarmSupplies.id("block/woodpecker_sap"));
    private final WeakHashMap<DefinedMachineEntity, Attitude> attitudes = new WeakHashMap<>();

    private static final class Attitude {
        private float yaw, pitch;
        private double lastFrame;

        Attitude(float yaw, double time) {
            this.yaw = yaw;
            lastFrame = time;
        }

        void turn(Vec3 direction, double time) {
            float ticks = (float)Math.max(0, time - lastFrame);
            lastFrame = time;
            double horizontal = direction.horizontalDistance();
            if (horizontal > .001) {
                float desired = (float)Math.toDegrees(Math.atan2(direction.x, direction.z));
                yaw = Mth.approachDegrees(yaw, desired, 28 * ticks);
            }
            float desired = (float)-Math.toDegrees(Math.atan2(direction.y, horizontal));
            pitch = Mth.approach(pitch, Math.clamp(desired, -45, 45), 16 * ticks);
        }
    }

    @SubscribeEvent
    public static void screen(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            ElementRenderers.GLOBAL.register(ArboristModeButton.class, WoodpeckerRenderer::drawArboristMode);
            ElementRenderers.GLOBAL.registerForeground(CuttingSlot.class, WoodpeckerRenderer::shadeCuttingSlot);
        });
    }

    private static void drawArboristMode(ArboristModeButton button, ElementRenderers.Context context) {
        if (button.enabled(context.access().state())) {
            ButtonRenderer.draw(button, context);
        } else {
            drawLockedMode(button, context);
        }
        if (context.value() instanceof Number n && n.intValue() == 0) {
            var r = context.bounds();
            var g = context.graphics();
            g.fill(r.right() - 8, r.bottom() - 6, r.right() - 1, r.bottom() - 1, 0xff652f38);
            g.fill(r.right() - 7, r.bottom() - 5, r.right() - 2, r.bottom() - 2, 0xffbc5662);
            g.fill(r.right() - 6, r.bottom() - 4, r.right() - 3, r.bottom() - 3, 0xffffe8d6);
        }
    }

    private static void drawLockedMode(ArboristModeButton button, ElementRenderers.Context context) {
        var graphics = context.graphics();
        var rect = context.bounds();
        graphics.fill(rect.x(), rect.y(), rect.right(), rect.bottom(), 0xffababab);
        graphics.renderOutline(rect.x(), rect.y(), rect.width(), rect.height(), 0xff858585);
        button.iconFor(context.value()).ifPresent(icon -> {
            graphics.setColor(1, 1, 1, .8f);
            try {
                ElementDrawing.blit(graphics, icon, rect.x() + (rect.width() - 16) / 2,
                    rect.y() + (rect.height() - 16) / 2, 16, 16);
            } finally {
                graphics.setColor(1, 1, 1, 1);
            }
        });
    }

    private static void shadeCuttingSlot(CuttingSlot slot, ElementRenderers.Context context) {
        var access = context.access();
        var mode = access.find("cutting_mode").map(button -> access.value(button, false)).orElse(null);
        if (!(mode instanceof Number n) || n.intValue() != 0) return;
        var graphics = context.graphics();
        var rect = context.bounds();
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 250);
        graphics.fill(rect.x() + 1, rect.y() + 1, rect.right() - 1, rect.bottom() - 1, 0x55b4b4b4);
        graphics.pose().popPose();
    }

    @SubscribeEvent
    public static void models(ModelEvent.RegisterAdditional event) {
        event.register(BIRD);
        event.register(WING);
        event.register(BUCKET);
        event.register(SAP);
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(MachineContent.entityType(FarmSupplies.id("arborist_rig")), ctx -> new WoodpeckerRenderer());
    }

    @Override
    public void render(DefinedMachineEntity rig, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var level = rig.getLevel();
        if (level == null) return;
        var dock = rig.getBlockPos().above();
        var flight = ArboristProcessor.from(rig);
        double time = level.getGameTime() + partial;
        var from = flight.bird(dock).subtract(dock);
        var to = flight.next(dock).subtract(dock);
        var path = flight.flightPath();
        if (path.size() < 3 || !(path.get(1).equals(from) && path.get(2).equals(to)
            || from.equals(to) && path.get(2).equals(from))) {
            // Old saves, cancelled hops, and a freshly placed rig have no usable preview.
            path = List.of(from, from, to);
        }
        boolean stopped = switch (flight.executionStatus()) {
            case HELD, PAUSED -> true;
            default -> from.equals(to);
        };
        int last = stopped ? 2 : path.size() - 1;
        var motion = WoodpeckerFlight.sample(path, last, time - flight.departure(),
            (a, b) -> ArboristProcessor.open(level, dock.offset(a), dock.offset(b)));
        var center = motion.center().add(Vec3.atLowerCornerOf(dock));
        var cell = BlockPos.containing(center);
        if (!ArboristProcessor.clearFlightSpace(level, center, center)) return;
        var local = center.subtract(Vec3.atLowerCornerOf(rig.getBlockPos()));
        float lift = (float)Math.min(1, center.distanceTo(Vec3.atCenterOf(dock)) * 2);
        var heading = lift > .001 ? flight.heading() : rig.facing().getOpposite();
        var direction = motion.velocity().lengthSqr() > .0001 ? motion.velocity() : Vec3.atLowerCornerOf(heading.getNormal());
        var scanned = flight.scannedBlock();
        var ground = scanned == null ? null : Vec3.atBottomCenterOf(scanned).add(0, .01, 0);
        if (ground != null) direction = ground.subtract(center);
        var attitude = attitudes.computeIfAbsent(rig, key -> new Attitude(-rig.facing().getOpposite().toYRot(), time));
        attitude.turn(direction, time);
        var lightAtBird = LevelRenderer.getLightColor(level, cell);
        pose.pushPose();
        pose.translate(local.x, local.y, local.z);
        pose.mulPose(Axis.YP.rotationDegrees(attitude.yaw));
        double peck = (time - flight.peck()) / ArboristProcessor.HOP_TICKS;
        float nod = peck >= 0 && peck < 1 ? (float)Math.sin(peck * Math.PI) * 18 : 0;
        pose.mulPose(Axis.XP.rotationDegrees(attitude.pitch + nod));
        pose.scale(.6f, .6f, .6f);
        pose.translate(-.5, -.5, -.5);
        draw(BIRD, pose, buffers, lightAtBird, overlay);
        if (flight.bucket() != ArboristProcessor.Bucket.NONE) {
            pose.pushPose();
            // Pivot at the gold beak tip. The handle follows the head while the pail hangs upright.
            pose.translate(.5, 10.5 / 16, 15.75 / 16);
            float swing = stopped ? 0 : (float)Math.sin(time * .65) * 7 * lift;
            pose.mulPose(Axis.XP.rotationDegrees(swing - attitude.pitch - nod));
            pose.translate(-.5, -15.5 / 16, -.5);
            draw(BUCKET, pose, buffers, lightAtBird, overlay);
            if (flight.bucket() == ArboristProcessor.Bucket.FULL) draw(SAP, pose, buffers, lightAtBird, overlay);
            pose.popPose();
        }
        for (int side : new int[]{-1, 1}) {
            pose.pushPose();
            pose.translate((8 + side * 3) / 16d, 9 / 16d, 7 / 16d);
            pose.mulPose(Axis.ZP.rotationDegrees(side * lift * (45 + 40 * (float)Math.sin(time * 1.4))));
            pose.scale(side, 1, 1);
            draw(WING, pose, buffers, lightAtBird, overlay);
            pose.popPose();
        }
        pose.popPose();
        if (ground != null) {
            var end = ground.subtract(Vec3.atLowerCornerOf(rig.getBlockPos()));
            var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()
                .subtract(Vec3.atLowerCornerOf(rig.getBlockPos()));
            for (int side : new int[]{-1, 1}) {
                // Centers of the two exposed ends of the eye bar, in the bird model's own coordinates.
                var eye = new Vector3f(side * 2.95f, 3.15f, 2.65f).mul(.6f / 16)
                    .rotateX((float)Math.toRadians(attitude.pitch + nod)).rotateY((float)Math.toRadians(attitude.yaw));
                scanBeam(local.add(eye.x, eye.y, eye.z), end, camera, pose, buffers);
            }
        }
    }

    private static void scanBeam(Vec3 eye, Vec3 end, Vec3 camera, PoseStack pose, MultiBufferSource buffers) {
        var width = end.subtract(eye).cross(camera.subtract(eye)).normalize().scale(.012);
        var vertices = buffers.getBuffer(RenderType.debugStructureQuads());
        var matrix = pose.last();
        for (var point : List.of(eye.subtract(width), eye.add(width), end.add(width), end.subtract(width))) {
            vertices.addVertex(matrix, (float)point.x, (float)point.y, (float)point.z).setColor(0x556aff78);
        }
    }

    private static void draw(ModelResourceLocation part, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var mc = Minecraft.getInstance();
        mc.getBlockRenderer().getModelRenderer().renderModel(pose.last(),
            buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS)), null, mc.getModelManager().getModel(part),
            1, 1, 1, light, overlay, ModelData.EMPTY, null);
    }

    @Override
    public AABB getRenderBoundingBox(DefinedMachineEntity rig) {
        var dock = rig.getBlockPos().above();
        var flight = ArboristProcessor.from(rig);
        var bounds = new AABB(rig.getBlockPos()).minmax(new AABB(flight.bird(dock))).minmax(new AABB(flight.next(dock)));
        for (var cell : flight.flightPath()) bounds = bounds.minmax(new AABB(dock.offset(cell)));
        var level = rig.getLevel();
        var scanned = level == null ? null : flight.scannedBlock();
        if (scanned != null) bounds = bounds.minmax(new AABB(scanned));
        return bounds;
    }
}
