package net.modcrafters.minecraft.industrialoverkill.arborist;

import net.minecraft.world.level.block.state.BlockState;

public enum SapStage {
    HEALTHY, FADING, LOW, DRY;

    public static SapStage of(int remaining, int capacity) {
        if (remaining < 0 || capacity <= 0) return HEALTHY;
        if (remaining == 0) return DRY;
        if (4L * remaining <= capacity) return LOW;
        return 2L * remaining <= capacity ? FADING : HEALTHY;
    }

    static SapStage of(int remaining, BlockState state) {
        var capacity = state.getBlockHolder().getData(TreeProducts.SAP_CAPACITY);
        return of(remaining, capacity == null ? 4000 : capacity);
    }
}
