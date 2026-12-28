package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.math.BigDecimal;
import java.math.MathContext;
import net.minecraft.ChatFormatting;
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

/** Jade requests exact amounts only for the tap being inspected. */
@WailaPlugin
public final class TreeTapJadePlugin implements IWailaPlugin {
    @Override public void register(IWailaCommonRegistration registration) {
        registration.registerBlockDataProvider(Provider.INSTANCE, TreeTapEntity.class);
    }

    @Override public void registerClient(IWailaClientRegistration registration) {
        registration.registerBlockComponent(Provider.INSTANCE, TreeTapBlock.class);
    }

    private enum Provider implements IBlockComponentProvider, IServerDataProvider<BlockAccessor> {
        INSTANCE;

        private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(IndustrialOverkill.MOD_ID, "tree_tap");
        private static final MathContext RATE_PRECISION = new MathContext(3);

        @Override public ResourceLocation getUid() { return ID; }

        @Override public void appendServerData(CompoundTag data, BlockAccessor accessor) {
            if (!(accessor.getLevel() instanceof ServerLevel level)
                    || !(accessor.getBlockEntity() instanceof TreeTapEntity tap)) return;
            var readings = tap.readings(level);
            var sap = new CompoundTag();
            sap.putInt("buffer", readings.buffer());
            sap.putInt("remaining", readings.remaining());
            sap.putDouble("rate", readings.productionRate());
            data.put(ID.toString(), sap);
        }

        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            var sap = accessor.getServerData().getCompound(ID.toString());
            if (!sap.contains("buffer") || !sap.contains("remaining")) return;
            tooltip.add(Component.translatable("io.jade.tree_tap.buffer", sap.getInt("buffer"), TreeTapEntity.CAPACITY));
            if (sap.contains("rate")) {
                var rate = BigDecimal.valueOf(sap.getDouble("rate")).round(RATE_PRECISION).stripTrailingZeros();
                tooltip.add(Component.translatable("io.jade.tree_tap.rate", rate.toPlainString()));
            }
            int remaining = sap.getInt("remaining");
            if (remaining < 0) {
                tooltip.add(Component.translatable("io.jade.tree_tap.unavailable").withStyle(ChatFormatting.GRAY));
            } else {
                var line = Component.translatable("io.jade.tree_tap.remaining", remaining);
                tooltip.add(remaining == 0 ? line.withStyle(ChatFormatting.RED) : line);
            }
        }
    }
}
