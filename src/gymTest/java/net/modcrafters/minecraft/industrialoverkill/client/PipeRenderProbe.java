package net.modcrafters.minecraft.industrialoverkill.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;

/** Render-thread access for the fixture. The live sample map remains private to the renderer. */
public final class PipeRenderProbe {
    private PipeRenderProbe() {}

    public static void checkFluidCache() {
        var atlas = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        var water = new FluidStack(Fluids.WATER, 250);
        var first = PipeCargoRenderer.appearance(water, atlas);
        if (first != PipeCargoRenderer.appearance(water.copy(), atlas))
            throw new AssertionError("Equivalent stacks should reuse their appearance");
        var named = water.copy();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Variant"));
        if (first == PipeCargoRenderer.appearance(named, atlas)
            || first == PipeCargoRenderer.appearance(new FluidStack(Fluids.WATER, 100), atlas)
            || first == PipeCargoRenderer.appearance(new FluidStack(Fluids.LAVA, 250), atlas))
            throw new AssertionError("Distinct fluid variants shared an appearance entry");
        PipeCargoRenderer.clearTextures();
        if (first == PipeCargoRenderer.appearance(water, atlas))
            throw new AssertionError("Stale appearance after atlas invalidation");
    }

    public static void layers(boolean items, boolean fields) {
        PipeCargoRenderer.drawItems = items;
        PipeCargoRenderer.drawFields = fields;
    }

    public static int batchedItems() { return PipeCargoRenderer.batchedItems; }
    public static int spriteItems() { return PipeCargoRenderer.spriteItems; }
    public static int samples() { return PipeCargoRenderer.sampleCount(); }
}
