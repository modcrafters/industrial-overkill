package net.modcrafters.minecraft.industrialoverkill.ranch;

enum RanchTool {
    SHEARS(0, "shears", RanchAddons.Socket.SHEARING),
    BUCKET(1, "containers", null),
    COURIER(2, "couriers", RanchAddons.Socket.PACKAGING);

    final int slot;
    final String legacyInventory;
    final RanchAddons.Socket addon;

    RanchTool(int slot, String legacyInventory, RanchAddons.Socket addon) {
        this.slot = slot;
        this.legacyInventory = legacyInventory;
        this.addon = addon;
    }
}
