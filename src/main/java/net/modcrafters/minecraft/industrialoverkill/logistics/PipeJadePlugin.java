package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.gui.runtime.MachineJadePlugin;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.IServerDataProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;
import snownee.jade.api.config.IPluginConfig;

/** Discovered by Jade only. Ordinary pipe classes have no Jade dependency. */
@WailaPlugin
public final class PipeJadePlugin implements IWailaPlugin {
    @Override public void register(IWailaCommonRegistration registration) {
        registration.registerBlockDataProvider(Provider.INSTANCE, CollarEntity.class);
    }

    @Override public void registerClient(IWailaClientRegistration registration) {
        registration.registerBlockComponent(Provider.INSTANCE, LogisticsPipeBlock.class);
    }

    private enum Provider implements IBlockComponentProvider, IServerDataProvider<BlockAccessor> {
        INSTANCE;

        private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(IndustrialOverkill.MOD_ID, "pipe");

        @Override public ResourceLocation getUid() { return ID; }

        @Override public void appendServerData(CompoundTag data, BlockAccessor accessor) {
            if (!(accessor.getLevel() instanceof ServerLevel level)
                || !(accessor.getBlockEntity() instanceof CollarEntity collar)) return;
            var traffic = PipeNetwork.in(level).traffic(collar.getBlockPos());
            var node = new CompoundTag();
            node.putInt("moving", traffic.moving());
            node.putInt("other", traffic.otherFields());
            node.putLong("items", traffic.stuckItems());
            node.putLong("fluid", traffic.stuckFluid());
            for (var side : Direction.values()) {
                if (collar.priority(side) != 0) node.putInt(side.getSerializedName(), collar.priority(side));
            }
            MachineJadePlugin.writeStats(collar, level, node);
            data.put(ID.toString(), node);
        }

        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            var hit = accessor.getHitResult();
            var side = LogisticsPipeBlock.hitSide(accessor.getPosition(), hit.getLocation(), hit.getDirection());
            var connection = LogisticsPipeBlock.connection(accessor.getBlockState(), side);
            var node = accessor.getServerData().getCompound(ID.toString());
            var face = Component.translatable("wireless.face." + side.getSerializedName());
            var state = Component.translatable("io.jade.pipe." + connection.getSerializedName());
            tooltip.add(Component.translatable("io.collar.face", face, state));
            if (connection.endpoint() && !node.isEmpty())
                tooltip.add(Component.translatable("io.jade.pipe.priority", node.getInt(side.getSerializedName())));
            if (accessor.getBlockEntity() instanceof CollarEntity collar && collar.tier() != EnergyTier.NONE)
                tooltip.add(Component.translatable(collar.powered() ? "io.jade.pipe.powered" : "io.jade.pipe.idle", collar.tier().rate));
            if (node.getInt("moving") > 0)
                tooltip.add(Component.translatable("io.jade.pipe.moving", node.getInt("moving")));
            long items = node.getLong("items"), fluid = node.getLong("fluid");
            if (items > 0) tooltip.add(Component.translatable("io.jade.pipe.items", items));
            if (fluid > 0) tooltip.add(Component.translatable("io.jade.pipe.fluid", fluid));
            int other = node.getInt("other");
            if (other > 0) tooltip.add(Component.translatable("io.jade.pipe.other", other));
            if (accessor.showDetails() && (items > 0 || fluid > 0 || other > 0)) tooltip.add(Component.translatable("io.pipe.recover"));
            if (accessor.showDetails() && connection == LogisticsPipeBlock.Connection.BLOCKED)
                tooltip.add(Component.translatable("io.collar.blocked"));
            MachineJadePlugin.appendStats(tooltip, accessor, node);
        }
    }
}
