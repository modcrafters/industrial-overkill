package net.modcrafters.minecraft.industrialoverkill.test;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.Map;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.logistics.PipeModule;
import net.modcrafters.minecraft.industrialoverkill.logistics.PipeResource;
import net.modcrafters.minecraft.industrialoverkill.logistics.PipeTransport;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AddonSpec;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;

/** Example extension outside the logistics package. One gas species, measured in whole units. */
@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID)
public final class TestGas implements PipeTransport<TestGas.Tank, Integer> {
    public static final class Tank {
        public int units, capacity;
        public Tank(int units, int capacity) { this.units = units; this.capacity = capacity; }
    }

    public static final Map<BlockPos, Tank> TANKS = new HashMap<>();
    public static final ResourceType<Tank> GAS = ResourceType.register("io_test:gas", Tank.class);
    private static final BlockCapability<Tank, Direction> CAP = BlockCapability.createSided(GAS.id(), Tank.class);
    public static final PipeResource<Tank, Integer> PIPE = PipeResource.register(GAS, "io_test_gas",
        Component.literal("Test gas"), 0x66ee99, CAP, new TestGas());

    @SubscribeEvent public static void register(RegisterCapabilitiesEvent event) {
        event.registerBlock(CAP, (level, pos, state, entity, side) -> TANKS.get(pos), Blocks.LAPIS_BLOCK);
        var pusher = new AddonSpec(ResourceLocation.parse("io_test:gas_pusher"), GAS, IoMode.OUTPUT, 40, 20, 0, false);
        event.registerItem(AddonCapabilities.ADDON, (stack, context) -> item -> GAS, Items.GHAST_TEAR);
        event.registerItem(AddonCapabilities.TRANSFER, (stack, context) -> pusher, Items.GHAST_TEAR);
        event.registerItem(PipeModule.CHANNEL, (stack, context) -> DyeColor.BLACK, Items.GHAST_TEAR);
    }

    public int amount(Integer stack) { return stack; }
    public Integer withAmount(Integer stack, int amount) { return amount; }
    public Object key(Integer stack) { return GAS; }
    public boolean matches(Integer a, Integer b) { return true; }
    public Codec<Integer> codec() { return Codec.intRange(1, Integer.MAX_VALUE); }
    public StreamCodec<RegistryFriendlyByteBuf, Integer> streamCodec() { return ByteBufCodecs.VAR_INT.cast(); }

    public Integer extract(Tank source, int limit, ToIntFunction<Integer> capacity) {
        if (source.units <= 0) return null;
        int taken = capacity.applyAsInt(Math.min(source.units, limit));
        if (taken <= 0) return null;
        source.units -= taken;
        return taken;
    }

    public int insert(Tank target, Integer sample, int requested, boolean simulate) {
        int accepted = Math.min(requested, Math.max(0, target.capacity - target.units));
        if (!simulate) target.units += accepted;
        return accepted;
    }

    public ItemStack recovery(Integer stack, HolderLookup.Provider registries) {
        var bottle = new ItemStack(Items.GLASS_BOTTLE);
        var data = new CompoundTag();
        data.putInt("units", stack);
        bottle.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        return bottle;
    }
}
