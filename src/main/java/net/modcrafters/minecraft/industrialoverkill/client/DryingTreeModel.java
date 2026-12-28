package net.modcrafters.minecraft.industrialoverkill.client;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.arborist.SapReserves;
import net.modcrafters.minecraft.industrialoverkill.arborist.SapStage;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class DryingTreeModel extends BakedModelWrapper<BakedModel> {
    private record Finish(ResourceLocation bark, int leafColor) {}
    private static final ModelProperty<Finish> FINISH = new ModelProperty<>();
    private static final ChunkRenderTypeSet BARK_LAYER = ChunkRenderTypeSet.of(RenderType.cutoutMipped());
    private static final ResourceLocation FADED = ResourceLocation.parse("industrial_overkill:block/bark_faded");
    private static final ResourceLocation CRACKED = ResourceLocation.parse("industrial_overkill:block/bark_cracked");
    private static final ResourceLocation DRY = ResourceLocation.parse("industrial_overkill:block/bark_dry");

    private DryingTreeModel(BakedModel model) { super(model); }

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> SapReserves.visualsChanged = chunk -> DryingTrees.changed(chunk.getPos()));
    }

    @SubscribeEvent public static void install(ModelEvent.ModifyBakingResult event) {
        var wrappers = new IdentityHashMap<BakedModel, DryingTreeModel>();
        event.getModels().replaceAll((key, model) -> {
            if (key.variant().equals(ModelResourceLocation.INVENTORY_VARIANT)) return model;
            var block = BuiltInRegistries.BLOCK.get(key.id());
            if (block instanceof LeavesBlock || block instanceof RotatedPillarBlock || block == Blocks.MANGROVE_ROOTS)
                return wrappers.computeIfAbsent(model, DryingTreeModel::new);
            return model;
        });
    }

    @Override public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
        var base = super.getModelData(level, pos, state, data);
        var stage = DryingTrees.stage(pos, state);
        if (stage == SapStage.HEALTHY) return base;
        Finish finish;
        if (state.getBlock() instanceof LeavesBlock) {
            int biome = Minecraft.getInstance().getBlockColors().getColor(state, level, pos, 0);
            // Stable clusters of gold and russet, with the local biome still showing through early on.
            int patch = (int)(state.getSeed(pos) & 3);
            int color = switch (stage) {
                case FADING -> FastColor.ARGB32.lerp(.22f + patch * .19f, biome, 0xffffce46);
                case LOW -> FastColor.ARGB32.lerp(.69f + patch * .09f, biome, patch < 2 ? 0xffda792c : 0xffa45122);
                case DRY -> FastColor.ARGB32.lerp(patch / 3f, 0xff78452c, 0xffb38654);
                default -> biome;
            };
            finish = new Finish(null, FastColor.ABGR32.fromArgb32(color | 0xff000000));
        } else {
            var bark = stage == SapStage.DRY ? DRY : stage == SapStage.LOW ? CRACKED : FADED;
            finish = new Finish(bark, 0);
        }
        return base.derive().with(FINISH, finish).build();
    }

    @Override public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
        var finish = data.get(FINISH);
        return finish != null && finish.bark() != null ? BARK_LAYER : super.getRenderTypes(state, random, data);
    }

    @Override public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random,
            ModelData data, RenderType type) {
        var finish = data.get(FINISH);
        if (finish == null) return super.getQuads(state, side, random, data, type);
        // The original opaque bark and the transparent cracks share the same cutout pass.
        var original = super.getQuads(state, side, random, data, finish.bark() == null ? type : null);
        if (original.isEmpty()) return original;
        var result = new ArrayList<BakedQuad>(original.size() * 2);
        for (var quad : original) {
            var vertices = quad.getVertices().clone();
            var sprite = quad.getSprite();
            var normal = quad.getDirection();
            if (finish.bark() != null) {
                result.add(quad);
                if (!normal.getAxis().isHorizontal()) continue;
                sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(finish.bark());
                for (int i = 0; i < vertices.length; i += IQuadTransformer.STRIDE) {
                    int axis = i + IQuadTransformer.POSITION + normal.getAxis().ordinal();
                    vertices[axis] = Float.floatToRawIntBits(Float.intBitsToFloat(vertices[axis])
                        + normal.getAxisDirection().getStep() * .0007f);
                    int uv = i + IQuadTransformer.UV0;
                    float u = quad.getSprite().getUOffset(Float.intBitsToFloat(vertices[uv]));
                    float v = quad.getSprite().getVOffset(Float.intBitsToFloat(vertices[uv + 1]));
                    vertices[uv] = Float.floatToRawIntBits(sprite.getU(u));
                    vertices[uv + 1] = Float.floatToRawIntBits(sprite.getV(v));
                }
            } else {
                for (int i = 0; i < vertices.length; i += IQuadTransformer.STRIDE)
                    vertices[i + IQuadTransformer.COLOR] = finish.leafColor();
            }
            result.add(new BakedQuad(vertices, -1, normal, sprite, quad.isShade(), quad.hasAmbientOcclusion()));
        }
        return result;
    }
}
