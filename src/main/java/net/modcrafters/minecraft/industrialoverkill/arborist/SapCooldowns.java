package net.modcrafters.minecraft.industrialoverkill.arborist;

import net.minecraft.server.level.ServerLevel;
import zone.moddev.mc.lib.machine.neoforge.PositionCooldowns;

final class SapCooldowns {
    private SapCooldowns() {}

    static PositionCooldowns in(ServerLevel level) {
        return PositionCooldowns.in(level, "industrial_overkill_arborist_sap", "taps");
    }
}
