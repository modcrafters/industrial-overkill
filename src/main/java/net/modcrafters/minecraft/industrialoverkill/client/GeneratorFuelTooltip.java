package net.modcrafters.minecraft.industrialoverkill.client;

import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.GeneratorFuel;
import zone.moddev.mc.lib.client.MachineItemTooltips;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class GeneratorFuelTooltip {
    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        MachineItemTooltips.register(GeneratorEntity.class, (machine, player, stack, lines) -> {
            var fuel = GeneratorFuel.forStack(player.level(), stack);
            if (fuel != null) lines.accept(Component.translatable("omnivore.dry_serving", fuel.energy(), fuel.rate()));
        });
    }
}
