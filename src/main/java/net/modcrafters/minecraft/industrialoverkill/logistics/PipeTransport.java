package net.modcrafters.minecraft.industrialoverkill.logistics;

import com.mojang.serialization.Codec;
import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;

/**
 * Server transfer and common serialization contract. H is the sided handler, S is one
 * detached stack of cargo. Amounts are positive, in the units chosen by the provider.
 * Never mutate a sample passed by the pipe. Simulations must have no side effects.
 */
public interface PipeTransport<H, S> {
    int amount(S stack);
    S withAmount(S stack, int amount);
    /** Stable resource identity for filtered-route priority. */
    Object key(S stack);
    /** True only when the stacks can share one capacity reservation, including components. */
    boolean matches(S first, S second);

    /**
     * Simulate each candidate up to limit, then ask capacity how much may be taken.
     * Extract at most that amount from one candidate. Return null if none fit.
     */
    S extract(H source, int limit, ToIntFunction<S> capacity);

    /** Return units accepted, at most requested. Simulations may include earlier in-flight batches. */
    int insert(H target, S sample, int requested, boolean simulate);

    Codec<S> codec();
    StreamCodec<RegistryFriendlyByteBuf, S> streamCodec();

    /** A detached sample for the client. May omit data that is irrelevant to rendering. */
    default S visual(S stack) { return withAmount(stack, amount(stack)); }

    /** Return a fresh, nonempty container (count one) holding the entire payload. Called for previews and drops. */
    ItemStack recovery(S stack, HolderLookup.Provider registries);
}
