package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.machine.neoforge.MachinePorts;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.ItemStackHandler;
import zone.moddev.mc.lib.api.stats.Statistics;
import zone.moddev.mc.lib.api.stats.StatsProvider;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.SideConfig;
import zone.moddev.mc.lib.gui.runtime.ScreenHost;
import zone.moddev.mc.lib.gui.runtime.ScreenRuntime;
import zone.moddev.mc.lib.gui.Screens;
import zone.moddev.mc.lib.machine.neoforge.MachineRecoveryItem;

/** Only collars store configuration. A shared machine inventory always belongs to the machine. */
public final class CollarEntity extends BlockEntity implements ScreenHost, StatsProvider {
    public static final ModelProperty<Boolean> ENERGY_LIT = new ModelProperty<>();
    private static final ModelData IDLE = ModelData.builder().with(ENERGY_LIT, false).build();
    private static final ModelData LIT = ModelData.builder().with(ENERGY_LIT, true).build();
    private EnergyTier tier = EnergyTier.NONE;
    private boolean powered;
    private int pendingEnergy;
    private final ItemStackHandler empty = new ItemStackHandler(0);
    private final EnumMap<Direction, AutomationInventory> local = new EnumMap<>(Direction.class);
    private final EnumMap<Direction, Integer> priorities = new EnumMap<>(Direction.class);

    CollarEntity(BlockPos pos, BlockState state) {
        super(LogisticsPipeBlock.COLLAR.get(), pos, state);
    }

    EnergyTier tier() { return tier; }
    boolean powered() { return powered; }
    int pendingEnergy() { return pendingEnergy; }
    void pendingEnergy(int value) {
        if (pendingEnergy == value) return;
        pendingEnergy = value;
        setChanged();
    }

    void upgrade(EnergyTier next) {
        if (tier.rate >= next.rate || !(level instanceof ServerLevel server)) return;
        tier = next;
        PipeNetwork.in(server).energy.add(this);
        setChanged();
        syncEnergy();
    }

    void powered(boolean value) {
        if (powered == value) return;
        powered = value;
        syncEnergy();
    }

    private void syncEnergy() {
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server && tier != EnergyTier.NONE)
            PipeNetwork.in(server).energy.add(this);
    }

    private void detach() {
        if (level instanceof ServerLevel server && tier != EnergyTier.NONE)
            PipeNetwork.in(server).energy.remove(this);
    }

    @Override public void setRemoved() { detach(); super.setRemoved(); }
    @Override public void onChunkUnloaded() { detach(); super.onChunkUnloaded(); }

    @Override public ModelData getModelData() {
        return tier == EnergyTier.NONE ? ModelData.EMPTY : powered ? LIT : IDLE;
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        if (tier != EnergyTier.NONE) {
            tag.putString("energyTier", tier.name());
            tag.putBoolean("powered", powered);
        }
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return tier == EnergyTier.NONE ? null : ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public ItemStackHandler screenItems() { return empty; }
    @Override public List<StatsProvider> screenStats() { return List.of(this); }

    @Override
    public Statistics statistics() {
        var rows = new ArrayList<Statistics.Row>();
        for (var side : Direction.values()) {
            if (LogisticsPipeBlock.connection(getBlockState(), side).endpoint()) {
                rows.add(new Statistics.Row(side.getSerializedName(),
                    Component.translatable("wireless.face." + side.getSerializedName()),
                    new Statistics.Text(Component.literal(Integer.toString(priority(side)))), Component.empty(), 0, false));
            }
        }
        return new Statistics(Component.translatable("io.collar.priorities"), rows);
    }

    int priority(Direction side) {
        return priorities.getOrDefault(side, 0);
    }

    // A user-disabled face can still be reconfigured. An XML-excluded face cannot.
    static List<ResourceGroup<?>> groups(MachinePorts.Access access, Direction side) {
        return access.groups().stream().filter(group -> group.available()
            && group.sides().faceAvailable(RelativeFace.of(group.world(RelativeFace.FRONT), side.getOpposite()))).toList();
    }

    private List<ResourceGroup<?>> groups(Direction side, AutomationInventory inventory) {
        var access = MachinePorts.at(level, worldPosition.relative(side));
        return access == null ? inventory.groups() : groups(access, side);
    }

    boolean ownsConfiguration(Direction side, AutomationInventory inventory, List<ResourceGroup<?>> expected) {
        if (inventory.owner() == this) return local.get(side) == inventory;
        var access = MachinePorts.at(level, worldPosition.relative(side));
        if (access != null) return access.inventory() == inventory && groups(access, side).equals(expected);
        return level.getBlockEntity(worldPosition.relative(side)) instanceof ScreenHost host
            && host.screenAutomation() == inventory;
    }

    void priority(Direction side, int value) {
        priorities.put(side, Math.clamp(value, -99, 99));
        if (tier != EnergyTier.NONE && level instanceof ServerLevel server) PipeNetwork.in(server).energy.invalidate(worldPosition);
        setChanged();
    }

    EnumMap<Direction, CollarMenu.Endpoint> endpoints(net.minecraft.world.entity.player.Player player) {
        var endpoints = new EnumMap<Direction, CollarMenu.Endpoint>(Direction.class);
        for (var direction : Direction.values()) {
            var pos = worldPosition.relative(direction);
            if (!level.hasChunkAt(pos) || !player.canInteractWithBlock(pos, 4.0)) continue;
            var inventory = configuration(direction);
            if (inventory == null) continue;
            var target = level.getBlockEntity(pos);
            boolean shared = inventory.owner() != this;
            boolean addons = !shared || !(inventory.owner() instanceof ScreenHost host) || host.screenAutomationAddons();
            endpoints.put(direction, new CollarMenu.Endpoint(target, inventory, groups(direction, inventory), shared, addons));
        }
        return endpoints;
    }

    // Existing worlds can contain transit pipes placed before they had menu hosts.
    static CollarEntity menuHost(net.minecraft.world.level.Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof CollarEntity collar) return collar;
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof LogisticsPipeBlock)) throw new IllegalStateException("Missing pipe at " + pos);
        var collar = new CollarEntity(pos, state);
        level.setBlockEntity(collar);
        return collar;
    }

    void syncConnector(Direction side, AutomationInventory inventory) {
        var state = getBlockState();
        boolean visible = groups(side, inventory).stream().anyMatch(group -> group.mode(side.getOpposite()) != IoMode.DISABLED);
        var next = LogisticsPipeBlock.visible(state, side, visible);
        if (next != state) level.setBlock(worldPosition, next, net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
    }

    void open(ServerPlayer player, Direction side) {
        var endpoints = endpoints(player);
        var initial = endpoints.isEmpty() || endpoints.containsKey(side) ? side : endpoints.keySet().iterator().next();
        var title = Component.translatable("io.collar.title");
        long session = java.util.concurrent.ThreadLocalRandom.current().nextLong();
        var screen = Screens.get(LogisticsPipeBlock.COLLAR.getId()).orElseThrow().screen();
        player.openMenu(new SimpleMenuProvider((id, items, viewer) ->
            new CollarMenu(id, items, this, initial, endpoints, session), title), data -> {
                data.writeBlockPos(worldPosition);
                data.writeUtf(ScreenRuntime.fingerprint(screen, this));
                data.writeLong(session);
                data.writeBlockPos(worldPosition);
                CollarMenu.writeOpening(data, initial, endpoints);
            });
    }

    IoMode energyMode(Direction side) {
        var access = MachinePorts.at(level, worldPosition.relative(side));
        if (access != null) return groups(access, side).stream().filter(group -> group.type() == ResourceType.ENERGY)
            .map(group -> group.mode(side.getOpposite())).findFirst().orElse(IoMode.DISABLED);
        // Machine capabilities enforce their own sided limits. Local collars supply the extra user restriction.
        var inventory = local.get(side);
        if (inventory != null && inventory.index("energy") >= 0)
            return inventory.mode(ResourceType.ENERGY, 0, side.getOpposite());
        if (level.getBlockEntity(worldPosition.relative(side)) instanceof ScreenHost host) {
            var shared = host.screenAutomation();
            if (shared != null && !shared.groups().isEmpty())
                return shared.mode(ResourceType.ENERGY, 0, side.getOpposite());
        }
        return IoMode.BOTH;
    }

    public AutomationInventory configuration(Direction side) {
        return configuration(side, true);
    }

    AutomationInventory configuration(Direction side, boolean commit) {
        if (!LogisticsPipeBlock.connection(getBlockState(), side).endpoint())
            return null;
        var pos = worldPosition.relative(side);
        if (!level.hasChunkAt(pos)) return null;
        var access = MachinePorts.at(level, pos);
        if (access != null) {
            if (groups(access, side).isEmpty()) return null;
            if (commit) dropLocal(side);
            return access.inventory();
        }
        if (level.getBlockEntity(pos) instanceof ScreenHost host) {
            var shared = host.screenAutomation();
            if (shared != null && !shared.groups().isEmpty()) {
                if (commit) dropLocal(side);
                return shared;
            }
        }
        var face = side.getOpposite();
        var types = new ArrayList<ResourceType<?>>();
        for (var resource : PipeResource.values())
            if (resource.handler(level, pos, face) != null) types.add(resource.type());
        if (level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, face) != null) types.add(ResourceType.ENERGY);
        if (types.isEmpty()) return null;
        var inventory = local.get(side);
        if (inventory == null || !sameTypes(inventory, types)) {
            var replacement = createInventory(types);
            if (inventory != null) replacement.load(inventory.save(level.registryAccess()), level.registryAccess());
            if (!commit) return replacement;
            local.put(side, replacement);
            setChanged();
            return replacement;
        }
        return inventory;
    }

    private static boolean sameTypes(AutomationInventory inventory, List<ResourceType<?>> types) {
        if (inventory.groups().size() != types.size()) return false;
        for (int i = 0; i < types.size(); i++)
            if (inventory.group(i).type() != types.get(i)) return false;
        return true;
    }

    private AutomationInventory createInventory(List<ResourceType<?>> types) {
        List<ResourceGroup<?>> groups = new ArrayList<>();
        for (var type : types) {
            if (type == ResourceType.ENERGY)
                groups.add(new ResourceGroup<>("energy", Component.translatable("io.collar.energy"), 0xd95b40,
                    ResourceType.ENERGY, IoMode.BOTH, List.of(0), List.of(), new SideConfig(IoMode.BOTH)));
            else groups.add(PipeResource.find(type.id()).group());
        }
        return new AutomationInventory(this, groups);
    }

    private static List<ResourceType<?>> savedTypes(CompoundTag entry) {
        var types = new ArrayList<ResourceType<?>>();
        if (entry.contains("resourceTypes")) {
            var ids = entry.getList("resourceTypes", Tag.TAG_STRING);
            for (var resource : PipeResource.values())
                if (ids.contains(StringTag.valueOf(resource.type().id().toString()))) types.add(resource.type());
            if (ids.contains(StringTag.valueOf(ResourceType.ENERGY.id().toString()))) types.add(ResourceType.ENERGY);
        } else {
            int mask = entry.getInt("resources");
            if ((mask & 1) != 0) types.add(ResourceType.ITEMS);
            if ((mask & 2) != 0) types.add(ResourceType.FLUIDS);
            if ((mask & 4) != 0) types.add(ResourceType.ENERGY);
        }
        return types;
    }

    void disconnect(BlockState next) {
        for (var side : Direction.values()) {
            if (next.getBlock() instanceof LogisticsPipeBlock
                && LogisticsPipeBlock.connection(next, side).endpoint()) continue;
            dropLocal(side);
            if (priorities.remove(side) != null) setChanged();
        }
    }

    private void dropLocal(Direction side) {
        var inventory = local.remove(side);
        if (inventory == null) return;
        inventory.dropAll(payload -> net.minecraft.world.level.block.Block.popResource(
            level, worldPosition, MachineRecoveryItem.create(payload)));
        setChanged();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (tier != EnergyTier.NONE) tag.putString("energyTier", tier.name());
        if (pendingEnergy > 0) tag.putInt("pendingEnergy", pendingEnergy);
        for (var side : Direction.values()) {
            if (!local.containsKey(side) && priority(side) == 0) continue;
            var entry = new CompoundTag();
            entry.putInt("priority", priority(side));
            var inventory = local.get(side);
            if (inventory != null) {
                var ids = new ListTag();
                for (var group : inventory.groups()) ids.add(StringTag.valueOf(group.type().id().toString()));
                entry.put("resourceTypes", ids);
                entry.put("inventory", inventory.save(registries));
            }
            tag.put(side.getSerializedName(), entry);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        tier = EnergyTier.BASIC.name().equals(tag.getString("energyTier")) ? EnergyTier.BASIC : EnergyTier.NONE;
        pendingEnergy = Math.max(0, tag.getInt("pendingEnergy"));
        if (level != null && level.isClientSide) {
            powered = tag.getBoolean("powered");
            requestModelDataUpdate();
            syncEnergy();
            return;
        }
        local.clear();
        priorities.clear();
        for (var side : Direction.values()) {
            var entry = tag.getCompound(side.getSerializedName());
            if (entry.isEmpty()) continue;
            priorities.put(side, entry.getInt("priority"));
            if (entry.contains("inventory")) {
                var inventory = createInventory(savedTypes(entry));
                inventory.load(entry.getCompound("inventory"), registries);
                local.put(side, inventory);
            }
        }
    }
}
