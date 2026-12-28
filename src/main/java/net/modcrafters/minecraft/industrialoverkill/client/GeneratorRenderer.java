package net.modcrafters.minecraft.industrialoverkill.client;

import zone.moddev.mc.lib.client.WorldItemRenderer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, value = Dist.CLIENT)
public final class GeneratorRenderer implements BlockEntityRenderer<GeneratorEntity> {
    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(OmnivorousGenerator.TYPE.get(), context -> new GeneratorRenderer());
    }

    @Override
    public void render(GeneratorEntity generator, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light, int overlay) {
        var fuel = generator.displayedFuel();
        var state = generator.getBlockState();
        var level = generator.getLevel();
        if (fuel.isEmpty() || level == null || !state.getValue(BlockStateProperties.LIT)) return;
        var facing = generator.facing();
        var pos = generator.getBlockPos();
        if (!Block.shouldRenderFace(state, level, pos, facing, pos.relative(facing))) return;

        // Between the fire and grate, measured in model pixels.
        var center = new net.minecraft.world.phys.Vec3(.5, 7.5 / 16, .5)
            .relative(facing, .5 + .14 / 16);
        WorldItemRenderer.overlay(fuel, level, pose, buffers, light, overlay,
            center, facing, .30f, .30f, .004f, true);
    }
}
