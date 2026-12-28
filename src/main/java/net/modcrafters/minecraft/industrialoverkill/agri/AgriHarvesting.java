package net.modcrafters.minecraft.industrialoverkill.agri;

import zone.moddev.mc.lib.api.capabilities.ItemDistribution;
import zone.moddev.mc.lib.machine.neoforge.HarvestHandler;
import zone.moddev.mc.lib.machine.neoforge.MachineActor;
import java.util.Collections;
import java.util.List;
import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.modcrafters.minecraft.industrialoverkill.api.agri.AgriHarvestHandler;
import net.modcrafters.minecraft.industrialoverkill.api.agri.AgriHarvestHandler.Harvest;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;

/** Plans all loot destinations before removing a mature crop. */
final class AgriHarvesting {
    private static final TagKey<Block> COLUMNS = TagKey.create(Registries.BLOCK,
        ResourceLocation.parse("industrial_overkill:agri_brain_column_crops"));
    private static final TagKey<Block> BUSHES = TagKey.create(Registries.BLOCK,
        ResourceLocation.parse("industrial_overkill:agri_brain_bushes"));

    private AgriHarvesting() {}

    @Nullable
    static Harvest inspect(ServerLevel level, BlockPos base) {
        var state = level.getBlockState(base);
        if (state.isAir()) return null;
        var handler = level.getCapability(AgriHarvestHandler.CAPABILITY, base, null);
        // Existing mod-specific handlers win, including a deliberate refusal to harvest.
        if (handler == null) {
            var shared = level.getCapability(HarvestHandler.CAPABILITY, base, null);
            if (shared != null) {
                handler = (world, pos, crop) -> {
                    var plan = shared.inspect(world, pos, crop);
                    return plan == null ? null : new Harvest(plan.target(), plan.replacement(), plan.drops()::roll);
                };
            } else if (state.is(BUSHES)) handler = AgriHarvesting::pickBush;
        }
        if (handler != null) {
            var harvest = handler.inspect(level, base, state);
            if (harvest == null) return null;
            var target = harvest.target();
            if (target.getX() != base.getX() || target.getZ() != base.getZ() || target.getY() < base.getY()
                || level.isOutsideBuildHeight(target) || level.getBlockState(target).isAir()
                || level.getBlockState(target).equals(harvest.replacement())) return null;
            return harvest;
        }
        if (state.is(COLUMNS)) {
            // Take the top first so cutting a support cannot spill unaccounted drops into the world.
            var top = base;
            while (top.getY() + 1 < level.getMaxBuildHeight() && level.getBlockState(top.above()).is(state.getBlock()))
                top = top.above();
            return top.equals(base) ? null : Harvest.cut(top);
        }
        return mature(state) ? Harvest.cut(base) : null;
    }

    @Nullable
    private static Harvest pickBush(ServerLevel level, BlockPos base, BlockState state) {
        var block = state.getBlock();
        if (!(block.getStateDefinition().getProperty("age") instanceof IntegerProperty age)) return null;
        int stage = state.getValue(age);
        if (stage <= 1 || stage != Collections.max(age.getPossibleValues()) || !age.getPossibleValues().contains(1))
            return null;
        var fruit = block.asItem();
        if (fruit == Items.AIR) return null;
        return new Harvest(base, state.setValue(age, 1), (world, pos, ripe, player) ->
            List.of(new ItemStack(fruit, 2 + world.random.nextInt(2))));
    }

    private static boolean mature(BlockState state) {
        if (state.getBlock() instanceof CropBlock crop) return crop.isMaxAge(state);
        if (state.is(Blocks.PITCHER_CROP))
            return state.getValue(PitcherCropBlock.HALF) == DoubleBlockHalf.LOWER
                && state.getValue(PitcherCropBlock.AGE) == PitcherCropBlock.MAX_AGE;
        return state.is(Blocks.TORCHFLOWER) || state.is(Blocks.MELON) || state.is(Blocks.PUMPKIN);
    }

    static boolean harvest(DefinedMachineEntity machine, BlockPos base) {
        if (!(machine.getLevel() instanceof ServerLevel level) || machine.isRemoved()
            || !level.hasChunkAt(base) || level.isOutsideBuildHeight(base)
            || !level.getWorldBorder().isWithinBounds(base)
            || level.captureBlockSnapshots || level.restoringBlockSnapshots) return false;
        var harvest = inspect(level, base);
        if (harvest == null) return false;
        var pos = harvest.target();
        var state = level.getBlockState(pos);
        try (var actor = new MachineActor(level, AgriTilling.PROFILE, machine.getBlockPos(), ItemStack.EMPTY)) {
            var player = actor.player();
            if (!actor.allowBreak(pos, state) || machine.isRemoved()) return false;
            var current = inspect(level, base);
            if (current == null || !current.target().equals(pos) || !current.replacement().equals(harvest.replacement())) return false;

            // Roll loot exactly once for this attempt, then simulate the entire batch.
            var drops = current.drops().roll(level, pos, state, player);
            var plan = ItemDistribution.plan(drops,
                ItemDistribution.Destination.input(machine.items.inventory("seeds"),
                    stack -> current.clearsBase(base) && AgriPlanting.accepts(stack)),
                ItemDistribution.Destination.output(machine.items.inventory("output")));
            if (plan.isEmpty() || !level.setBlock(pos, current.replacement(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS))
                return false;
            // Neighbour callbacks can change storage while replacing the block. Never overwrite those edits.
            if (machine.isRemoved() || !plan.get().commit()) {
                for (var drop : drops) Block.popResource(level, pos, drop.copy());
            }
            if (current.replacement().isAir()) {
                level.levelEvent(2001, pos, Block.getId(state));
                level.gameEvent(GameEvent.BLOCK_DESTROY, pos, GameEvent.Context.of(player, state));
            } else {
                level.gameEvent(GameEvent.BLOCK_CHANGE, pos, GameEvent.Context.of(player, current.replacement()));
            }
            return true;
        }
    }
}
