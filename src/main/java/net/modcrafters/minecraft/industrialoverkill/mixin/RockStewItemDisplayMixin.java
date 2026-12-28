package net.modcrafters.minecraft.industrialoverkill.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import zone.moddev.mc.lib.gui.model.ProcessorVariable;
import zone.moddev.mc.lib.machine.definition.ItemDisplay;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineVisualState;

@Mixin(targets = "zone.moddev.mc.lib.machine.neoforge.client.MachineItemDisplay", remap = false)
abstract class RockStewItemDisplayMixin {
    @Shadow @Final private ItemDisplay display;
    @Unique private static final ProcessorVariable industrialOverkill$product =
        ProcessorVariable.parse("$processors.rock_stew.display_product");

    @ModifyExpressionValue(method = "renderAt", require = 1, at = @At(value = "INVOKE",
        target = "Lzone/moddev/mc/lib/machine/definition/ItemDisplay;emissive()Z"))
    private boolean industrialOverkill$lightProduct(boolean emissive, DefinedMachineEntity machine) {
        if (emissive || !industrialOverkill$product.equals(display.variable())) return emissive;
        var state = machine.getModelData().get(MachineVisualState.VARIABLES);
        return state != null && Boolean.TRUE.equals(state.get("processors.rock_stew.running"))
            && !Boolean.TRUE.equals(state.get("processors.rock_stew.paused"))
            && !Boolean.TRUE.equals(state.get("processors.rock_stew.held"));
    }
}
