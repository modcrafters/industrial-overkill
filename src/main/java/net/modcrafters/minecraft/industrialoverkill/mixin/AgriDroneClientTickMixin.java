package net.modcrafters.minecraft.industrialoverkill.mixin;

import net.minecraft.resources.ResourceLocation;
import net.modcrafters.minecraft.industrialoverkill.client.AgriDroneClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;

@Mixin(value = DefinedMachineEntity.class, remap = false)
abstract class AgriDroneClientTickMixin {
    @Unique
    private static final ResourceLocation industrialOverkill$brain = ResourceLocation.parse("industrial_overkill:agri_brain");

    @Inject(method = "clientTick", at = @At("TAIL"), require = 1)
    private void industrialOverkill$tickDrone(CallbackInfo callback) {
        var machine = (DefinedMachineEntity) (Object) this;
        if (industrialOverkill$brain.equals(machine.definition.id())) AgriDroneClient.tick(machine);
    }
}
