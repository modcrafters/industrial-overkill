package net.modcrafters.minecraft.industrialoverkill.client;

import zone.moddev.mc.lib.client.DistanceBands;

public enum PipeCargoLod {
    MODEL, SPRITE, FLAT_FIELD, COLOR, HIDDEN;

    private static final DistanceBands<PipeCargoLod> LEVELS =
        new DistanceBands<>(java.util.List.of(values()), .5, 8, 24, 40, 64);

    static PipeCargoLod select(double distanceSquared, PipeCargoLod previous) {
        return LEVELS.select(distanceSquared, previous);
    }
}
