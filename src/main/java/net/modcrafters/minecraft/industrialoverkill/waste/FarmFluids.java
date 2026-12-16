package net.modcrafters.minecraft.industrialoverkill.waste;

import net.neoforged.bus.api.IEventBus;
import zone.moddev.mc.lib.machine.neoforge.FluidFamilies;
import zone.moddev.mc.lib.machine.neoforge.FluidFamilies.Family;

import static net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill.MOD_ID;

public final class FarmFluids {
    public static final FluidFamilies FAMILIES = new FluidFamilies(MOD_ID);

    public static final Family BIRCH_SAP = FAMILIES.add("birch_sap", 0xffddb768);
    public static final Family SEWAGE = FAMILIES.add("sewage", 0xff84623a);
    public static final Family FILTERED_SEWAGE = FAMILIES.add("filtered_sewage", 0xff54aa99);

    private FarmFluids() {}

    public static void register(IEventBus bus) {
        FAMILIES.register(bus);
    }
}
