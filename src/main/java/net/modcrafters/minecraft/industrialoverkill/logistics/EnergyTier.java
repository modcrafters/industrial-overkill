package net.modcrafters.minecraft.industrialoverkill.logistics;

enum EnergyTier {
    NONE(0), BASIC(256);

    final int rate;

    EnergyTier(int rate) { this.rate = rate; }
}
