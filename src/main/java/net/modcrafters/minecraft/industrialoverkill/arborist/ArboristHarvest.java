package net.modcrafters.minecraft.industrialoverkill.arborist;

import zone.moddev.mc.lib.machine.feature.ToolSlot;

import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import zone.moddev.mc.lib.machine.neoforge.FluidContainers;
import zone.moddev.mc.lib.machine.feature.ProcessorMachine;
import zone.moddev.mc.lib.machine.inventory.ItemGroup;
import zone.moddev.mc.lib.machine.inventory.MachineInventory;
import zone.moddev.mc.lib.machine.inventory.MachineTx;

final class ArboristHarvest {
    private static final GameProfile PROFILE = new GameProfile(UUID.fromString("8aaa4289-b909-44ce-952c-615307d65865"), "[Arborist Rig]");

    enum HiveProduct {
        BOTTLE(3, new ItemStack(Items.HONEY_BOTTLE)), COMB(1, new ItemStack(Items.HONEYCOMB, 3));

        final int slot;
        final ItemStack drop;
        HiveProduct(int slot, ItemStack drop) { this.slot = slot; this.drop = drop; }

        boolean available(MachineInventory inventory) {
            var tools = inventory.items("tools");
            var tool = tools.peek(slot);
            return tools.free(slot) > 0 && (this == BOTTLE ? tool.is(Items.GLASS_BOTTLE) : tool.canPerformAction(ItemAbilities.SHEARS_HARVEST))
                && inventory.items("output").fits(List.of(drop));
        }
    }

    static boolean harvestHive(ServerLevel level, ProcessorMachine host, BlockPos pos, HiveProduct product) {
        var state = level.getBlockState(pos);
        var inventory = host.resources();
        var player = FakePlayerFactory.get(level, PROFILE);
        if (!TreeVisit.readyHive(level, pos, state) || !product.available(inventory) || level.captureBlockSnapshots
            || level.restoringBlockSnapshots || !level.getWorldBorder().isWithinBounds(pos)
            || !player.mayBuild() || !level.mayInteract(player, pos)) return false;
        var tools = inventory.items("tools");
        var tool = tools.peek(product.slot);
        var hand = player.getMainHandItem();
        var before = player.position();
        try {
            player.setPos(Vec3.atCenterOf(host.position()));
            player.setItemInHand(InteractionHand.MAIN_HAND, tool.copy());
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            var event = CommonHooks.onRightClickBlock(player, InteractionHand.MAIN_HAND, pos, hit);
            if (event.isCanceled() || event.getUseBlock().isFalse() || host.removed() || level.getBlockState(pos) != state
                || !TreeVisit.readyHive(level, pos, state) || !ItemStack.matches(tool, tools.peek(product.slot))) return false;
            try (var tx = inventory.begin()) {
                if (inventory.items("output").insert(product.drop, tx) != product.drop.getCount() || !pay(inventory, tx)) return false;
                boolean used = product == HiveProduct.BOTTLE ? tools.extract(product.slot, 1, tx) == 1 : wear(level, tools, product.slot, tool, tx);
                if (!used || !level.setBlock(pos, state.setValue(BeehiveBlock.HONEY_LEVEL, 0), Block.UPDATE_ALL)) return false;
                tx.commit();
            }
            boolean bottle = product == HiveProduct.BOTTLE;
            level.playSound(null, pos, bottle ? SoundEvents.BOTTLE_FILL : SoundEvents.BEEHIVE_SHEAR, SoundSource.BLOCKS, 1, 1);
            level.gameEvent(player, bottle ? GameEvent.FLUID_PICKUP : GameEvent.SHEAR, pos);
            return true;
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, hand);
            player.setPos(before);
        }
    }

    static boolean tap(ServerLevel level, ProcessorMachine host, BlockPos pos, TreeProducts.Sap rule) {
        var player = FakePlayerFactory.get(level, PROFILE);
        if (!player.mayBuild() || !level.mayInteract(player, pos)) return false;
        var inventory = host.resources();
        try (var tx = inventory.begin()) {
            if (!FluidContainers.stage(inventory, tx, inventory.items("tools"), 2, "output", "sap", rule.fluid(),
                stack -> stack.is(Items.BUCKET))
                || !pay(inventory, tx)) return false;
            tx.commit();
        }
        level.gameEvent(player, GameEvent.FLUID_PICKUP, pos);
        return true;
    }

    static boolean pick(ServerLevel level, ProcessorMachine host, BlockPos pos, BlockState state, BlockState after, ItemStack drop) {
        return harvest(level, host, pos, state, after, host.resources().items("tools"), 1, drop, null, -1);
    }

    static boolean cut(ServerLevel level, ProcessorMachine host, BlockPos pos, @Nullable BlockPos stump, BlockState state,
        OrchardTree tree, boolean replant, int seeds) {
        if (!tree.trunk(state) && !tree.canopy(state)) return false;
        var inventory = host.resources();
        boolean leaves = tree.canopy(state);
        var tools = inventory.items("tools");
        ItemGroup seedSource = null;
        int seedSlot = -1;
        int available = 0;
        if (replant) {
            for (var group : List.of(inventory.items("saplings"), inventory.items("seed_reserve"), inventory.items("output"))) {
                for (int i = 0; i < group.size(); i++) {
                    if (!group.peek(i).is(tree.sapling().asItem()) || group.free(i) == 0) continue;
                    if (seedSource == null) { seedSource = group; seedSlot = i; }
                    available += group.free(i);
                }
                if (available >= seeds) break;
            }
        }
        int slot = 0;
        if (leaves) {
            // Natural leaf loot first, so shears cannot consume the whole crown before a sapling drops.
            slot = tools.free(1) > 0 && (!replant || available >= seeds) ? 1 : -1;
        }
        var replacement = Blocks.AIR.defaultBlockState();
        boolean plant = stump != null && seedSource != null && tree.plantingSite(level, pos, stump)
            && tree.sapling().defaultBlockState().canSurvive(level, pos);
        if (plant) replacement = tree.sapling().defaultBlockState();
        return harvest(level, host, pos, state, replacement, tools, slot, null, plant ? seedSource : null, seedSlot);
    }

    private static boolean harvest(ServerLevel level, ProcessorMachine host, BlockPos pos, BlockState state, BlockState after,
        ItemGroup tools, int slot, ItemStack fixedDrop, ItemGroup seedSource, int seedSlot) {
        if (level.captureBlockSnapshots || level.restoringBlockSnapshots || !level.getWorldBorder().isWithinBounds(pos)) return false;
        var player = FakePlayerFactory.get(level, PROFILE);
        if (!player.mayBuild() || !level.mayInteract(player, pos)) return false;
        var tool = slot < 0 ? ItemStack.EMPTY : tools.peek(slot).copy();
        var hand = player.getMainHandItem();
        var before = player.position();
        var inventory = host.resources();
        try {
            player.setPos(Vec3.atCenterOf(host.position()));
            player.setItemInHand(InteractionHand.MAIN_HAND, tool.copy());
            if (CommonHooks.fireBlockBreak(level, player.gameMode.getGameModeForPlayer(), player, pos, state).isCanceled()
                || host.removed() || level.getBlockState(pos) != state) return false;
            var drops = fixedDrop == null ? Block.getDrops(state, level, pos, null, player, tool) : List.of(fixedDrop);
            try (var tx = inventory.begin()) {
                if (seedSource != null && (!seedSource.peek(seedSlot).is(after.getBlock().asItem())
                    || seedSource.extract(seedSlot, 1, tx) != 1)) return false;
                for (var drop : drops) {
                    if (storeDrop(inventory, drop, tx) != drop.getCount()) return false;
                }
                if (slot >= 0 && (!ItemStack.matches(tools.peek(slot), tool) || !wear(level, tools, slot, tool, tx))) return false;
                if (!pay(inventory, tx) || !level.setBlock(pos, after, Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS)) return false;
                tx.commit();
            }
            level.levelEvent(2001, pos, Block.getId(state));
            level.gameEvent(player, after.isAir() ? GameEvent.BLOCK_DESTROY : GameEvent.BLOCK_CHANGE, pos);
            collectDrops(level, inventory, pos);
            return true;
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, hand);
            player.setPos(before);
        }
    }

    private static void collectDrops(ServerLevel level, MachineInventory inventory, BlockPos pos) {
        // Losing support (e.g. cocoa on a jungle log) spawns separate item entities during the block update.
        var area = new AABB(pos).inflate(1);
        for (var entity : level.getEntitiesOfClass(ItemEntity.class, area,
            item -> item.isAlive() && item.getTarget() == null && area.contains(item.position()))) {
            var stack = entity.getItem();
            try (var tx = inventory.begin()) {
                int accepted = storeDrop(inventory, stack, tx);
                if (accepted == 0) continue;
                tx.commit();
                if (accepted == stack.getCount()) entity.discard();
                else entity.setItem(stack.copyWithCount(stack.getCount() - accepted));
            }
        }
    }

    private static int storeDrop(MachineInventory inventory, ItemStack stack, MachineTx tx) {
        int stored = TreeProducts.isSapling(stack) ? inventory.items("saplings").insert(stack, tx) : 0;
        if (stored < stack.getCount())
            stored += inventory.items("output").insert(stack.copyWithCount(stack.getCount() - stored), tx);
        return stored;
    }

    static void releaseLegacySeed(MachineInventory inventory) {
        var reserve = inventory.items("seed_reserve");
        var seed = reserve.peek(0);
        if (seed.isEmpty()) return;
        try (var tx = inventory.begin()) {
            int stored = storeDrop(inventory, seed, tx);
            if (stored > 0 && reserve.extract(0, stored, tx) == stored) tx.commit();
        }
    }

    private static boolean wear(ServerLevel level, ItemGroup tools, int slot, ItemStack tool, MachineTx tx) {
        var socket = new ToolSlot("tools", slot, () -> true, stack -> stack.is(tool.getItem()));
        return socket.stage(tools, worn -> {
            worn.hurtAndBreak(1, level, null, item -> {});
            return worn;
        }, tx);
    }

    private static boolean pay(MachineInventory inventory, MachineTx tx) {
        return inventory.energy("energy").consume(ArboristProcessor.ACTION_FE, tx) == ArboristProcessor.ACTION_FE;
    }
}
