package net.modcrafters.minecraft.industrialoverkill.client;

import zone.moddev.mc.lib.client.FluidFamilyClient;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmFluids;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class FarmFluidClient {
    private FarmFluidClient() {}

    @SubscribeEvent
    public static void extensions(RegisterClientExtensionsEvent event) {
        for (var fluid : FarmFluids.FAMILIES.entries()) {
            FluidFamilyClient.extensions(event, fluid, ResourceLocation.withDefaultNamespace("block/water_still"),
                ResourceLocation.withDefaultNamespace("block/water_flow"));
        }
    }

    @SubscribeEvent
    public static void bucketColors(RegisterColorHandlersEvent.Item event) {
        FluidFamilyClient.bucketColors(event, FarmFluids.FAMILIES);
    }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> FluidFamilyClient.translucent(FarmFluids.FAMILIES));
    }
}
