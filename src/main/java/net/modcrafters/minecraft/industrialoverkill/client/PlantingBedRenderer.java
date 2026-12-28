package net.modcrafters.minecraft.industrialoverkill.client;

import zone.moddev.mc.lib.client.EmissiveItemDisplay;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.textures.FluidSpriteCache;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.bed.PlantingBedEntity;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class PlantingBedRenderer implements BlockEntityRenderer<DefinedMachineEntity> {
    private static final float FLOOR = 29 / 32f;
    private static final float EDGE = 6 / 32f;
    private static final float SOIL_WIDTH = 1 - 2 * EDGE;
    private final RandomSource random = RandomSource.create();

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(MachineContent.entityType(FarmSupplies.id("not_a_hydroponic_bed")),
            context -> new PlantingBedRenderer());
    }

    @Override
    public void render(DefinedMachineEntity machine, float partialTick, PoseStack pose, MultiBufferSource buffers,
        int packedLight, int overlay) {
        if (!(machine instanceof PlantingBedEntity bed) || bed.getLevel() == null) return;
        var models = Minecraft.getInstance().getBlockRenderer();
        var light = LevelRenderer.getLightColor(bed.getLevel(), bed.getBlockPos().above());
        var soil = bed.grower.visibleSoil();
        SoilTexture liquid = null;
        if (soil.getBlock() instanceof LiquidBlock) {
            var fluid = soil.getFluidState();
            var pos = bed.getBlockPos();
            liquid = new SoilTexture(FluidSpriteCache.getFluidSprites(bed.getLevel(), pos, fluid)[0],
                IClientFluidTypeExtensions.of(fluid).getTintColor(fluid, bed.getLevel(), pos));
        }
        renderDisplay(bed, soil, liquid, pose, buffers, overlay);
        // The baked casing already includes the default dirt, including on the inventory item.
        if (liquid != null) {
            pose.pushPose();
            pose.translate(EDGE, FLOOR + .002, 1 - EDGE);
            pose.mulPose(Axis.XP.rotationDegrees(-90));
            liquid.draw(pose, buffers.getBuffer(Sheets.translucentCullBlockSheet()), light, overlay,
                0, 0, SOIL_WIDTH, SOIL_WIDTH, 1);
            pose.popPose();
        } else if (!soil.is(Blocks.DIRT)) {
            pose.pushPose();
            pose.translate(EDGE, FLOOR - .014, EDGE);
            pose.scale(SOIL_WIDTH, .016f, SOIL_WIDTH);
            models.renderSingleBlock(soil, pose, buffers, light, overlay);
            pose.popPose();
        }
        var plant = bed.grower.visiblePlant();
        if (plant == null || !bed.hasCropSpace()) return;
        pose.pushPose();
        float height = SOIL_WIDTH * plant.heightScale();
        pose.translate(EDGE, FLOOR + height * plant.modelLiftPixels() / 16, EDGE);
        pose.scale(SOIL_WIDTH, height, SOIL_WIDTH);
        models.renderSingleBlock(plant.state(), pose, buffers, light, overlay);
        pose.popPose();
    }

    private void renderDisplay(PlantingBedEntity bed, BlockState soil, SoilTexture liquid, PoseStack pose,
        MultiBufferSource buffers, int overlay) {
        var level = bed.getLevel();
        var pos = bed.getBlockPos();
        var facing = bed.facing();
        if (!Block.shouldRenderFace(bed.getBlockState(), level, pos, facing, pos.relative(facing))) return;
        var client = Minecraft.getInstance();
        boolean lit = bed.grower.processing();
        int light = lit ? LightTexture.FULL_BRIGHT : LevelRenderer.getLightColor(level, pos.relative(facing));
        var displayBuffers = lit ? EmissiveItemDisplay.buffers(buffers) : buffers;

        pose.pushPose();
        pose.translate(.5, 0, .5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        pose.translate(0, 0, .503);
        var strip = liquid != null ? liquid : soilSide(bed, soil);
        var layer = liquid != null ? Sheets.translucentCullBlockSheet() : Sheets.cutoutBlockSheet();
        // Sample the top three rows so soils such as podzol keep their surface edge.
        strip.draw(pose, displayBuffers.getBuffer(layer), light, overlay, -.25f, 10 / 32f, .25f, 13 / 32f, 3 / 16f);
        var harvest = bed.grower.displayedHarvest();
        if (harvest != Items.AIR) {
            pose.translate(0, 17.5 / 32, .0005);
            pose.scale(8 / 32f, 8 / 32f, .001f);
            client.getItemRenderer().renderStatic(harvest.getDefaultInstance(), ItemDisplayContext.GUI, light, overlay,
                pose, displayBuffers, level, 0);
        }
        pose.popPose();
    }

    private SoilTexture soilSide(PlantingBedEntity bed, BlockState soil) {
        var client = Minecraft.getInstance();
        var model = client.getBlockRenderer().getBlockModel(soil);
        random.setSeed(42);
        var faces = model.getQuads(soil, Direction.NORTH, random, ModelData.EMPTY, null);
        var face = faces.isEmpty() ? null : faces.getFirst();
        if (face == null) {
            random.setSeed(42);
            for (var quad : model.getQuads(soil, null, random, ModelData.EMPTY, null)) {
                if (quad.getDirection() == Direction.NORTH) {
                    face = quad;
                    break;
                }
            }
        }
        var sprite = face == null ? model.getParticleIcon(ModelData.EMPTY) : face.getSprite();
        int color = face != null && face.isTinted()
            ? 0xff000000 | client.getBlockColors().getColor(soil, bed.getLevel(), bed.getBlockPos(), face.getTintIndex()) : -1;
        return new SoilTexture(sprite, color);
    }

    private record SoilTexture(TextureAtlasSprite sprite, int color) {
        void draw(PoseStack pose, VertexConsumer quad, int light, int overlay,
            float left, float bottom, float right, float top, float textureHeight) {
            var matrix = pose.last();
            float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV(textureHeight);
            quad.addVertex(matrix, left, bottom, 0).setColor(color).setUv(u0, v1).setOverlay(overlay).setLight(light).setNormal(matrix, 0, 0, 1);
            quad.addVertex(matrix, right, bottom, 0).setColor(color).setUv(u1, v1).setOverlay(overlay).setLight(light).setNormal(matrix, 0, 0, 1);
            quad.addVertex(matrix, right, top, 0).setColor(color).setUv(u1, v0).setOverlay(overlay).setLight(light).setNormal(matrix, 0, 0, 1);
            quad.addVertex(matrix, left, top, 0).setColor(color).setUv(u0, v0).setOverlay(overlay).setLight(light).setNormal(matrix, 0, 0, 1);
        }
    }

    @Override
    public AABB getRenderBoundingBox(DefinedMachineEntity machine) {
        return new AABB(machine.getBlockPos()).expandTowards(0, SOIL_WIDTH, 0);
    }
}
