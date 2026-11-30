package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

final class WirelessItem extends BlockItem {
    WirelessItem(Block block, Properties properties) { super(block, properties); }

    AntennaBlock antenna() { return (AntennaBlock) getBlock(); }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, lines, flag);
        var tier = antenna().tier;
        if (antenna() instanceof AntennaBlock.Emitter)
            lines.add(Component.translatable("wireless.range", tier.range));
        lines.add(Component.translatable("wireless.rate", tier.rate));
        lines.add(Component.translatable("wireless.channel", Component.translatable("color.minecraft." + WirelessPower.channel(stack).getName())));
        lines.add(Component.translatable("wireless.tune_hint"));
    }
}
