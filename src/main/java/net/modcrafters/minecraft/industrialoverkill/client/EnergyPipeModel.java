package net.modcrafters.minecraft.industrialoverkill.client;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.modcrafters.minecraft.industrialoverkill.logistics.CollarEntity;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Reuse the multipart model's exact arm rotations and window UVs. Only the trim is emissive. */
final class EnergyPipeModel extends BakedModelWrapper<BakedModel> {
    private static final ResourceLocation PIPE = ResourceLocation.parse("industrial_overkill:block/logistics_pipe");
    private static final ResourceLocation EDGES = ResourceLocation.parse("industrial_overkill:block/pipe_energy_edges");
    private final Map<BakedQuad, BakedQuad> cold = new ConcurrentHashMap<>();
    private final Map<BakedQuad, BakedQuad> hot = new ConcurrentHashMap<>();

    private EnergyPipeModel(BakedModel model) { super(model); }

    static void install(ModelEvent.ModifyBakingResult event) {
        var id = ResourceLocation.parse("industrial_overkill:logistics_pipe");
        var wrappers = new IdentityHashMap<BakedModel, EnergyPipeModel>();
        event.getModels().replaceAll((key, model) -> key.id().equals(id)
            && !key.variant().equals(ModelResourceLocation.INVENTORY_VARIANT)
            ? wrappers.computeIfAbsent(model, EnergyPipeModel::new) : model);
    }

    @Override public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
        var base = super.getModelData(level, pos, state, data);
        var lit = data.get(CollarEntity.ENERGY_LIT);
        return lit == null ? base : base.derive().with(CollarEntity.ENERGY_LIT, lit).build();
    }

    @Override public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random,
        ModelData data, RenderType type) {
        var original = super.getQuads(state, side, random, data, type);
        var lit = data.get(CollarEntity.ENERGY_LIT);
        if (side != null || lit == null || original.isEmpty()) return original;
        var result = new ArrayList<>(original);
        var cache = lit ? hot : cold;
        for (var quad : original) {
            if (quad.getSprite().contents().name().equals(PIPE))
                result.add(cache.computeIfAbsent(quad, q -> overlay(q, lit)));
        }
        return result;
    }

    private static BakedQuad overlay(BakedQuad quad, boolean lit) {
        var texture = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(EDGES);
        var vertices = quad.getVertices().clone();
        var normal = quad.getDirection();
        for (int i = 0; i < vertices.length; i += IQuadTransformer.STRIDE) {
            int xyz = i + IQuadTransformer.POSITION;
            int axis = normal.getAxis().ordinal();
            vertices[xyz + axis] = Float.floatToRawIntBits(Float.intBitsToFloat(vertices[xyz + axis])
                + normal.getAxisDirection().getStep() * .0005f);
            int uv = i + IQuadTransformer.UV0;
            float u = quad.getSprite().getUOffset(Float.intBitsToFloat(vertices[uv]));
            float v = quad.getSprite().getVOffset(Float.intBitsToFloat(vertices[uv + 1]));
            vertices[uv] = Float.floatToRawIntBits(texture.getU(u));
            vertices[uv + 1] = Float.floatToRawIntBits(texture.getV(v));
            vertices[i + IQuadTransformer.COLOR] = lit ? -1 : 0xff989898;
            if (lit) vertices[i + IQuadTransformer.UV2] = LightTexture.FULL_BRIGHT;
        }
        return new BakedQuad(vertices, -1, normal, texture, !lit, !lit);
    }
}
