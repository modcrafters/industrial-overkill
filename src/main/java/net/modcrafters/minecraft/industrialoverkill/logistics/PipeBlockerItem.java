package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;

final class PipeBlockerItem extends Item {
    PipeBlockerItem(Properties properties) { super(properties); }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("item.industrial_overkill.pipe_blocker.help"));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof LogisticsPipeBlock pipe)) return InteractionResult.PASS;
        var player = context.getPlayer();
        if (player == null || player.isSpectator() || !player.mayBuild()) return InteractionResult.FAIL;
        var side = LogisticsPipeBlock.hitSide(pos, context.getClickLocation(), context.getClickedFace());
        if (LogisticsPipeBlock.connection(state, side) == LogisticsPipeBlock.Connection.BLOCKED)
            return InteractionResult.FAIL;
        if (level instanceof ServerLevel server) {
            if (!pipe.setBlocked(server, pos, side, true)) return InteractionResult.FAIL;
            if (!player.isCreative()) context.getItemInHand().shrink(1);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
