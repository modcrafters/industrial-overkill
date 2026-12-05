package net.modcrafters.minecraft.industrialoverkill.logistics;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Only fluid previews need extra synchronization. Vanilla menu slots carry the items. */
record StuckTanks(long session, Tank[] tanks) implements CustomPacketPayload {
    record Tank(int shipment, FluidStack fluid) {
        static final Tank EMPTY = new Tank(0, FluidStack.EMPTY);
    }

    private static final Type<StuckTanks> TYPE = new Type<>(ResourceLocation.parse("industrial_overkill:stuck_tanks"));
    private static final StreamCodec<RegistryFriendlyByteBuf, StuckTanks> CODEC = StreamCodec.of((buf, row) -> {
        buf.writeLong(row.session);
        for (var tank : row.tanks) {
            buf.writeVarInt(tank.shipment);
            FluidStack.OPTIONAL_STREAM_CODEC.encode(buf, tank.fluid);
        }
    }, buf -> {
        long session = buf.readLong();
        var tanks = new Tank[CollarMenu.STUCK_SLOTS];
        for (int i = 0; i < tanks.length; i++)
            tanks[i] = new Tank(buf.readVarInt(), FluidStack.OPTIONAL_STREAM_CODEC.decode(buf));
        return new StuckTanks(session, tanks);
    });

    @Override public Type<StuckTanks> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("2").playToClient(TYPE, CODEC, (row, context) -> {
            if (context.player().containerMenu instanceof CollarMenu menu && menu.sessionId() == row.session)
                menu.receiveTanks(row.tanks);
        });
    }
}
