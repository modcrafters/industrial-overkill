package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.gui.runtime.AddonRow;

import static zone.moddev.mc.lib.api.automation.AutomationInventory.COLUMNS;
import static zone.moddev.mc.lib.api.automation.AutomationInventory.SLOTS_PER_GROUP;

import java.util.EnumMap;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.ItemStackHandler;

import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.ConfigurableAddon;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.api.capabilities.SideConfig;

import zone.moddev.mc.lib.gui.WidgetType;
import zone.moddev.mc.lib.gui.WidgetAction;
import zone.moddev.mc.lib.gui.WidgetTypes;
import zone.moddev.mc.lib.gui.layout.AutomationLayout;
import zone.moddev.mc.lib.gui.layout.Rect;
import zone.moddev.mc.lib.gui.layout.ScreenLayout;
import zone.moddev.mc.lib.gui.model.containers.AutomationInventoryElement;
import zone.moddev.mc.lib.gui.runtime.AddonSession;
import zone.moddev.mc.lib.gui.runtime.MachineMenu;
import zone.moddev.mc.lib.gui.runtime.component.MenuComponentKey;
import zone.moddev.mc.lib.gui.runtime.component.MenuComponentRegistry;
import zone.moddev.mc.lib.gui.runtime.component.MenuSlotContributor;
import zone.moddev.mc.lib.gui.runtime.slot.MenuSlots;

public final class CollarMenu extends MachineMenu implements AddonSession {
    public static final ResourceLocation EDITOR = ResourceLocation.parse("industrial_overkill:pipe_collar");
    public static final WidgetAction<Integer> CONFIGURE = new WidgetAction<>(EDITOR,
        ByteBufCodecs.VAR_INT.cast(), 5, (context, action) -> context.menu() instanceof CollarMenu menu
            && (action & 7) == menu.side().ordinal() && menu.configure(context.player(), action >> 3));
    public static final WidgetAction<Integer> LINK = new WidgetAction<>(ResourceLocation.parse("industrial_overkill:pipe_link"),
        ByteBufCodecs.VAR_INT.cast(), 5, (context, action) -> context.menu() instanceof CollarMenu menu
            && action >= 0 && action < 12 && menu.setLink(context.player(), Direction.values()[action / 2], (action & 1) != 0));
    public static final WidgetAction<Integer> FILL = new WidgetAction<>(ResourceLocation.parse("industrial_overkill:fill_stuck"),
        ByteBufCodecs.VAR_INT.cast(), 5, (context, shipment) -> context.menu() instanceof CollarMenu menu
            && menu.fill(context.player(), shipment));
    public static final WidgetAction<Integer> OPEN_ADDON = new WidgetAction<>(ResourceLocation.parse("industrial_overkill:open_addon"),
        ByteBufCodecs.VAR_INT.cast(), 5, (context, slot) -> context.menu() instanceof CollarMenu menu
            && menu.openAddon(context.player(), slot));
    private static final WidgetAction<AddonSession.Edit> EDIT_ADDON = new WidgetAction<>(
        ResourceLocation.parse("industrial_overkill:edit_addon"), AddonSession.Edit.CODEC, 1024,
        (context, edit) -> context.menu() instanceof CollarMenu menu && menu.editAddon(context.player(), edit));
    // A nonzero handle names a single opening, with the local slot in its low three bits.
    private final DataSlot addonHandle = DataSlot.standalone();
    private int nextAddon, addonGroup;
    private Direction addonSide;
    private ResourceLocation addonEditorType;
    private AddonRow.Editor addonEditor;
    private AddonRow addonRow;
    private static final MenuComponentKey<Modules> MODULES = new MenuComponentKey<>(EDITOR, Modules.class);
    public static final int LOWER = 0, HIGHER = 1, CYCLE = 2, REVERSE = 6, SELECT = 10;
    private final DataSlot direction = DataSlot.standalone();
    private final EnumMap<Direction, DataSlot> selections = new EnumMap<>(Direction.class);
    private final EnumMap<Direction, DataSlot> modes = new EnumMap<>(Direction.class);
    private final DataSlot priority = DataSlot.standalone();
    public static final int STUCK_SLOTS = 3;
    private final DataSlot moreStuck = DataSlot.standalone();
    private final SimpleContainer stuck = new SimpleContainer(STUCK_SLOTS);
    private final PipeNetwork.StuckCargo[] shown = new PipeNetwork.StuckCargo[STUCK_SLOTS];
    private final Slot[] stuckSlots = new Slot[STUCK_SLOTS];
    private final Player viewer;
    private StuckTanks.Tank[] tanks = new StuckTanks.Tank[STUCK_SLOTS];
    private boolean tanksChanged;
    private long nextStuckRefresh = Long.MIN_VALUE;
    private final CollarEntity collar;
    record Endpoint(BlockEntity target, AutomationInventory inventory, List<ResourceGroup<?>> groups,
        boolean shared, boolean addons) {
        // The client has a compact list. The server stores every access point in the controller.
        int index(int local) {
            return inventory == null ? local : inventory.index(groups.get(local).id());
        }
    }

    private final EnumMap<Direction, Endpoint> endpoints;
    private static final Direction[] SIDES = Direction.values();

    public static int selectFace(Direction side) { return -1 - side.ordinal(); }
    public Direction side() { return SIDES[direction.get()]; }
    public boolean connected(Direction side) { return endpoints.containsKey(side); }
    private Endpoint endpoint() { return endpoints.get(side()); }
    public boolean shared() { return endpoint().shared(); }
    public boolean addons() { return endpoint().addons() && group().addonsEnabled(); }

    static void register() {
        WidgetTypes.GLOBAL.register(EDITOR, new WidgetType(java.util.Set.of(), widget -> {}, List.of(CONFIGURE, LINK, FILL, OPEN_ADDON, EDIT_ADDON)));
        MenuComponentRegistry.GLOBAL.register(MODULES, 0,
            context -> context.menu() instanceof CollarMenu menu ? new Modules(menu, context.inventory().player) : null);
    }

    static void writeOpening(RegistryFriendlyByteBuf data, Direction initial, EnumMap<Direction, Endpoint> endpoints) {
        data.writeEnum(initial);
        for (var side : SIDES) {
            var endpoint = endpoints.get(side);
            data.writeBoolean(endpoint != null);
            if (endpoint == null) continue;
            data.writeBoolean(endpoint.shared());
            data.writeBoolean(endpoint.addons());
            writeGroups(data, endpoint.groups());
        }
    }

    private static void writeGroups(RegistryFriendlyByteBuf data, List<ResourceGroup<?>> groups) {
        data.writeVarInt(groups.size());
        for (var group : groups) {
            data.writeResourceLocation(group.type().id());
            data.writeEnum(group.supported());
            data.writeInt(group.colour());
            data.writeBoolean(group.addonsEnabled());
            data.writeBoolean(group.sides().configurable());
            ComponentSerialization.STREAM_CODEC.encode(data, group.name());
        }
    }

    private static List<ResourceGroup<?>> readGroups(RegistryFriendlyByteBuf data) {
        int count = data.readVarInt();
        var groups = new java.util.ArrayList<ResourceGroup<?>>();
        for (int i = 0; i < count; i++) {
            var type = ResourceType.require(data.readResourceLocation());
            var supported = data.readEnum(IoMode.class);
            int colour = data.readInt();
            boolean addons = data.readBoolean();
            boolean configurable = data.readBoolean();
            var name = ComponentSerialization.STREAM_CODEC.decode(data);
            groups.add(new ResourceGroup<>("group_" + i, name, colour, type, supported,
                List.of(), List.of(), new SideConfig(IoMode.DISABLED).constrain(java.util.Set.of(), configurable)).addons(addons));
        }
        return groups;
    }

    private static RegistryFriendlyByteBuf prepareHost(Inventory player, RegistryFriendlyByteBuf data) {
        int start = data.readerIndex();
        CollarEntity.menuHost(player.player.level(), data.readBlockPos());
        data.readerIndex(start);
        return data;
    }

    CollarMenu(int id, Inventory player, RegistryFriendlyByteBuf data) {
        super(id, player, prepareHost(player, data));
        viewer = player.player;
        collar = (CollarEntity) blockEntity;
        var initial = data.readEnum(Direction.class);
        endpoints = new EnumMap<>(Direction.class);
        for (var side : SIDES) {
            if (!data.readBoolean()) continue;
            boolean shared = data.readBoolean();
            boolean addons = data.readBoolean();
            endpoints.put(side, new Endpoint(null, null, readGroups(data), shared, addons));
        }
        installEditor(initial);
    }

    CollarMenu(int id, Inventory player, CollarEntity collar, Direction initial, EnumMap<Direction, Endpoint> endpoints,
        long session) {
        super(id, player, collar, session);
        this.collar = collar;
        viewer = player.player;
        this.endpoints = endpoints;
        installEditor(initial);
    }

    @Override public MenuType<?> getType() { return LogisticsPipeBlock.MENU.get(); }

    private void installEditor(Direction initial) {
        java.util.Arrays.fill(tanks, StuckTanks.Tank.EMPTY);
        direction.set(initial.ordinal());
        addDataSlot(direction);
        for (var side : endpoints.keySet()) {
            var selection = DataSlot.standalone();
            selections.put(side, selection);
            addDataSlot(selection);
            var mode = DataSlot.standalone();
            modes.put(side, mode);
            addDataSlot(mode);
        }
        addDataSlot(priority);
        addDataSlot(moreStuck);
        addDataSlot(addonHandle);
        components().require(MODULES).install();
        refresh();
    }

    public List<ResourceGroup<?>> groups() { return endpoint().groups(); }
    public int selected() { return selections.get(side()).get(); }
    @Override public ItemStack attachedFilter(ItemStack stack) {
        if (connected(side()) && addons())
            for (int c = 0; c < COLUMNS; c++)
                if (module(c).getItem() == stack) return module(COLUMNS + c).getItem();
        return ItemStack.EMPTY;
    }

    public Slot module(int local) {
        return components().require(MODULES).slots.get(side()).get(selected() * SLOTS_PER_GROUP + local);
    }

    @Override
    public void clicked(int slot, int button, ClickType type, Player player) {
        if (type == ClickType.PICKUP && button == 1 && getCarried().isEmpty() && connected(side()) && addons()) {
            for (int local = 0; local < SLOTS_PER_GROUP; local++) {
                var entry = module(local);
                if (entry.index != slot || !entry.isActive()) continue;
                if (addonButton(local) != null) {
                    if (player instanceof ServerPlayer) openAddon(player, slot);
                    return;
                }
            }
        }
        super.clicked(slot, button, type, player);
    }

    public ConfigurableAddon.Button addonButton(int local) {
        var slot = module(local);
        var provider = slot.isActive() ? AddonCapabilities.configuration(slot.getItem()) : null;
        return provider == null ? null : provider.button(slot.getItem());
    }

    boolean openAddon(Player player, int slot) {
        if (player.isSpectator() || !stillValid(player) || !connected(side()) || !addons()) return false;
        var inventory = endpoint().inventory();
        if (inventory == null) return false;
        for (int local = 0; local < SLOTS_PER_GROUP; local++) {
            var entry = module(local);
            if (entry.index != slot || !entry.isActive()) continue;
            var stack = entry.getItem();
            var provider = AddonCapabilities.configuration(stack);
            if (provider == null || !inventory.accepts(endpoint().index(selected()) * SLOTS_PER_GROUP + local, stack)) return false;
            var row = new AddonRow(inventory, endpoint().index(selected()));
            nextAddon = nextAddon % 4095 + 1;
            int handle = (nextAddon << 3) | local;
            var editor = row.open(local, handle).orElse(null);
            if (editor == null) return false;
            addonRow = row;
            addonEditor = editor;
            addonEditorType = provider.editorType(stack);
            addonSide = side();
            addonGroup = selected();
            addonHandle.set(handle);
            return true;
        }
        return false;
    }

    private boolean currentAddon() {
        if (addonHandle.get() == 0 || addonSide != side() || addonGroup != selected()) return false;
        var inventory = endpoint().inventory();
        var stack = editingAddon();
        var provider = AddonCapabilities.configuration(stack);
        return inventory != null && provider != null && provider.editorType(stack).equals(addonEditorType)
            && addonRow != null && addonRow.inventory() == inventory && addonEditor.active();
    }

    boolean editAddon(Player player, AddonSession.Edit edit) {
        if (player.isSpectator() || !stillValid(player) || edit.handle() != addonHandle.get() || !currentAddon())
            return false;
        if (!addonEditor.apply(edit, getCarried(), player.registryAccess())) return false;
        if (edit.control().isEmpty()) addonHandle.set(0);
        return true;
    }

    @Override public ItemStack editingAddon() {
        if (addonHandle.get() == 0 || !connected(side()) || !addons()) return ItemStack.EMPTY;
        var slot = module(addonHandle.get() % SLOTS_PER_GROUP);
        return slot.isActive() ? slot.getItem() : ItemStack.EMPTY;
    }

    @Override public long addonIdentity() { return addonHandle.get(); }
    @Override public boolean addonPending() { return elementPending(bound.screen().find("connection").orElseThrow()); }
    @Override public void closeAddon() { submitAddon("", 0, ""); }

    @Override public boolean submitAddon(String control, int entry, String value) {
        var packet = prepareElementAction(bound.screen().find("connection").orElseThrow(), EDIT_ADDON,
            new AddonSession.Edit(addonHandle.get(), control, entry, value));
        packet.ifPresent(PacketDistributor::sendToServer);
        return packet.isPresent();
    }

    public static Rect stuckFrame(int index) { return new Rect(index * 20, 103, 18, 18); }
    public int moreStuck() { return moreStuck.get(); }
    Slot stuckSlot(int index) { return stuckSlots[index]; }

    private void refreshStuck() {
        if (!(collar.getLevel() instanceof ServerLevel level) || interacting()
            || level.getGameTime() < nextStuckRefresh) return;
        nextStuckRefresh = level.getGameTime() + 10;
        int extra = PipeNetwork.in(level).stuckCargo(level, collar.getBlockPos(), shown);
        moreStuck.set(Math.min(extra, Short.MAX_VALUE));
        for (int i = 0; i < shown.length; i++) {
            var cargo = shown[i];
            stuck.setItem(i, cargo == null ? ItemStack.EMPTY : cargo.stack().copy());
            var tank = cargo == null || cargo.fluid().isEmpty() ? StuckTanks.Tank.EMPTY
                : new StuckTanks.Tank(cargo.id(), cargo.fluid());
            if (tanks[i].shipment() != tank.shipment() || !FluidStack.matches(tanks[i].fluid(), tank.fluid()))
                tanksChanged = true;
            tanks[i] = tank;
        }
    }

    void receiveTanks(StuckTanks.Tank[] row) { tanks = row; }
    public FluidStack stuckFluid(int index) { return tanks[index].fluid(); }
    public int tankShipment(int index) { return tanks[index].shipment(); }

    boolean fill(Player player, int shipment) {
        if (player != viewer || player.isSpectator() || !stillValid(player)
            || !(collar.getLevel() instanceof ServerLevel level)) return false;
        var cursor = getCarried();
        int free = player.getInventory().getFreeSlot();
        if (cursor.isEmpty() || cursor.getCount() > 1 && free < 0) return false;
        for (var cargo : shown) {
            if (cargo == null || cargo.id() != shipment || cargo.fluid().isEmpty()) continue;
            var filled = PipeNetwork.in(level).fillContainer(level, collar.getBlockPos(), cargo, cursor);
            nextStuckRefresh = Long.MIN_VALUE;
            if (filled.isEmpty()) return false;
            if (cursor.getCount() == 1) setCarried(filled);
            else {
                player.getInventory().setItem(free, filled);
                setCarried(cursor.copyWithCount(cursor.getCount() - 1));
            }
            broadcastChanges();
            return true;
        }
        return false;
    }

    /** Native output slots backed by per-viewer snapshots, never a second persistent inventory. */
    private final class StuckSlot extends Slot {
        private final int indexInRow;

        StuckSlot(int index, Rect frame) {
            super(stuck, index, frame.x() + 1, frame.y() + 1);
            indexInRow = index;
        }

        @Override public boolean mayPlace(ItemStack stack) { return false; }

        @Override public boolean mayPickup(Player player) {
            if (player.isSpectator() || !hasItem()) return false;
            if (!(collar.getLevel() instanceof ServerLevel level)) return true;
            boolean valid = stillValid(player) && PipeNetwork.in(level).canTake(collar.getBlockPos(), shown[indexInRow]);
            if (!valid) nextStuckRefresh = Long.MIN_VALUE;
            return valid;
        }

        @Override public void onTake(Player player, ItemStack stack) {
            super.onTake(player, stack);
            if (collar.getLevel() instanceof ServerLevel level && shown[indexInRow] != null) {
                PipeNetwork.in(level).taken(level, collar.getBlockPos(), shown[indexInRow], getItem().getCount());
                shown[indexInRow] = null;
                nextStuckRefresh = Long.MIN_VALUE;
            }
        }
    }

    public static Rect frame(int local) {
        var first = AutomationLayout.addon(0);
        var slot = local < COLUMNS ? AutomationLayout.addon(local) : AutomationLayout.filter(local - COLUMNS);
        return slot.offset(98 - first.x(), 69 - first.y());
    }

    public ResourceGroup<?> group() { return group(side()); }
    public ResourceGroup<?> group(Direction side) {
        return endpoints.get(side).groups().get(selections.get(side).get());
    }
    public int priority() { return priority.get(); }
    public boolean available() { return available(side()); }
    public boolean available(Direction side) { return connected(side) && modes.get(side).get() >= 0; }
    public IoMode mode() { return mode(side()); }
    public IoMode mode(Direction side) {
        return available(side) ? IoMode.values()[modes.get(side).get()] : IoMode.DISABLED;
    }

    private RelativeFace relativeFace(Direction side) {
        var group = group(side);
        for (var candidate : RelativeFace.values()) {
            if (group.world(candidate) == side.getOpposite()) return candidate;
        }
        throw new IllegalStateException("Unmapped machine face");
    }

    private void refresh() {
        refreshStuck();
        if (endpoints.isEmpty() || endpoint().inventory() == null) return;
        if (addonHandle.get() != 0 && !currentAddon()) addonHandle.set(0);
        // Every face shows its own selected resource, including changes made in a machine drawer.
        for (var side : endpoints.keySet()) {
            var sides = group(side).sides();
            var relative = relativeFace(side);
            modes.get(side).set(sides.faceAvailable(relative) ? sides.get(relative).ordinal() : -1);
        }
        priority.set(collar.priority(side()));
    }

    @Override
    public void broadcastChanges() {
        refresh();
        super.broadcastChanges();
        if (tanksChanged && viewer instanceof ServerPlayer player && player.containerMenu == this) {
            PacketDistributor.sendToPlayer(player, new StuckTanks(sessionId(), tanks.clone()));
            tanksChanged = false;
        }
    }

    @Override
    public boolean stillValid(Player player) {
        if (!super.stillValid(player)) return false;
        if (endpoints.isEmpty() || endpoint().inventory() == null) return true;
        var level = player.level();
        for (var side : endpoints.keySet()) {
            var endpoint = endpoints.get(side);
            var other = collar.getBlockPos().relative(side);
            if (!level.hasChunkAt(other) || level.getBlockEntity(other) != endpoint.target()
                || !collar.ownsConfiguration(side, endpoint.inventory(), endpoint.groups())
                || !LogisticsPipeBlock.connection(collar.getBlockState(), side).endpoint()
                || !player.canInteractWithBlock(other, 4.0)) return false;
        }
        return true;
    }

    public boolean blocked(Direction side) {
        var state = collar.getLevel().getBlockState(collar.getBlockPos());
        return state.getBlock() instanceof LogisticsPipeBlock
            && LogisticsPipeBlock.connection(state, side) == LogisticsPipeBlock.Connection.BLOCKED;
    }

    public static ItemStack blockerIcon() { return new ItemStack(LogisticsPipeBlock.BLOCKER.get()); }

    public boolean pipeNeighbor(Direction side) {
        var level = collar.getLevel();
        var other = collar.getBlockPos().relative(side);
        return level.hasChunkAt(other) && level.getBlockState(other).getBlock() instanceof LogisticsPipeBlock;
    }

    public boolean linked(Direction side) {
        return LogisticsPipeBlock.linked(collar.getLevel(), collar.getBlockPos(), side);
    }

    boolean setLink(Player player, Direction side, boolean connect) {
        if (player != viewer || player.isSpectator() || !stillValid(player)
            || !(collar.getLevel() instanceof ServerLevel level) || !pipeNeighbor(side)
            || !player.canInteractWithBlock(collar.getBlockPos().relative(side), 4.0)) return false;
        if (!LogisticsPipeBlock.setLink(level, collar.getBlockPos(), side, connect)) return false;
        nextStuckRefresh = Long.MIN_VALUE;
        refreshStuck();
        return true;
    }

    boolean configure(Player player, int action) {
        if (endpoints.isEmpty() || endpoint().inventory() == null || player.isSpectator() || !stillValid(player)) return false;
        if (action < 0) {
            int index = -1 - action;
            if (index >= SIDES.length || !connected(SIDES[index])) return false;
            direction.set(index);
        } else if (action >= SELECT && action - SELECT < groups().size()) {
            selections.get(side()).set(action - SELECT);
        } else switch (action) {
            case LOWER, HIGHER -> {
                var side = side();
                collar.priority(side, collar.priority(side) + (action == HIGHER ? 1 : -1));
            }
            default -> {
                boolean reverse = action >= REVERSE;
                int expected = action - (reverse ? REVERSE : CYCLE);
                if (expected < 0 || expected >= IoMode.values().length
                    || !group().cycle(relativeFace(side()), IoMode.values()[expected], reverse)) return false;
                collar.syncConnector(side(), endpoint().inventory());
            }
        }
        refresh();
        return true;
    }

    private static final class Modules implements MenuSlotContributor {
        private final CollarMenu menu;
        private final Player player;
        private final EnumMap<Direction, List<Slot>> slots = new EnumMap<>(Direction.class);
        private MenuSlots.Registrar registrar;

        Modules(CollarMenu menu, Player player) {
            this.menu = menu;
            this.player = player;
        }

        @Override public void addSlots(MenuSlots.Registrar registrar, ScreenLayout layout) {
            // The node faces and their groups arrive after MachineMenu assembles its standard components.
            this.registrar = registrar;
        }

        void install() {
            menu.endpoints.forEach((side, endpoint) -> {
                if (endpoint.addons()) install(side, endpoint);
            });
            var origin = menu.layout().bounds(menu.bound.screen().find("connection").orElseThrow());
            for (int i = 0; i < STUCK_SLOTS; i++) {
                var slot = menu.new StuckSlot(i, stuckFrame(i).offset(origin.x(), origin.y()));
                menu.stuckSlots[i] = slot;
                registrar.add(slot, null, MenuSlots.Role.AUXILIARY, "stuck");
            }
            registrar = null;
        }

        private void install(Direction side, Endpoint endpoint) {
            var inventory = endpoint.inventory();
            var storage = inventory == null ? clientStorage(endpoint) : inventory.slots();
            var faceSlots = new java.util.ArrayList<Slot>();
            slots.put(side, faceSlots);
            var origin = menu.layout().bounds(menu.bound.screen().find("connection").orElseThrow());
            for (int i = 0; i < endpoint.groups().size() * SLOTS_PER_GROUP; i++) {
                int group = i / SLOTS_PER_GROUP;
                int local = i % SLOTS_PER_GROUP;
                var element = AutomationInventoryElement.defaultSlot(local);
                var slot = element.createSlot(storage, endpoint.index(group) * SLOTS_PER_GROUP + local, frame(local).offset(origin.x(), origin.y()),
                    () -> side == menu.side() && group == menu.selected() && menu.addons() && visible(local), menu::interacting, () -> {
                        if (inventory != null) inventory.owner().setChanged();
                    });
                registrar.add(slot, element, element.role(), endpoint.groups().get(group).id());
                faceSlots.add(slot);
            }
        }

        private boolean visible(int local) {
            if (local < COLUMNS || menu.module(local).hasItem()) return true;
            var stack = menu.module(local - COLUMNS).getItem();
            var addon = stack.getCapability(AddonCapabilities.ADDON);
            return addon != null && addon.supportsFilters(stack);
        }

        private ItemStackHandler clientStorage(Endpoint endpoint) {
            return new ItemStackHandler(endpoint.groups().size() * SLOTS_PER_GROUP) {
                @Override public int getSlotLimit(int slot) { return 1; }
                @Override public boolean isItemValid(int slot, ItemStack stack) {
                    if (slot % SLOTS_PER_GROUP < COLUMNS)
                        return AutomationInventory.acceptsAddon(endpoint.groups().get(slot / SLOTS_PER_GROUP), this, slot, stack);
                    var parent = getStackInSlot(slot - COLUMNS);
                    var addon = parent.getCapability(AddonCapabilities.ADDON);
                    return addon != null && addon.acceptsFilter(parent, stack);
                }
            };
        }

        @Override public List<Slot> destinations(ItemStack stack) {
            return slots.getOrDefault(menu.side(), List.of()).stream().filter(slot -> slot.isActive() && slot.mayPlace(stack)).toList();
        }

        @Override public void beforeInteraction() { recover(null); }
        @Override public void afterInteraction() {
            recover(player);
            menu.refreshStuck();
        }

        private void recover(Player viewer) {
            if (menu.endpoints.isEmpty()) return;
            var inventory = menu.endpoint().inventory();
            if (inventory == null) return;
            inventory.revalidate();
            inventory.recover(viewer);
        }
    }
}
