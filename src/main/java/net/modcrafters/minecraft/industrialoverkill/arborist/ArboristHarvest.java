package net.modcrafters.minecraft.industrialoverkill.arborist;

import zone.moddev.mc.lib.machine.neoforge.MachineActor;
import zone.moddev.mc.lib.machine.feature.ToolSlot;

import java.util.List;
import java.util.UUID;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmFluids;
import zone.moddev.mc.lib.machine.ingredient.FluidAmount;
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
        if (!TreeVisit.readyHive(level, pos, state) || !product.available(inventory)) return false;
        var tools = inventory.items("tools");
        var tool = tools.peek(product.slot);
        try (var actor = new MachineActor(level, PROFILE, host.position(), tool.copy())) {
            var player = actor.player();
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            if (!actor.allowBlockUse(hit) || host.removed() || level.getBlockState(pos) != state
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
        }
    }

    private static FluidAmount bucketOfSap() {
        return new FluidAmount(FarmFluids.BIRCH_SAP.source.get().builtInRegistryHolder(),
            DataComponentPatch.EMPTY, TreeTapEntity.CAPACITY);
    }

    private static boolean canReceiveSap(MachineInventory inventory, int bucketsNeeded, int amount) {
        var tools = inventory.items("tools");
        return inventory.fluids("sap").fits(List.of(bucketOfSap().withAmount(amount)))
            || amount == TreeTapEntity.CAPACITY && tools.peek(2).is(Items.BUCKET) && tools.free(2) > bucketsNeeded
                && inventory.items("output").fits(List.of(new ItemStack(FarmFluids.BIRCH_SAP.bucket.get())));
    }

    static boolean canSendBucket(MachineInventory inventory, int amount) {
        var tools = inventory.items("tools");
        return amount > 0 && tools.free(2) > 0 && tools.peek(2).is(Items.BUCKET) && canReceiveSap(inventory, 1, amount);
    }

    static boolean sendBucket(MachineInventory inventory, int amount) {
        var tools = inventory.items("tools");
        var bucket = tools.peek(2);
        if (!canSendBucket(inventory, amount)) return false;
        try (var tx = inventory.begin()) {
            if (tools.extract(2, 1, tx) != 1 || inventory.items("beak").insert(bucket.copyWithCount(1), tx) != 1)
                return false;
            tx.commit();
            return true;
        }
    }

    static int collectTap(ServerLevel level, ProcessorMachine host, BlockPos pos) {
        var player = FakePlayerFactory.get(level, PROFILE);
        if (!MachineActor.mayInteract(level, player, pos) || host.removed()
                || !(level.getBlockEntity(pos) instanceof TreeTapEntity tap) || !tap.ready(level)) return 0;
        int amount = tap.amount();
        var inventory = host.resources();
        var beak = inventory.items("beak");
        if (!beak.peek(0).is(Items.BUCKET) || !canReceiveSap(inventory, 0, amount)) return 0;
        try (var tx = inventory.begin()) {
            // A partial final load travels in the reusable bucket, never as a full bucket item.
            if (amount == TreeTapEntity.CAPACITY && (beak.extract(0, 1, tx) != 1
                    || beak.insert(new ItemStack(FarmFluids.BIRCH_SAP.bucket.get()), tx) != 1)) return 0;
            if (!pay(inventory, tx)) return 0;
            tap.empty(level);
            tx.commit();
        }
        level.gameEvent(player, GameEvent.FLUID_PICKUP, pos);
        return amount;
    }

    /** A cancelled trip brings its empty bucket home. A blocked delivery stays in the beak. */
    static boolean unloadBucket(MachineInventory inventory, int partial) {
        var beak = inventory.items("beak");
        var cargo = beak.peek(0);
        var tools = inventory.items("tools");
        var output = inventory.items("output");
        int amount = cargo.is(FarmFluids.BIRCH_SAP.bucket.get()) ? TreeTapEntity.CAPACITY : partial;
        if (amount > 0 && !canReceiveSap(inventory, 0, amount)) return false;
        try (var tx = inventory.begin()) {
            if (beak.extract(0, 1, tx) != 1) return false;
            if (amount > 0) {
                if (amount == TreeTapEntity.CAPACITY && tools.free(2) > 0 && tools.peek(2).is(Items.BUCKET)
                        && output.insert(cargo, tx) == 1) {
                    tx.commit();
                    return true;
                }
                if (inventory.fluids("sap").insert(bucketOfSap().withAmount(amount), tx) != amount) return false;
                if (amount == TreeTapEntity.CAPACITY) cargo = new ItemStack(Items.BUCKET);
            }
            if (tools.insert(2, cargo, tx) != 1 && output.insert(cargo, tx) != 1) return false;
            tx.commit();
            return true;
        }
    }

    static boolean tap(ServerLevel level, ProcessorMachine host, BlockPos pos, BlockPos stump, TreeProducts.Sap rule) {
        var player = FakePlayerFactory.get(level, PROFILE);
        if (!MachineActor.mayInteract(level, player, pos)) return false;
        int amount = Math.min(rule.fluid().amount(), SapReserves.remaining(level, stump));
        if (amount <= 0 || SapReserves.placedLog(level, pos)) return false;
        var inventory = host.resources();
        try (var tx = inventory.begin()) {
            if (!FluidContainers.stage(inventory, tx, inventory.items("tools"), 2, "output", "sap", rule.fluid().withAmount(amount),
                stack -> stack.is(Items.BUCKET))
                || !pay(inventory, tx) || !SapReserves.draw(level, stump, amount)) return false;
            tx.commit();
        }
        level.gameEvent(player, GameEvent.FLUID_PICKUP, pos);
        return true;
    }

    static boolean installTap(ServerLevel level, ProcessorMachine host, BlockPos pos, Direction face) {
        var inventory = host.resources();
        var tools = inventory.items("tools");
        var tool = tools.peek(5).copyWithCount(1);
        if (!tool.is(TreeTapBlock.BLOCK.get().asItem()) || !level.isEmptyBlock(pos)) return false;
        var log = pos.relative(face.getOpposite());
        var hit = new BlockHitResult(Vec3.atCenterOf(log).relative(face, .5), face, log, false);
        try (var actor = new MachineActor(level, PROFILE, host.position(), tool)) {
            if (!actor.mayInteract(pos) || !actor.allowBlockUse(hit) || host.removed() || !level.isEmptyBlock(pos)
                    || !tools.peek(5).is(tool.getItem())) return false;
            try (var tx = inventory.begin()) {
                if (tools.extract(5, 1, tx) != 1 || !pay(inventory, tx)) return false;
                if (!tool.useOn(new UseOnContext(actor.player(), InteractionHand.MAIN_HAND, hit)).consumesAction()
                        || !level.getBlockState(pos).is(TreeTapBlock.BLOCK.get())) return false;
                tx.commit();
            }
        }
        return true;
    }

    static boolean recoverTap(ServerLevel level, ProcessorMachine host, BlockPos pos) {
        var inventory = host.resources();
        var state = level.getBlockState(pos);
        if (!state.is(TreeTapBlock.BLOCK.get())) return false;
        try (var actor = new MachineActor(level, PROFILE, host.position(), ItemStack.EMPTY)) {
            if (!actor.allowBreak(pos, state) || host.removed()
                    || !(level.getBlockEntity(pos) instanceof TreeTapEntity tap) || tap.amount() != 0) return false;
            var item = new ItemStack(TreeTapBlock.BLOCK.get());
            try (var tx = inventory.begin()) {
                if (inventory.items("tools").insert(5, item, tx) != 1 && inventory.items("output").insert(item, tx) != 1)
                    return false;
                if (!pay(inventory, tx) || !level.setBlock(pos, Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS)) return false;
                tx.commit();
            }
            level.gameEvent(actor.player(), GameEvent.BLOCK_DESTROY, pos);
            return true;
        }
    }

    static boolean pick(ServerLevel level, ProcessorMachine host, BlockPos pos, BlockState state, BlockState after, ItemStack drop) {
        return harvest(level, host, pos, state, after, host.resources().items("tools"), 1, drop, null, -1);
    }

    static boolean cut(ServerLevel level, ProcessorMachine host, BlockPos pos, boolean base, BlockState state,
        OrchardTree tree, boolean replant, int seeds, boolean requireReplant) {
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
        // The sapling replaces the exact base log in the same transaction as the successful cut.
        boolean plant = base && tree.trunk(state) && seedSource != null
            && tree.sapling().defaultBlockState().canSurvive(level, pos);
        if (requireReplant && base && !plant) return false;
        if (plant) replacement = tree.sapling().defaultBlockState();
        return harvest(level, host, pos, state, replacement, tools, slot, null, plant ? seedSource : null, seedSlot);
    }

    private static boolean harvest(ServerLevel level, ProcessorMachine host, BlockPos pos, BlockState state, BlockState after,
        ItemGroup tools, int slot, ItemStack fixedDrop, ItemGroup seedSource, int seedSlot) {
        var tool = slot < 0 ? ItemStack.EMPTY : tools.peek(slot).copy();
        var inventory = host.resources();
        try (var actor = new MachineActor(level, PROFILE, host.position(), tool.copy())) {
            var player = actor.player();
            if (!actor.allowBreak(pos, state) || host.removed()) return false;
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
