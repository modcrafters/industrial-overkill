package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.Map;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

final class EnergyPipeItem extends BlockItem {
    EnergyPipeItem(Block pipe, Properties properties) { super(pipe, properties); }

    // The ordinary logistics pipe remains the default item for this block.
    @Override public void registerBlocks(Map<Block, Item> map, Item item) {}
    @Override public String getDescriptionId() { return "item.industrial_overkill.basic_energy_pipe"; }

    @Override
    protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
        if (!super.placeBlock(context, state)) return false;
        var level = context.getLevel();
        if (!level.isClientSide && level.getBlockEntity(context.getClickedPos()) instanceof CollarEntity collar)
            collar.upgrade(EnergyTier.BASIC);
        return true;
    }
}
