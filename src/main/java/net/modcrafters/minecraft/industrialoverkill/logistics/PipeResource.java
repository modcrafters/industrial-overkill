package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.SideConfig;

/** Register once during common setup on both sides. Resource and collar group IDs are persistent. */
public final class PipeResource<H, S> {
    private static volatile List<PipeResource<?, ?>> registered = List.of();
    public static final PipeResource<IItemHandler, ItemStack> ITEMS = register(ResourceType.ITEMS, "items",
        Component.translatable("io.collar.items"), 0xe49d4a, Capabilities.ItemHandler.BLOCK, new ItemPipeTransport());
    public static final PipeResource<IFluidHandler, FluidStack> FLUIDS = register(ResourceType.FLUIDS, "fluids",
        Component.translatable("io.collar.fluids"), 0x5387d1, Capabilities.FluidHandler.BLOCK, new FluidPipeTransport());

    private final ResourceType<H> type;
    private final String groupId;
    private final Component name;
    private final int colour;
    private final BlockCapability<H, Direction> capability;
    private final PipeTransport<H, S> transport;
    private Function<PipeEndpoint<H, S>, ? extends PipeEndpoint.Adapter<H, S>> adapter;

    private PipeResource(ResourceType<H> type, String groupId, Component name, int colour,
                         BlockCapability<H, Direction> capability, PipeTransport<H, S> transport) {
        this.type = Objects.requireNonNull(type);
        this.groupId = groupId;
        this.name = name.copy();
        this.colour = colour;
        this.capability = Objects.requireNonNull(capability);
        this.transport = Objects.requireNonNull(transport);
    }

    /**
     * Bind a registered MMDLib type to its sided capability and payload contract.
     * Use a unique, stable lowercase group ID (for example example_gas) and a 24-bit RGB colour.
     * Register the returned handle with the client renderer from client-only code.
     */
    public static synchronized <H, S> PipeResource<H, S> register(ResourceType<H> type, String groupId,
            Component name, int colour, BlockCapability<H, Direction> capability, PipeTransport<H, S> transport) {
        if (type == ResourceType.ENERGY || groupId.equals("energy") || !groupId.matches("[a-z0-9_.-]{1,64}")
            || (colour & 0xff000000) != 0) throw new IllegalArgumentException("Invalid pipe group " + groupId);
        for (var existing : registered)
            if (existing.type == type || existing.groupId.equals(groupId))
                throw new IllegalArgumentException("Duplicate pipe resource or group " + type.id() + " / " + groupId);
        var entry = new PipeResource<>(type, groupId, name, colour, capability, transport);
        var next = new ArrayList<>(registered);
        next.add(entry);
        // Keep the original two groups first. Other mods may register in different orders.
        if (next.size() > 2) next.subList(2, next.size()).sort(Comparator.comparing(r -> r.type.id()));
        registered = List.copyOf(next);
        return entry;
    }

    public ResourceType<H> type() { return type; }
    public PipeTransport<H, S> transport() { return transport; }

    /**
     * Expose a sided handler on collars during RegisterCapabilitiesEvent. The adapter must implement
     * the resource's handler interface as well as PipeEndpoint.Adapter. Machine modules then use
     * their normal MMDLib transport, including its scheduling, filters and energy accounting.
     */
    public void registerEndpoint(RegisterCapabilitiesEvent event,
            Function<PipeEndpoint<H, S>, ? extends PipeEndpoint.Adapter<H, S>> factory) {
        if (adapter != null) throw new IllegalStateException("Duplicate pipe endpoint for " + type.id());
        adapter = Objects.requireNonNull(factory);
        event.registerBlockEntity(capability, LogisticsPipeBlock.COLLAR.get(),
            (collar, side) -> side == null ? null : adapt(new PipeEndpoint<>(collar, side, this, null)));
    }

    boolean hasEndpoint() { return adapter != null; }
    H adapt(PipeEndpoint<H, S> endpoint) { return type.handlerType().cast(adapter.apply(endpoint)); }

    public static List<PipeResource<?, ?>> values() { return registered; }

    public static PipeResource<?, ?> find(ResourceLocation id) {
        for (var entry : registered) if (entry.type.id().equals(id)) return entry;
        return null;
    }

    H handler(Level level, BlockPos pos, Direction side) { return level.getCapability(capability, pos, side); }

    ResourceGroup<H> group() {
        return new ResourceGroup<>(groupId, name, colour, type, IoMode.BOTH, List.of(0), List.of(), new SideConfig(IoMode.BOTH));
    }
}
