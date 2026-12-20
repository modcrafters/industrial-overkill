package net.modcrafters.minecraft.industrialoverkill.client;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.test.TestGas;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, value = Dist.CLIENT)
public final class TestGasRenderer {
    private static final ResourceLocation CORE = ResourceLocation.withDefaultNamespace("block/white_concrete");

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> PipeCargoRenderer.register(TestGas.PIPE, (units, context) -> {
            context.cube(context.sprite(CORE), units >= 20 ? 0xff66ee99 : 0xff33aa66);
            if (context.lod() == PipeCargoLod.MODEL) {
                int batched = PipeRenderProbe.batchedItems();
                context.pose().mulPose(com.mojang.math.Axis.YP.rotationDegrees(45));
                context.pose().scale(.5f, 1.5f, .5f);
                context.item(new ItemStack(Items.COBBLESTONE));
                if (PipeRenderProbe.batchedItems() != batched)
                    throw new AssertionError("A transformed custom item lost its pose to the shared item batch");
            }
        }));
    }
}
