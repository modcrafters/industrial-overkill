package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A short-lived visual sample. Ownership and routing never leave the server. */
public record PipeMotion(int id, BlockPos start, BlockPos pipe, BlockPos end, Sample<?> sample,
                         DyeColor channel, boolean last, int duration) implements CustomPacketPayload {
    public record Sample<S>(PipeResource<?, S> resource, S value) {
        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeResourceLocation(resource.type().id());
            resource.transport().streamCodec().encode(buf, value);
        }

        private static <S> Sample<S> read(RegistryFriendlyByteBuf buf, PipeResource<?, S> resource) {
            return new Sample<>(resource, resource.transport().streamCodec().decode(buf));
        }
    }

    private static final Type<PipeMotion> TYPE = new Type<>(ResourceLocation.parse("industrial_overkill:pipe_motion"));
    static final StreamCodec<RegistryFriendlyByteBuf, PipeMotion> CODEC = StreamCodec.of((buf, motion) -> {
        buf.writeVarInt(motion.id);
        buf.writeBlockPos(motion.start);
        buf.writeBlockPos(motion.pipe);
        buf.writeBlockPos(motion.end);
        DyeColor.STREAM_CODEC.encode(buf, motion.channel);
        buf.writeBoolean(motion.last);
        buf.writeVarInt(motion.duration);
        if (motion.duration != 0) motion.sample.write(buf);
    }, buf -> {
        int id = buf.readVarInt();
        var start = buf.readBlockPos();
        var pipe = buf.readBlockPos();
        var end = buf.readBlockPos();
        var channel = DyeColor.STREAM_CODEC.decode(buf);
        boolean last = buf.readBoolean();
        int duration = buf.readVarInt();
        Sample<?> sample = null;
        if (duration != 0) {
            var type = buf.readResourceLocation();
            var resource = PipeResource.find(type);
            if (resource == null) throw new IllegalArgumentException("Unregistered pipe resource " + type);
            sample = Sample.read(buf, resource);
        }
        return new PipeMotion(id, start, pipe, end, sample, channel, last, duration);
    });

    public static Consumer<PipeMotion> receive = motion -> {};

    @Override public Type<PipeMotion> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("4").playToClient(TYPE, CODEC, (motion, context) -> receive.accept(motion));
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
            new PipeMotion(id, pipe, pipe, pipe, null, DyeColor.BLACK, true, 0));
    }

    static void send(ServerLevel level, int id, PipeCargo<?, ?> cargo, DyeColor channel,
                     BlockPos start, BlockPos pipe, BlockPos end, boolean last) {
        if (!level.hasChunkAt(pipe)) return;
        PacketDistributor.sendToPlayersTrackingChunk(level, new ChunkPos(pipe),
            new PipeMotion(id, start, pipe, end, cargo.visual(), channel, last,
                pipe.equals(end) ? PipeModule.INTERVAL : PipeModule.STEP));
    }
}
