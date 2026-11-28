package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.List;
import java.util.UUID;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.modcrafters.minecraft.industrialoverkill.waste.HarvestContainers;
import zone.moddev.mc.lib.machine.feature.ProcessorMachine;
import zone.moddev.mc.lib.machine.inventory.ItemGroup;
import zone.moddev.mc.lib.machine.inventory.MachineInventory;
import zone.moddev.mc.lib.machine.inventory.MachineTx;

final class ArboristHarvest {
    private static final GameProfile PROFILE = new GameProfile(UUID.fromString("8aaa4289-b909-44ce-952c-615307d65865"), "[Arborist Rig]");

    static boolean tap(ServerLevel level, ProcessorMachine host, BlockPos pos, TreeProducts.Sap rule) {
        var player = FakePlayerFactory.get(level, PROFILE);
        if (!player.mayBuild() || !level.mayInteract(player, pos)) return false;
        var inventory = host.resources();
        try (var tx = inventory.begin()) {
            if (!HarvestContainers.store(inventory, tx, inventory.items("collecting_tools"), 0, "sap", rule.fluid())
                || !pay(inventory, tx)) return false;
            tx.commit();
        }
        level.gameEvent(player, GameEvent.FLUID_PICKUP, pos);
        return true;
    }

    static boolean pick(ServerLevel level, ProcessorMachine host, BlockPos pos, BlockState state, BlockState after, ItemStack drop) {
        return harvest(level, host, pos, state, after, host.resources().items("collecting_tools"), 1, drop, null, 0, false);
    }

    static boolean cut(ServerLevel level, ProcessorMachine host, BlockPos pos, BlockPos stump, BlockState state,
        OrchardTree tree, boolean replant, int seeds) {
        if (!tree.trunk(state) && !tree.canopy(state)) return false;
        var inventory = host.resources();
        var tools = inventory.items("cutting_tools");
        var seed = inventory.items("seed_reserve").peek(0);
        boolean hasSeed = seed.is(tree.sapling().asItem());
        int slot = 0;
        if (tree.canopy(state)) {
            // Natural leaf loot first, so shears cannot consume the whole crown before a sapling drops.
            slot = tools.free(1) > 0 && (!replant || hasSeed && seed.getCount() >= seeds) ? 1 : -1;
        }
        var replacement = Blocks.AIR.defaultBlockState();
        boolean plant = replant && hasSeed && tree.plantingSite(level, pos, stump) && tree.sapling().defaultBlockState().canSurvive(level, pos);
        if (plant) replacement = tree.sapling().defaultBlockState();
        return harvest(level, host, pos, state, replacement, tools, slot, null, replant ? tree : null, seeds, plant);
    }

    private static boolean harvest(ServerLevel level, ProcessorMachine host, BlockPos pos, BlockState state, BlockState after,
        ItemGroup tools, int slot, ItemStack fixedDrop, OrchardTree reserveFor, int seeds, boolean plant) {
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
            var reserve = inventory.items("seed_reserve");
            var output = inventory.items("output");
            try (var tx = inventory.begin()) {
                for (var drop : drops) {
                    var remainder = drop.copy();
                    int needed = seeds - reserve.peek(0).getCount();
                    if (reserveFor != null && needed > 0 && remainder.is(reserveFor.sapling().asItem()))
                        remainder.shrink(reserve.insert(0, remainder.copyWithCount(Math.min(needed, remainder.getCount())), tx));
                    if (!remainder.isEmpty() && output.insert(remainder, tx) != remainder.getCount()) return false;
                }
                if (plant && reserve.extract(0, 1, tx) != 1) return false;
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
        var output = inventory.items("output");
        for (var entity : level.getEntitiesOfClass(ItemEntity.class, area,
            item -> item.isAlive() && item.getTarget() == null && area.contains(item.position()))) {
            var stack = entity.getItem();
            try (var tx = inventory.begin()) {
                int accepted = output.insert(stack, tx);
                if (accepted == 0) continue;
                tx.commit();
                if (accepted == stack.getCount()) entity.discard();
                else entity.setItem(stack.copyWithCount(stack.getCount() - accepted));
            }
        }
    }

    static void releaseSeed(MachineInventory inventory) {
        var reserve = inventory.items("seed_reserve");
        var seed = reserve.peek(0);
        if (seed.isEmpty()) return;
        try (var tx = inventory.begin()) {
            if (inventory.items("output").insert(seed, tx) == seed.getCount()
                && reserve.extract(0, seed.getCount(), tx) == seed.getCount()) tx.commit();
        }
    }

    private static boolean wear(ServerLevel level, ItemGroup tools, int slot, ItemStack tool, MachineTx tx) {
        if (tool.isEmpty() || tools.extract(slot, 1, tx) != 1) return false;
        var worn = tool.copy();
        worn.hurtAndBreak(1, level, null, item -> {});
        return worn.isEmpty() || tools.insert(slot, worn, tx) == 1;
    }

    private static boolean pay(MachineInventory inventory, MachineTx tx) {
        return inventory.energy("energy").consume(ArboristProcessor.ACTION_FE, tx) == ArboristProcessor.ACTION_FE;
    }
}
