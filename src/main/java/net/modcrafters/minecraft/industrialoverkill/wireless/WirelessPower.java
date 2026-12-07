package net.modcrafters.minecraft.industrialoverkill.wireless;

import zone.moddev.mc.lib.api.automation.LinkedWirelessGrid;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.Unit;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AddonSpec;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.machine.definition.MachineFeatureTypes;
import zone.moddev.mc.lib.machine.feature.FeatureHost;
import zone.moddev.mc.lib.machine.feature.MachineFeature;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;

public final class WirelessPower {
    public static final int RANGE = WirelessTier.I.range, RATE = WirelessTier.I.rate;
    public static final int BUFFER_CAPACITY = WirelessTier.I.bufferCapacity();

    static AABB workBounds(BlockPos center, int range) { return new AABB(center).inflate(range); }

    private static final String MOD = IndustrialOverkill.MOD_ID;
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, MOD);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD);
    private static final DeferredRegister<BlockEntityType<?>> TYPES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD);
    private static final DeferredRegister<DataComponentType<?>> COMPONENTS = DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, MOD);
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<DyeColor>> CHANNEL = COMPONENTS.register("wireless_channel",
        () -> DataComponentType.<DyeColor>builder().persistent(DyeColor.CODEC).networkSynchronized(DyeColor.STREAM_CODEC).build());
    public static final DeferredHolder<Block, AntennaBlock> EMITTER = block("wireless_emitter", true, WirelessTier.I);
    public static final DeferredHolder<Block, AntennaBlock> EMITTER_2 = block("wireless_emitter_2", true, WirelessTier.II);
    public static final DeferredHolder<Block, AntennaBlock> EMITTER_3 = block("wireless_emitter_3", true, WirelessTier.III);
    public static final DeferredHolder<Block, AntennaBlock> RECEIVER = block("wireless_receiver", false, WirelessTier.I);
    public static final DeferredHolder<Block, AntennaBlock> RECEIVER_2 = block("wireless_receiver_2", false, WirelessTier.II);
    public static final DeferredHolder<Block, AntennaBlock> RECEIVER_3 = block("wireless_receiver_3", false, WirelessTier.III);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AntennaEntity>> ANTENNA = TYPES.register("wireless_antenna",
        () -> BlockEntityType.Builder.of(AntennaEntity::create, EMITTER.get(), EMITTER_2.get(), EMITTER_3.get(), RECEIVER.get()).build(null));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ReceiverEntity>> RECEIVER_TYPE = TYPES.register("wireless_receiver",
        () -> BlockEntityType.Builder.of(ReceiverEntity::new, RECEIVER.get(), RECEIVER_2.get(), RECEIVER_3.get()).build(null));

    public static Block[] antennaBlocks() {
        return BLOCKS.getEntries().stream().map(DeferredHolder::get).toArray(Block[]::new);
    }

    private static DeferredHolder<Block, AntennaBlock> block(String name, boolean emitter, WirelessTier tier) {
        var block = BLOCKS.register(name, () -> emitter ? new AntennaBlock.Emitter(properties(), tier) : new AntennaBlock.Receiver(properties(), tier));
        ITEMS.register(name, () -> new WirelessItem(block.get(), new Item.Properties()));
        return block;
    }

    private static BlockBehaviour.Properties properties() {
        return BlockBehaviour.Properties.of().strength(1.5f).sound(net.minecraft.world.level.block.SoundType.COPPER)
            .lightLevel(state -> state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT) ? 9 : 0)
            .noOcclusion();
    }

    public static DyeColor channel(ItemStack stack) {
        return stack.getOrDefault(CHANNEL.get(), DyeColor.WHITE);
    }

    // Only registered antenna transfers participate in the radio grid. Other FE devices may be wired.
    private static final Map<AddonSpec, WirelessTier> RADIOS = new HashMap<>();

    static AddonSpec radio(ItemStack stack) {
        if (stack.isEmpty()) return null;
        var transfer = stack.getCapability(AddonCapabilities.TRANSFER);
        return transfer != null && transfer.resource() == ResourceType.ENERGY && RADIOS.containsKey(transfer)
            ? transfer : null;
    }

    static WirelessTier tier(AddonSpec radio) { return RADIOS.get(radio); }

    private static void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, ANTENNA.get(), AntennaEntity::inputPort);
        for (var entry : BLOCKS.getEntries()) {
            var antenna = (AntennaBlock) entry.get();
            var direction = antenna instanceof AntennaBlock.Emitter ? IoMode.OUTPUT : IoMode.INPUT;
            var spec = new AddonSpec(entry.getId(), ResourceType.ENERGY, direction, antenna.tier.rate, 1, 0, false);
            RADIOS.put(spec, antenna.tier);
            event.registerItem(AddonCapabilities.TRANSFER, (stack, context) -> spec, antenna.asItem());
        }
    }

    public static void register(IEventBus bus) {
        AntennaEntity.registerScreen();
        ReceiverEntity.registerPorts();
        WirelessScreenElements.register();
        BLOCKS.register(bus);
        ITEMS.register(bus);
        TYPES.register(bus);
        COMPONENTS.register(bus);
        bus.addListener(WirelessPower::capabilities);
        MachineFeatureTypes.register(FarmSupplies.id("wireless_receiver"), Set.of(), (definition, host) ->
            new ReceiverUpgrade(definition.id(), (DefinedMachineEntity) host));
    }

    private record ReceiverUpgrade(String key, DefinedMachineEntity machine, LinkedWirelessGrid.Link link) implements MachineFeature<Unit> {
        ReceiverUpgrade(String key, DefinedMachineEntity machine) {
            this(key, machine, new LinkedWirelessGrid.Link());
            var legacy = machine.items.inventory("wireless");
            legacy.restrict(stack -> false, 0);
            WirelessUpgrades.limitRadio(machine.items.inventory("upgrades"), false, legacy);
        }
        @Override public Codec<Unit> codec() { return Unit.CODEC; }
        @Override public Unit state() { return Unit.INSTANCE; }
        @Override public void restore(Unit unused) {}
        @Override public void suspended(FeatureHost host) { tick(host); }
        @Override public void tick(FeatureHost host) {
            var slots = machine.items.inventory("upgrades");
            // Move saved radios on first load, or as soon as a full drawer has an empty slot.
            var legacy = machine.items.inventory("wireless");
            if (!legacy.getStackInSlot(0).isEmpty()) {
                for (int i = 0; i < slots.getSlots(); i++) {
                    if (slots.getStackInSlot(i).isEmpty()) {
                        slots.setStackInSlot(i, legacy.extractItem(0, 1, false));
                        break;
                    }
                }
            }
            var active = legacy.getStackInSlot(0).isEmpty() ? slots : legacy;
            int slot = WirelessUpgrades.radioSlot(active);
            if (slot < 0) return;
            var stack = active.getStackInSlot(slot);
            var radio = radio(stack);
            if (radio == null || radio.direction() != IoMode.INPUT) return;
            WirelessGrid.receive(machine, channel(stack), tier(radio), machine.energy, link, () -> active.getStackInSlot(slot) == stack);
        }
    }
}
