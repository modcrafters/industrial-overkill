package net.modcrafters.minecraft.industrialoverkill.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.arborist.ArboristProcessor;
import net.modcrafters.minecraft.industrialoverkill.arborist.CuttingSlot;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import zone.moddev.mc.lib.gui.client.ElementRenderers;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class WoodpeckerRenderer implements BlockEntityRenderer<DefinedMachineEntity> {
    private static final ModelResourceLocation BIRD = ModelResourceLocation.standalone(FarmSupplies.id("block/mechanical_woodpecker"));
    private static final ModelResourceLocation WING = ModelResourceLocation.standalone(FarmSupplies.id("block/woodpecker_wing"));

    @SubscribeEvent
    public static void screen(FMLClientSetupEvent event) {
        event.enqueueWork(() -> ElementRenderers.GLOBAL.registerForeground(CuttingSlot.class, (slot, context) -> {
            var access = context.access();
            var mode = access.find("cutting_mode").map(button -> access.value(button, false)).orElse(null);
            if (!(mode instanceof Number n) || n.intValue() != 0) return;
            var graphics = context.graphics();
            var rect = context.bounds();
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 250);
            graphics.fill(rect.x() + 1, rect.y() + 1, rect.right() - 1, rect.bottom() - 1, 0x70505050);
            graphics.pose().popPose();
        }));
    }

    @SubscribeEvent
    public static void models(ModelEvent.RegisterAdditional event) {
        event.register(BIRD);
        event.register(WING);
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
        var from = flight.bird(dock);
        var to = flight.next(dock);
        if (!ArboristProcessor.open(level, from, from)) return;
        if (!ArboristProcessor.open(level, from, to)) to = from;
        double time = level.getGameTime() + partial;
        double progress = Math.clamp((time - flight.departure()) / ArboristProcessor.HOP_TICKS, 0, 1);
        var center = Vec3.atCenterOf(from).lerp(Vec3.atCenterOf(to), progress);
        var local = center.subtract(Vec3.atLowerCornerOf(rig.getBlockPos()));
        boolean flying = !to.equals(dock) || !from.equals(dock);
        var heading = flying ? flight.heading() : rig.facing().getOpposite();
        var lightAtBird = LevelRenderer.getLightColor(level, net.minecraft.core.BlockPos.containing(center));
        pose.pushPose();
        pose.translate(local.x, local.y, local.z);
        pose.mulPose(Axis.YP.rotationDegrees(heading.getAxis().isVertical() ? -rig.facing().toYRot() : -heading.toYRot()));
        double peck = (time - flight.peck()) / ArboristProcessor.HOP_TICKS;
        float nod = peck >= 0 && peck < 1 ? (float)Math.sin(peck * Math.PI) * 18 : 0;
        pose.mulPose(Axis.XP.rotationDegrees(-heading.getStepY() * 55 + nod));
        pose.scale(.6f, .6f, .6f);
        pose.translate(-.5, -.5, -.5);
        draw(BIRD, pose, buffers, lightAtBird, overlay);
        for (int side : new int[]{-1, 1}) {
            pose.pushPose();
            pose.translate((8 + side * 3) / 16d, 9 / 16d, 7 / 16d);
            pose.mulPose(Axis.ZP.rotationDegrees(side * (flying ? 45 + 40 * (float)Math.sin(time * 1.4) : 0)));
            pose.scale(side, 1, 1);
            draw(WING, pose, buffers, lightAtBird, overlay);
            pose.popPose();
        }
        pose.popPose();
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
        return new AABB(rig.getBlockPos()).minmax(new AABB(flight.bird(dock))).minmax(new AABB(flight.next(dock)));
    }
}
