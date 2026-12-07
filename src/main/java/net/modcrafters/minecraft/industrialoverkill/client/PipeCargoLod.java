package net.modcrafters.minecraft.industrialoverkill.client;

public enum PipeCargoLod {
    MODEL, SPRITE, FLAT_FIELD, COLOR, HIDDEN;

    // A one-block dead band centered on each transition. Never draw beyond 64.
    static PipeCargoLod select(double distanceSquared, PipeCargoLod previous) {
        if (distanceSquared >= 64 * 64 || previous == HIDDEN && distanceSquared >= 63 * 63) return HIDDEN;
        if (below(distanceSquared, previous, MODEL, 8)) return MODEL;
        if (below(distanceSquared, previous, SPRITE, 24)) return SPRITE;
        if (below(distanceSquared, previous, FLAT_FIELD, 40)) return FLAT_FIELD;
        return COLOR;
    }

    private static boolean below(double squared, PipeCargoLod previous, PipeCargoLod inner, double limit) {
        if (previous != null) limit += previous.ordinal() <= inner.ordinal() ? .5 : -.5;
        return squared < limit * limit;
    }
}
