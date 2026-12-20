package net.modcrafters.minecraft.industrialoverkill.test;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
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
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.logistics.PipeEndpoint;
import net.modcrafters.minecraft.industrialoverkill.logistics.PipeModule;
import net.modcrafters.minecraft.industrialoverkill.logistics.PipeResource;
import net.modcrafters.minecraft.industrialoverkill.logistics.PipeTransport;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.items.ItemStackHandler;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AddonSpec;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.AutomationTransfers;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.SideConfig;
import zone.moddev.mc.lib.gui.runtime.ScreenHost;

/** Example extension outside the logistics package. One gas species, measured in whole units. */
@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID)
public final class TestGas implements PipeTransport<TestGas.Handler, Integer>, AutomationTransfers.Transport<TestGas.Handler> {
    public interface Handler {
        int drain(int max, boolean simulate);
        int fill(int max, boolean simulate);
    }

    public static final class Tank implements Handler {
        public int units, capacity;
        public Tank(int units, int capacity) { this.units = units; this.capacity = capacity; }
        public int drain(int max, boolean simulate) {
            int amount = Math.min(max, units);
            if (!simulate) units -= amount;
            return amount;
        }
        public int fill(int max, boolean simulate) {
            int amount = Math.min(max, Math.max(0, capacity - units));
            if (!simulate) units += amount;
            return amount;
        }
    }

    private record GasPort(PipeEndpoint<Handler, Integer> endpoint) implements Handler, PipeEndpoint.Adapter<Handler, Integer> {
        public int drain(int max, boolean simulate) {
            var sample = endpoint.take(max, simulate);
            return sample == null ? 0 : sample;
        }
        public int fill(int max, boolean simulate) { return endpoint.insert(max, simulate); }
    }

    public static final class Machine extends BarrelBlockEntity implements ScreenHost {
        public final Tank tank = new Tank(40, 80);
        private final ItemStackHandler items = new ItemStackHandler(0);
        private final AutomationInventory inventory = new AutomationInventory(this, List.of(
            new ResourceGroup<>("gas", Component.literal("Gas"), 0, GAS, IoMode.BOTH, List.of(0), List.of(),
                new SideConfig(IoMode.BOTH)).bind(() -> Direction.NORTH, side -> tank)));

        public Machine(BlockPos pos) { super(pos, Blocks.BARREL.defaultBlockState()); }
        public ItemStackHandler screenItems() { return items; }
        public AutomationInventory screenAutomation() { return inventory; }
    }

    public static final Map<BlockPos, Tank> TANKS = new HashMap<>();
    public static final ResourceType<Handler> GAS = ResourceType.register("io_test:gas", Handler.class);
    private static final BlockCapability<Handler, Direction> CAP = BlockCapability.createSided(GAS.id(), Handler.class);
    public static final PipeResource<Handler, Integer> PIPE = PipeResource.register(GAS, "io_test_gas",
        Component.literal("Test gas"), 0x66ee99, CAP, new TestGas());

    @SubscribeEvent public static void register(RegisterCapabilitiesEvent event) {
        PIPE.registerEndpoint(event, GasPort::new);
        AutomationTransfers.register(GAS, new TestGas());
        event.registerBlock(CAP, (level, pos, state, entity, side) -> TANKS.get(pos), Blocks.LAPIS_BLOCK);
        var push = new AddonSpec(ResourceLocation.parse("io_test:machine_push"), GAS, IoMode.OUTPUT, 15, 1, 0, false);
        var pull = new AddonSpec(ResourceLocation.parse("io_test:machine_pull"), GAS, IoMode.INPUT, 15, 1, 0, false);
        event.registerItem(AddonCapabilities.ADDON, (stack, context) -> item -> GAS, Items.PRISMARINE_SHARD, Items.PRISMARINE_CRYSTALS);
        event.registerItem(AddonCapabilities.TRANSFER, (stack, context) -> push, Items.PRISMARINE_SHARD);
        event.registerItem(AddonCapabilities.TRANSFER, (stack, context) -> pull, Items.PRISMARINE_CRYSTALS);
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

    public Integer extract(Handler source, int limit, ToIntFunction<Integer> capacity) {
        int offered = source.drain(limit, true);
        int taken = offered == 0 ? 0 : capacity.applyAsInt(offered);
        return taken <= 0 ? null : source.drain(taken, false);
    }

    public int insert(Handler target, Integer sample, int requested, boolean simulate) {
        return target.fill(requested, simulate);
    }

    public BlockCapability<Handler, Direction> capability() { return CAP; }
    public boolean pending(CompoundTag state) { return state.getInt("gas") > 0; }
    public int move(Handler from, Handler to, int max, Predicate<Object> filter, CompoundTag state,
                    HolderLookup.Provider registries) {
        int offered = from.drain(max, true);
        if (offered <= 0 || !filter.test(offered)) return 0;
        int accepted = to.fill(offered, true);
        if (accepted <= 0) return 0;
        state.putInt("gas", from.drain(accepted, false));
        return deliver(to, max, state, registries);
    }
    public int deliver(Handler to, int max, CompoundTag state, HolderLookup.Provider registries) {
        int held = state.getInt("gas");
        int moved = to.fill(Math.min(held, max), false);
        state.putInt("gas", held - moved);
        return moved;
    }

    public ItemStack recovery(Integer stack, HolderLookup.Provider registries) {
        var bottle = new ItemStack(Items.GLASS_BOTTLE);
        var data = new CompoundTag();
        data.putInt("units", stack);
        bottle.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        return bottle;
    }
}
