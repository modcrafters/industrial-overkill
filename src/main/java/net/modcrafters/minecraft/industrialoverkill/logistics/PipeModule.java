package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.ItemCapability;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.ConfigurableAddon;
import zone.moddev.mc.lib.api.automation.InventoryFilter;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.common.item.BasicFilterItem;
import zone.moddev.mc.lib.common.item.BasicFilterMenu;
import zone.moddev.mc.lib.common.item.BasicTransferModules;

import static net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill.MOD_ID;

/** Routing metadata belongs to the connector or its filter. Ordinary handlers carry no colour. */
public final class PipeModule {
    public static final ItemCapability<DyeColor, Void> CHANNEL = ItemCapability.createVoid(
        ResourceLocation.parse("industrial_overkill:pipe_module_channel"), DyeColor.class);
    static final int INTERVAL = BasicTransferModules.INTERVAL;
    static final int STEP = 20;
    private static final DeferredRegister<DataComponentType<?>> COMPONENTS =
        DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, MOD_ID);
    // Preserve existing coloured module stacks. New basic modules have no such component.
    private static final DeferredHolder<DataComponentType<?>, DataComponentType<DyeColor>> LEGACY =
        COMPONENTS.register("pipe_channel", () -> DataComponentType.<DyeColor>builder()
            .persistent(DyeColor.CODEC).networkSynchronized(DyeColor.STREAM_CODEC).build());

    static void register(DeferredRegister.Items items, IEventBus bus) {
        COMPONENTS.addAlias(ResourceLocation.parse("mmdlib:transfer_channel"), LEGACY.getId());
        COMPONENTS.register(bus);
        var colour = items.registerItem("apply_colour", ApplyColour::new);
        var itemFilter = items.registerItem("overkill_item_filter_1", TierOne::new);
        var fluidFilter = items.registerItem("overkill_fluid_filter_1", TierOne::new);
        bus.addListener((RegisterCapabilitiesEvent event) -> {
            register(event, colour.get());
            register(event, itemFilter.get());
            register(event, fluidFilter.get());
        });
    }

    private static <T extends Item & Coloured> void register(RegisterCapabilitiesEvent event, T item) {
        event.registerItem(AddonCapabilities.ADDON, (s, c) -> item, item);
        event.registerItem(AddonCapabilities.FILTER, (s, c) -> item, item);
        event.registerItem(AddonCapabilities.CONFIGURABLE, (s, c) -> item, item);
        event.registerItem(CHANNEL, (s, c) -> item.colour(s), item);
    }

    static boolean filtersCargo(ItemStack attachment) {
        return !attachment.isEmpty() && !(attachment.getItem() instanceof ApplyColour);
    }

    static DyeColor channel(AutomationInventory inventory, int group, int column, boolean input) {
        if (column >= 0) {
            var filter = inventory.filter(group, column);
            var override = filter.getCapability(CHANNEL);
            if (override != null) return override;
        }
        for (int i = 0; i < AutomationInventory.COLUMNS; i++) {
            var addon = inventory.addon(group, i);
            if (addon.isEmpty() || addon.getCapability(AddonCapabilities.TRANSFER) != null
                || input && addon.getItem() instanceof ApplyColour) continue;
            var colour = addon.getCapability(CHANNEL);
            if (colour != null) return colour;
        }
        if (column >= 0) {
            var module = inventory.addon(group, column);
            var custom = module.getCapability(CHANNEL);
            if (custom != null) return custom;
            return module.getOrDefault(LEGACY.get(), DyeColor.BLACK);
        }
        return DyeColor.BLACK;
    }

    private interface Coloured extends InventoryFilter {
        default DyeColor colour(ItemStack stack) { return DyeColor.byId(configuration(stack).getInt("channel")); }

        @Override default CompoundTag configuration(ItemStack stack) {
            var tag = InventoryFilter.super.configuration(stack);
            if (!tag.contains("channel")) tag.putInt("channel", DyeColor.BLACK.getId());
            return tag;
        }

        @Override default ConfigurableAddon.Button button(ItemStack stack) {
            return new ConfigurableAddon.Button(0xff000000 | colour(stack).getTextureDiffuseColor(),
                Component.translatable("io.pipe.choose_colour"));
        }

        default Component label(ItemStack stack) {
            var dye = colour(stack);
            return Component.translatable("io.pipe.channel", Component.translatable("color.minecraft." + dye.getName())
                .withStyle(style -> style.withColor(dye.getTextureDiffuseColor() & 0xffffff)));
        }
    }

    private static final class TierOne extends BasicFilterItem implements Coloured {
        TierOne(Properties properties) { super(properties); }
        @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            lines.add(label(stack));
            super.appendHoverText(stack, context, lines, flag);
        }
    }

    private static final class ApplyColour extends Item implements Coloured {
        ApplyColour(Properties properties) { super(properties.stacksTo(1)); }
        @Override public ResourceType<?> resource(ItemStack stack) { return ResourceType.ITEMS; }
        @Override public boolean accepts(ItemStack stack, ResourceGroup<?> group) {
            return supportsResource(stack, group.type());
        }
        @Override public boolean supportsResource(ItemStack stack, ResourceType<?> type) {
            return PipeResource.find(type.id()) != null;
        }
        @Override public boolean matches(ItemStack stack, Object value, HolderLookup.Provider registries) { return true; }
        @Override public ResourceLocation editorType(ItemStack stack) { return ResourceLocation.parse("industrial_overkill:apply_colour"); }
        @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            lines.add(label(stack));
        }
        @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            if (player instanceof ServerPlayer server && !player.isSpectator()) BasicFilterMenu.openHeld(server, hand);
            return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
        }
    }

    private PipeModule() {}
}
