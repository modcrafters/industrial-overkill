package net.modcrafters.minecraft.industrialoverkill.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.wireless.*;
import zone.moddev.mc.lib.gui.client.WidgetRenderers;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class WirelessClient {
    private WirelessClient() {}

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            TransmitterOverlay.register();
            WidgetRenderers.GLOBAL.registerInteractive(AntennaEntity.TUNER, WirelessTuner::new);
            WidgetRenderers.GLOBAL.registerInteractive(ReceiverEntity.PORTS, ReceiverPorts::new);
        });
    }
    @SubscribeEvent public static void blockColors(RegisterColorHandlersEvent.Block event) {
        event.register((state, world, pos, tint) -> {
            if (world == null || pos == null || !(world.getBlockEntity(pos) instanceof AntennaEntity antenna)) return -1;
            return antenna.channel().getTextureDiffuseColor();
        }, WirelessPower.antennaBlocks());
    }
    @SubscribeEvent public static void itemColors(RegisterColorHandlersEvent.Item event) {
        event.register((stack, tint) -> WirelessPower.channel(stack).getTextureDiffuseColor(),
            WirelessPower.antennaBlocks());
    }
}
