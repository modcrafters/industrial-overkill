package net.modcrafters.minecraft.industrialoverkill.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.material.Fluid;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.logistics.PipeMotion;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.fluids.FluidStack;
import org.joml.Quaternionf;

final class PipeCargoRenderer {
    private static final PipeItemBatch ITEMS = new PipeItemBatch();
    private static final PipeCube FLUID_CORE = new PipeCube(.084f);
    private static final PipeCube SHELL = new PipeCube(.102f);
    private static final Map<Integer, Shipment> samples = new HashMap<>();
    private static final Map<TextureAtlasSprite, Integer> colors = new WeakHashMap<>();
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("block/white_concrete");
    private record FluidKey(Fluid fluid, int amount, DataComponentPatch components) {}
    record Appearance(TextureAtlasSprite sprite, int tint, int color) {}
    private static final Map<FluidKey, Appearance> fluids = new LinkedHashMap<>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<FluidKey, Appearance> eldest) { return size() > 128; }
    };

    private static final class Shipment {
        PipeMotion.Playback playback;
        PipeCargoLod lod;
        Appearance appearance;
    }
    // The opt-in client benchmark can isolate either layer without changing packet handling or playback.
    static boolean drawItems = true, drawFields = true;
    static int batchedItems, spriteItems;
    static int sampleCount() { return samples.size(); }

    private static long clientTick;
    private static final ResourceLocation FIELD = ResourceLocation.fromNamespaceAndPath(
        IndustrialOverkill.MOD_ID, "block/containment_field");
    private static final ResourceLocation FALLBACK_FLUID = ResourceLocation.withDefaultNamespace("block/water_still");
    private static ClientLevel world;

    static void clearTextures() {
        ITEMS.clear();
        colors.clear();
        fluids.clear();
        for (var shipment : samples.values()) shipment.appearance = null;
    }

    static Appearance appearance(FluidStack stack, Function<ResourceLocation, TextureAtlasSprite> atlas) {
        var key = new FluidKey(stack.getFluid(), stack.getAmount(), stack.getComponentsPatch());
        return fluids.computeIfAbsent(key, k -> {
            var extension = IClientFluidTypeExtensions.of(k.fluid());
            var texture = extension.getStillTexture(stack);
            var sprite = atlas.apply(texture == null ? FALLBACK_FLUID : texture);
            // Keep translucent water opaque inside the outer field.
            int tint = extension.getTintColor(stack) | 0xff000000;
            int color = colors.computeIfAbsent(sprite, PipeCargoRenderer::averageColor);
            return new Appearance(sprite, tint, FastColor.ARGB32.multiply(color, tint));
        });
    }

    static void register() {
        PipeMotion.receive = motion -> {
            var level = Minecraft.getInstance().level;
            if (level == null) return;
            if (level != world) {
                samples.clear();
                clearTextures();
            }
            world = level;
            if (motion.duration() == 0) samples.remove(motion.id());
            else {
                var shipment = samples.computeIfAbsent(motion.id(), ignored -> new Shipment());
                if (shipment.appearance != null && !FluidStack.matches(shipment.playback.current().fluid(), motion.fluid()))
                    shipment.appearance = null;
                shipment.playback = PipeMotion.Playback.receive(shipment.playback, motion, clientTick);
            }
        };
        // Level time is periodically corrected by the server. Keep interpolation on a local clock.
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            if (!Minecraft.getInstance().isPaused()) clientTick++;
        });
        NeoForge.EVENT_BUS.addListener(PipeCargoRenderer::render);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.LevelEvent.Unload event) -> {
            if (event.getLevel() == world) {
                samples.clear();
                clearTextures();
                world = null;
            }
        });
    }

    private static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || samples.isEmpty()) return;
        var client = Minecraft.getInstance();
        if (client.level != world) return;
        batchedItems = spriteItems = 0;
        var camera = event.getCamera();
        var pose = event.getPoseStack();
        FLUID_CORE.beginFrame();
        SHELL.beginFrame();
        var buffers = client.renderBuffers().bufferSource();
        var atlas = client.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        var field = atlas.apply(FIELD);
        var white = atlas.apply(WHITE);
        var shellLayer = RenderType.entityTranslucentCull(TextureAtlas.LOCATION_BLOCKS);
        var fluidLayer = RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS);
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var it = samples.values().iterator(); it.hasNext();) {
            var shipment = it.next();
            var sample = shipment.playback;
            var motion = sample.current();
            float age = clientTick - sample.tick() + partial;
            if (sample.expired(age)) {
                it.remove();
                continue;
            }
            var point = sample.position(age).subtract(camera.getPosition());
            var lod = shipment.lod = PipeCargoLod.select(point.lengthSqr(), shipment.lod);
            if (lod == PipeCargoLod.HIDDEN) continue;
            pose.pushPose();
            pose.translate(point.x, point.y + (motion.stuck() ? .038 * Math.sin(age * Math.PI / 5) : 0), point.z);
            if (drawItems && !motion.item().isEmpty()) {
                if (lod != PipeCargoLod.MODEL) {
                    var item = motion.item();
                    var sprite = client.getItemRenderer().getModel(item, world, null, 0).getParticleIcon();
                    int tint = client.getItemColors().getColor(item, 0) | 0xff000000;
                    core(pose, camera.rotation(), buffers.getBuffer(fluidLayer), lod, sprite, white, tint, .08f);
                    spriteItems++;
                    batchedItems++;
                } else if (ITEMS.queue(client, motion.item(), pose.last())) {
                    batchedItems++;
                } else {
                    pose.pushPose();
                    pose.mulPose(camera.rotation());
                    pose.scale(.16f, .16f, .16f);
                    client.getItemRenderer().renderStatic(motion.item(), ItemDisplayContext.FIXED, LightTexture.FULL_BRIGHT,
                        OverlayTexture.NO_OVERLAY, pose, buffers, world, 0);
                    pose.popPose();
                }
            } else if (drawItems && !motion.fluid().isEmpty()) {
                if (shipment.appearance == null) shipment.appearance = appearance(motion.fluid(), atlas);
                var fluid = shipment.appearance;
                var out = buffers.getBuffer(fluidLayer);
                if (lod == PipeCargoLod.MODEL) FLUID_CORE.draw(pose.last(), out, fluid.sprite(), fluid.tint());
                else if (lod == PipeCargoLod.COLOR) billboard(pose, camera.rotation(), out, .06f, 0, white, fluid.color());
                else billboard(pose, camera.rotation(), out, .084f, 0, fluid.sprite(), fluid.tint());
            }
            if (drawFields) {
                int tint = motion.stuck() ? 0xffffae42 : 0xff78eaff;
                var out = buffers.getBuffer(shellLayer);
                if (lod == PipeCargoLod.FLAT_FIELD)
                    billboard(pose, camera.rotation(), out, .102f, .09f, field, tint);
                else if (lod == PipeCargoLod.COLOR)
                    SHELL.draw(pose.last(), out, white, tint & 0x40ffffff);
                else SHELL.draw(pose.last(), out, field, tint);
            }
            pose.popPose();
        }
        if (drawItems) ITEMS.flush(pose, camera.rotation(), buffers);
        buffers.endBatch(fluidLayer);
        if (drawFields) buffers.endBatch(shellLayer);
    }

    private static void core(PoseStack pose, Quaternionf camera, VertexConsumer out, PipeCargoLod lod,
                             TextureAtlasSprite sprite, TextureAtlasSprite white, int tint, float radius) {
        if (lod == PipeCargoLod.COLOR) {
            int color = colors.computeIfAbsent(sprite, PipeCargoRenderer::averageColor);
            billboard(pose, camera, out, .06f, 0, white, FastColor.ARGB32.multiply(color, tint));
        } else billboard(pose, camera, out, radius, 0, sprite, tint);
    }

    private static int averageColor(TextureAtlasSprite sprite) {
        int w = sprite.contents().width(), h = sprite.contents().height();
        int r = 0, g = 0, b = 0, weight = 0;
        // Sample at most 32 x 32 texels even on high-resolution resource packs.
        for (int y = 0; y < h; y += (h + 31) / 32) {
            for (int x = 0; x < w; x += (w + 31) / 32) {
                int abgr = sprite.getPixelRGBA(0, x, y);
                int a = abgr >>> 24;
                r += (abgr & 255) * a;
                g += (abgr >> 8 & 255) * a;
                b += (abgr >> 16 & 255) * a;
                weight += a;
            }
        }
        return weight == 0 ? -1 : FastColor.ARGB32.color(255, r / weight, g / weight, b / weight);
    }

    private static void billboard(PoseStack pose, Quaternionf camera, VertexConsumer out, float r, float z,
                                  TextureAtlasSprite sprite, int tint) {
        pose.pushPose();
        pose.mulPose(camera);
        var face = pose.last();
        for (int i = 0; i < 4; i++) {
            boolean left = i == 0 || i == 3, bottom = i < 2;
            out.addVertex(face, left ? -r : r, bottom ? -r : r, z).setColor(tint)
                .setUv(left ? sprite.getU0() : sprite.getU1(), bottom ? sprite.getV1() : sprite.getV0())
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(face, 0, 0, 1);
        }
        pose.popPose();
    }

}
