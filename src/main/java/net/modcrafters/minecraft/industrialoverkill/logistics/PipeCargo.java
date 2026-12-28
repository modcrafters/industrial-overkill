package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.api.automation.TransferReservations;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.fluids.FluidStack;

/** A shipment owns exactly one detached payload until delivery or recovery. */
final class PipeCargo<H, S> {
    private final PipeResource<H, S> resource;
    private final PipeTransport<H, S> transport;
    private S value;

    PipeCargo(PipeResource<H, S> resource, S value) {
        this.resource = resource;
        this.transport = resource.transport();
        this.value = value;
    }

    PipeResource<H, S> resource() { return resource; }
    S value() { return value; }
    Object key() { return transport.key(value); }
    int amount() { return value == null ? 0 : transport.amount(value); }
    boolean empty() { return amount() <= 0; }
    void remaining(int amount) { value = amount <= 0 ? null : transport.withAmount(value, amount); }
    FluidStack fluid() { return resource == PipeResource.FLUIDS && value != null ? (FluidStack) value : FluidStack.EMPTY; }

    PipeMotion.Sample<S> visual() { return new PipeMotion.Sample<>(resource, transport.visual(value)); }

    // A registration has a unique payload type, including when two handlers use the same Java class.
    @SuppressWarnings("unchecked")
    boolean matches(PipeCargo<?, ?> other) {
        return resource == other.resource && transport.matches(value, (S) other.value);
    }

    PipeCargo<H, S> copy() { return new PipeCargo<>(resource, transport.withAmount(value, amount())); }

    static final class Pending {
        private PipeCargo<?, ?> sample;
        private int count;

        void add(PipeCargo<?, ?> cargo) {
            if (sample == null) sample = cargo;
            count += Math.min(Integer.MAX_VALUE - count, cargo.amount());
        }
    }

    static PipeCargo<?, ?> extract(ServerLevel level, PipePort from, PipePort to, Pending pending,
                                   Set<Object> preferred, int limit) {
        var resource = from.resource();
        if (resource == null || resource != to.resource() || limit <= 0) return null;
        return extract(resource, level, from, to, pending, preferred, limit);
    }

    private static <H, S> PipeCargo<H, S> extract(PipeResource<H, S> resource, ServerLevel level,
            PipePort from, PipePort to, Pending pending, Set<Object> preferred, int limit) {
        var transport = resource.transport();
        var taken = transport.extract(resource.type().handlerType().cast(from.handler()), limit, offered -> {
            if (transport.amount(offered) <= 0 || preferred.contains(transport.key(offered))
                || !from.acceptsOutput(level, offered)) return 0;
            return Math.min(limit, new PipeCargo<>(resource, offered).space(level, to, pending));
        });
        return taken == null || transport.amount(taken) <= 0 ? null : new PipeCargo<>(resource, taken);
    }

    boolean accepted(ServerLevel level, PipePort destination) {
        return destination != null && destination.resource() == resource && destination.mode().canInsert()
            && destination.acceptsInput(level, value);
    }

    int space(ServerLevel level, PipePort destination, Pending pending) {
        if (!accepted(level, destination) || pending != null && pending.sample != null && !matches(pending.sample)) return 0;
        int reserved = pending == null ? 0 : pending.count;
        return (int) TransferReservations.available(reserved, amount(), request ->
            transport.insert(resource.type().handlerType().cast(destination.handler()), value,
                (int) Math.min(Integer.MAX_VALUE, request), true));
    }

    void deliver(ServerLevel level, PipePort destination) {
        if (!accepted(level, destination)) return;
        int amount = amount();
        int accepted = transport.insert(resource.type().handlerType().cast(destination.handler()), value, amount, false);
        if (accepted > 0) remaining(amount - accepted);
    }

    CompoundTag save(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putString("resource", resource.type().id().toString());
        tag.put("payload", transport.codec().encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), value).getOrThrow());
        return tag;
    }

    static PipeCargo<?, ?> load(CompoundTag tag, HolderLookup.Provider registries) {
        if (!tag.contains("resource")) {
            if (tag.contains("item")) return new PipeCargo<>(PipeResource.ITEMS, ItemStack.parseOptional(registries, tag.getCompound("item")));
            if (tag.contains("fluid")) return new PipeCargo<>(PipeResource.FLUIDS, FluidStack.parseOptional(registries, tag.getCompound("fluid")));
            return null;
        }
        var resource = PipeResource.find(ResourceLocation.tryParse(tag.getString("resource")));
        return resource == null || !tag.contains("payload") ? null : decode(resource, tag.get("payload"), registries);
    }

    private static <H, S> PipeCargo<H, S> decode(PipeResource<H, S> resource, Tag payload, HolderLookup.Provider registries) {
        return resource.transport().codec().parse(registries.createSerializationContext(NbtOps.INSTANCE), payload)
            .result().map(value -> new PipeCargo<>(resource, value)).orElse(null);
    }

    ItemStack recovery(HolderLookup.Provider registries) {
        var stack = transport.recovery(value, registries);
        if (stack.isEmpty() || resource != PipeResource.ITEMS && stack.getCount() != 1)
            throw new IllegalStateException("Expected one recovery container for " + resource.type().id());
        return stack;
    }

    void drop(ServerLevel level, BlockPos pos) {
        Block.popResource(level, pos, recovery(level.registryAccess()));
    }
}
