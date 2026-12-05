package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AddonSpec;
import zone.moddev.mc.lib.api.automation.InventoryAddon;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;

import static net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill.MOD_ID;

final class TransferModules {
    static final int INTERVAL = 20;
    static final int STEP = 20;
    static final int ITEM_BATCH = 4, FLUID_BATCH = 250;
    static final AddonSpec ITEM_PULLER = basic("basic_item_puller", ResourceType.ITEMS, IoMode.INPUT, ITEM_BATCH);
    static final AddonSpec ITEM_PUSHER = basic("basic_item_pusher", ResourceType.ITEMS, IoMode.OUTPUT, ITEM_BATCH);
    static final AddonSpec FLUID_PULLER = basic("basic_fluid_puller", ResourceType.FLUIDS, IoMode.INPUT, FLUID_BATCH);
    static final AddonSpec FLUID_PUSHER = basic("basic_fluid_pusher", ResourceType.FLUIDS, IoMode.OUTPUT, FLUID_BATCH);
    private static final java.util.List<AddonSpec> MODULES = java.util.List.of(
        ITEM_PULLER, ITEM_PUSHER, FLUID_PULLER, FLUID_PUSHER);

    private static AddonSpec basic(String id, ResourceType<?> type, IoMode direction, int batch) {
        return new AddonSpec(ResourceLocation.fromNamespaceAndPath(MOD_ID, id), type, direction,
            batch, INTERVAL, 0, true);
    }

    static void register(DeferredRegister.Items items, IEventBus bus) {
        for (var spec : MODULES) {
            var item = items.registerItem(spec.type().getPath(), properties -> new Item(properties) {
                @Override
                public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
                    boolean fluid = spec == FLUID_PULLER || spec == FLUID_PUSHER;
                    lines.add(Component.translatable(getDescriptionId() + ".help", fluid ? FLUID_BATCH : ITEM_BATCH));
                    lines.add(Component.translatable("io.pipe.filters"));
                }
            });
            InventoryAddon addon = stack -> spec;
            bus.addListener((net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent event) ->
                event.registerItem(AddonCapabilities.ADDON, (stack, context) -> addon, item.get()));
        }
    }

    static IoMode direction(ItemStack stack) {
        var addon = stack.getCapability(AddonCapabilities.ADDON);
        if (addon == null) return IoMode.DISABLED;
        var spec = addon.specification(stack);
        return MODULES.contains(spec) ? spec.direction() : IoMode.DISABLED;
    }
}
