package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.logistics.LogisticsPipeBlock.Connection;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(IndustrialOverkill.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PipeBlockerTests {
    @GameTest(template = "gym_empty")
    public static void blockerCraftsWithCopperNuggetsFromTheModpack(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(!BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse("industrial_overkill:copper_nugget")),
            "Industrial Overkill leaves copper nuggets to the modpack");
        var nuggets = BuiltInRegistries.ITEM.getTag(TagKey.create(Registries.ITEM,
            ResourceLocation.parse("c:nuggets/copper"))).orElseThrow();
        h.assertTrue(nuggets.size() > 0, "The runtime needs a copper nugget provider");
        for (var nugget : nuggets) {
            var input = CraftingInput.of(2, 1, List.of(new ItemStack(nugget.value()), new ItemStack(Items.IRON_NUGGET)));
            var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
            h.assertTrue(recipe.value().assemble(input, level.registryAccess()).is(LogisticsPipeBlock.BLOCKER.get()),
                "A copper nugget and an iron nugget craft a Pipe Blocker");
        }
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void blockerSurvivesNeighborChangesAndCanBeRecovered(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        var pipe = (LogisticsPipeBlock) BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        level.setBlockAndUpdate(pos, pipe.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Block.updateFromNeighbourShapes(pipe.defaultBlockState(), level, pos.east()));
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var blocker = LogisticsPipeBlock.BLOCKER.get();
        var stack = new ItemStack(blocker, 2);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var arm = new BlockHitResult(Vec3.atCenterOf(pos).add(.35, .15625, 0), Direction.UP, pos, false);
        var use = new UseOnContext(player, InteractionHand.MAIN_HAND, arm);
        h.assertTrue(blocker.useOn(use).consumesAction() && stack.getCount() == 1
            && LogisticsPipeBlock.connection(level.getBlockState(pos), Direction.EAST) == Connection.BLOCKED
            && LogisticsPipeBlock.connection(level.getBlockState(pos.east()), Direction.WEST) == Connection.CLOSED,
            "Clicking the top of the east arm seals the east face and retracts both arms");
        h.assertTrue(!blocker.useOn(use).consumesAction() && stack.getCount() == 1
            && !LogisticsPipeBlock.setLink(level, pos.east(), Direction.WEST, true),
            "Neither a duplicate blocker nor the opposite pipe can override the cap");
        level.setBlockAndUpdate(pos.east(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.BARREL.defaultBlockState());
        var collar = (CollarEntity) level.getBlockEntity(pos);
        h.assertTrue(collar.configuration(Direction.EAST) == null && collar.configuration(Direction.WEST) != null,
            "Replacing the neighbor with a machine leaves only the capped face unavailable");
        level.setBlockAndUpdate(pos.east(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Block.updateFromNeighbourShapes(pipe.defaultBlockState(), level, pos.east()));
        h.assertTrue(LogisticsPipeBlock.connection(level.getBlockState(pos.east()), Direction.WEST) == Connection.CLOSED,
            "Newly placed pipes respect an existing blocker");
        h.assertTrue(pipe.setBlocked(level, pos, Direction.UP, true)
            && Block.getDrops(level.getBlockState(pos), level, pos, collar).stream()
                .filter(drop -> drop.is(blocker)).mapToInt(ItemStack::getCount).sum() == 2,
            "Breaking a pipe returns one blocker per sealed face");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setShiftKeyDown(true);
        var cap = new BlockHitResult(Vec3.atCenterOf(pos).add(.15625, 0, 0), Direction.EAST, pos, false);
        pipe.useWithoutItem(level.getBlockState(pos), level, pos, player, cap);
        h.assertTrue(LogisticsPipeBlock.linked(level, pos, Direction.EAST)
            && LogisticsPipeBlock.connection(level.getBlockState(pos), Direction.UP) == Connection.BLOCKED
            && player.getInventory().countItem(blocker) == 1, "Removing one cap restores only that link and refunds one item");
        h.succeed();
    }
}
