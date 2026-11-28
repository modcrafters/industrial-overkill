package net.modcrafters.minecraft.industrialoverkill.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.modcrafters.minecraft.industrialoverkill.client.EmissiveItemDisplay;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import zone.moddev.mc.lib.gui.model.ProcessorVariable;
import zone.moddev.mc.lib.machine.definition.ItemDisplay;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineVisualState;

@Mixin(targets = "zone.moddev.mc.lib.machine.neoforge.client.MachineItemDisplay", remap = false)
abstract class RockStewItemDisplayMixin {
    @Shadow @Final private ItemDisplay display;
    @Unique private static final ProcessorVariable industrialOverkill$product =
        ProcessorVariable.parse("$processors.rock_stew.display_product");

    @ModifyArgs(method = "render", require = 1, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;renderStatic(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;IILcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/level/Level;I)V"))
    private void industrialOverkill$lightProduct(Args args, DefinedMachineEntity machine, float partialTick,
                                                PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (!display.variable().equals(industrialOverkill$product)) return;
        var state = machine.getModelData().get(MachineVisualState.VARIABLES);
        if (state != null && Boolean.TRUE.equals(state.get("processors.rock_stew.running"))
            && !Boolean.TRUE.equals(state.get("processors.rock_stew.paused"))
            && !Boolean.TRUE.equals(state.get("processors.rock_stew.held"))) {
            args.set(2, LightTexture.FULL_BRIGHT);
            args.set(5, EmissiveItemDisplay.buffers(args.get(5)));
        }
    }
}
