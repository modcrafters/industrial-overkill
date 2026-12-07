package net.modcrafters.minecraft.industrialoverkill.client;

import net.minecraft.resources.ResourceLocation;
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
        event.enqueueWork(() -> PipeCargoRenderer.register(TestGas.PIPE, (units, context) ->
            context.cube(context.sprite(CORE), units >= 20 ? 0xff66ee99 : 0xff33aa66)));
    }
}
