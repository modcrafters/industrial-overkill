package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A short-lived visual sample. Ownership and routing never leave the server. */
public record PipeMotion(int id, BlockPos start, BlockPos pipe, BlockPos end, ItemStack item, FluidStack fluid,
                         boolean last, int duration) implements CustomPacketPayload {
    private static final Type<PipeMotion> TYPE = new Type<>(ResourceLocation.parse("industrial_overkill:pipe_motion"));
    private static final StreamCodec<RegistryFriendlyByteBuf, PipeMotion> CODEC = StreamCodec.of((buf, motion) -> {
        buf.writeVarInt(motion.id);
        buf.writeBlockPos(motion.start);
        buf.writeBlockPos(motion.pipe);
        buf.writeBlockPos(motion.end);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, motion.item);
        FluidStack.OPTIONAL_STREAM_CODEC.encode(buf, motion.fluid);
        buf.writeBoolean(motion.last);
        buf.writeVarInt(motion.duration);
    }, buf -> new PipeMotion(buf.readVarInt(), buf.readBlockPos(), buf.readBlockPos(), buf.readBlockPos(),
        ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), FluidStack.OPTIONAL_STREAM_CODEC.decode(buf),
        buf.readBoolean(), buf.readVarInt()));

    public static Consumer<PipeMotion> receive = motion -> {};

    @Override public Type<PipeMotion> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("2").playToClient(TYPE, CODEC, (motion, context) -> receive.accept(motion));
    }

    public boolean stuck() { return pipe.equals(end); }

    /** Adjacent segments share the same face midpoint. Turns always pass through the pipe center. */
    public Vec3 position(double age) {
        double t = Math.clamp(age / duration, 0.0, 1.0);
        return Vec3.atCenterOf(pipe).lerp(Vec3.atCenterOf(t < .5 ? start : end), Math.abs(t - .5));
    }

    /** Keep just the preceding segment when its successor arrives early. A late successor gets a
     * short hold at the shared face, while a delivered field expires immediately. */
    public record Playback(PipeMotion current, long tick, PipeMotion previous) {
        private static final int GRACE = 5;

        public static Playback receive(Playback old, PipeMotion next, long now) {
            if (old != null && !old.current.last && old.current.end.equals(next.pipe)
                && old.current.pipe.equals(next.start)) {
                long boundary = old.tick + old.current.duration;
                if (now < boundary && boundary - now <= GRACE)
                    return new Playback(next, boundary, old.current);
            }
            return new Playback(next, now, null);
        }

        public boolean expired(double age) {
            return age >= current.duration + (current.last && !current.stuck() ? 0 : GRACE);
        }

        public Vec3 position(double age) {
            return age < 0 && previous != null ? previous.position(previous.duration + age) : current.position(age);
        }
    }

    static void clear(ServerLevel level, int id, BlockPos pipe) {
        PacketDistributor.sendToPlayersTrackingChunk(level, new ChunkPos(pipe),
            new PipeMotion(id, pipe, pipe, pipe, ItemStack.EMPTY, FluidStack.EMPTY, true, 0));
    }

    static void send(ServerLevel level, int id, PipeCargo cargo, BlockPos start, BlockPos pipe, BlockPos end, boolean last) {
        if (!level.hasChunkAt(pipe)) return;
        PacketDistributor.sendToPlayersTrackingChunk(level, new ChunkPos(pipe),
            new PipeMotion(id, start, pipe, end, cargo.item().copyWithCount(1), cargo.fluid().copy(), last,
                pipe.equals(end) ? TransferModules.INTERVAL : TransferModules.STEP));
    }
}
