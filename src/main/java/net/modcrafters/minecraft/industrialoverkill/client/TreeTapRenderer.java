package net.modcrafters.minecraft.industrialoverkill.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.inventory.InventoryMenu;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.arborist.TreeTapBlock;
import net.modcrafters.minecraft.industrialoverkill.arborist.TreeTapEntity;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmFluids;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class TreeTapRenderer implements BlockEntityRenderer<TreeTapEntity> {
    // The opening in tree_tap.json is centered on the block for every facing.
    private static final float MIN = 4.5f / 16, MAX = 11.5f / 16;
    private static final float FLOOR = 3.04f / 16, FULL = 8.15f / 16;
    private static final float NOZZLE = 9.5f / 16;
    private final PipeCube drop = new PipeCube(.5f);

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(TreeTapBlock.entityType(), context -> new TreeTapRenderer());
    }

    @Override public void render(TreeTapEntity tap, float partialTick, PoseStack pose, MultiBufferSource buffers,
            int light, int overlay) {
        if (tap.amount() == 0) return;
        float y = FLOOR + (FULL - FLOOR) * tap.amount() / TreeTapEntity.CAPACITY;
        var sap = IClientFluidTypeExtensions.of(FarmFluids.BIRCH_SAP.source.get());
        var sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(sap.getStillTexture());
        int tint = sap.getTintColor();
        float u0 = sprite.getU(MIN), u1 = sprite.getU(MAX), v0 = sprite.getV(MIN), v1 = sprite.getV(MAX);
        var quad = buffers.getBuffer(Sheets.translucentCullBlockSheet());
        var matrix = pose.last();
        quad.addVertex(matrix, MIN, y, MIN).setColor(tint).setUv(u0, v0).setOverlay(overlay).setLight(light).setNormal(matrix, 0, 1, 0);
        quad.addVertex(matrix, MIN, y, MAX).setColor(tint).setUv(u0, v1).setOverlay(overlay).setLight(light).setNormal(matrix, 0, 1, 0);
        quad.addVertex(matrix, MAX, y, MAX).setColor(tint).setUv(u1, v1).setOverlay(overlay).setLight(light).setNormal(matrix, 0, 1, 0);
        quad.addVertex(matrix, MAX, y, MIN).setColor(tint).setUv(u1, v0).setOverlay(overlay).setLight(light).setNormal(matrix, 0, 1, 0);

        float age = tap.dripAge(partialTick);
        if (age < 0 || age >= TreeTapEntity.DRIP_TICKS) return;
        // A bead hangs from a narrow neck for seven ticks, then falls into the sap.
        float growth = Math.min(1, (age + 1) / 8);
        float neck = .28f / 16 * growth * growth;
        float fall = Math.max(0, age - 7);
        float top = NOZZLE - neck - .14f / 16 * fall * fall;
        if (top <= y) return;
        if (age < 7)
            bead(pose, quad, sprite, tint, light, overlay, NOZZLE, neck, .34f / 16 * growth);
        float height = Math.min(top - y, .86f / 16 * growth);
        bead(pose, quad, sprite, tint, light, overlay, top, height, .82f / 16 * growth);
    }

    private void bead(PoseStack pose, VertexConsumer quad, TextureAtlasSprite sprite, int tint, int light,
            int overlay, float top, float height, float width) {
        pose.pushPose();
        pose.translate(.5, top - height / 2, .5);
        pose.scale(width, height, width);
        drop.beginFrame();
        drop.draw(pose.last(), quad, sprite, tint, light, overlay);
        pose.popPose();
    }
}
