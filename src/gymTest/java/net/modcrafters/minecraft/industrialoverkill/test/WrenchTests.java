package net.modcrafters.minecraft.industrialoverkill.test;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import net.modcrafters.minecraft.industrialoverkill.power.GeneratorEntity;
import net.modcrafters.minecraft.industrialoverkill.power.OmnivorousGenerator;
import zone.moddev.mc.lib.MMDLib;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.common.item.MMDWrenchItem;
import zone.moddev.mc.lib.common.item.MMDWrenchItem.Mode;

@GameTestHolder("industrial_overkill")
@PrefixGameTestTemplate(false)
public final class WrenchTests {
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;

    private static void click(GameTestHelper h, ServerPlayer player, BlockPos pos, boolean shift) {
        player.setShiftKeyDown(shift);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        h.assertTrue(CommonHooks.onRightClickBlock(player, HAND, pos, hit).isCanceled(),
            "The wrench owns the click before the machine menu opens");
        player.setShiftKeyDown(false);
    }

    @GameTest(template = "gym_empty")
    public static void dockPacksAndRestoresItsController(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        var brain = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:agri_brain"));
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, brain.defaultBlockState());
        var machine = (DefinedMachineEntity) level.getBlockEntity(pos);
        machine.energy.setStored(100);
        var player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(pos.east(2)));
        player.setItemInHand(HAND, new ItemStack(MMDLib.MMD_WRENCH.get()));
        click(h, player, pos.above(), true);
        var facing = machine.facing().getClockWise();
        click(h, player, pos.above(), false);
        h.assertTrue(machine.facing() == facing && machine.hasExtension("dock"),
            "Rotating through the dock keeps the landing bay above the controller");
        player.setItemInHand(HAND, new ItemStack(MMDLib.MMD_WRENCH.get()));
        click(h, player, pos.above(), false);
        var bag = player.getInventory();
        var parcel = BuiltInRegistries.ITEM.get(MachineContent.PACKAGE);
        h.assertTrue(level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above()) && bag.countItem(parcel) == 1,
            "Pickup through the dock returns one package and clears both cells");
        var slot = bag.findSlotMatchingItem(bag.items.stream().filter(s -> s.is(parcel)).findFirst().orElseThrow());
        var packed = bag.removeItemNoUpdate(slot);
        player.setItemInHand(HAND, packed);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos.below()), Direction.UP, pos.below(), false);
        level.setBlockAndUpdate(pos.above(), Blocks.STONE.defaultBlockState());
        h.assertTrue(!packed.useOn(new UseOnContext(player, HAND, hit)).consumesAction()
            && packed.getCount() == 1 && level.isEmptyBlock(pos) && level.getBlockState(pos.above()).is(Blocks.STONE),
            "An obstructed dock leaves the package and ceiling intact");
        level.removeBlock(pos.above(), false);
        h.assertTrue(packed.useOn(new UseOnContext(player, HAND, hit)).consumesAction()
            && player.getItemInHand(HAND).isEmpty() && level.getBlockEntity(pos) instanceof DefinedMachineEntity restored
            && restored.hasExtension("dock") && restored.energy.stored() == 100 && restored.facing() == facing,
            "Unpacking restores the machine state and its dock together");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void wrenchModesAndClipboard(GameTestHelper h) {
        var level = h.getLevel();
        var first = h.absolutePos(new BlockPos(2, 2, 2));
        var second = first.east(2);
        var block = OmnivorousGenerator.BLOCK.get();
        level.setBlockAndUpdate(first, block.defaultBlockState());
        level.setBlockAndUpdate(second, block.defaultBlockState());
        var source = (GeneratorEntity) level.getBlockEntity(first);
        var target = (GeneratorEntity) level.getBlockEntity(second);
        var player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(first.above()));
        var wrench = new ItemStack(MMDLib.MMD_WRENCH.get());
        player.setItemInHand(HAND, wrench);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.PICKUP, "Default pickup mode");
        click(h, player, first, true);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.ROTATE, "Shift-click selects rotation");
        var front = source.facing();
        click(h, player, first, false);
        h.assertTrue(source.facing() == front.getClockWise(), "Rotate the existing machine");
        player.setShiftKeyDown(true);
        wrench.getItem().use(level, player, HAND);
        player.setShiftKeyDown(false);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.COPY, "Shift-click in air selects copy");
        var input = source.screenAutomation().group(source.screenAutomation().index("fuel")).sides();
        var output = target.screenAutomation().group(target.screenAutomation().index("fuel")).sides();
        input.set(RelativeFace.LEFT, IoMode.DISABLED);
        source.energy.setStored(100);
        click(h, player, first, false);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.PASTE, "Successful copy selects paste");
        input.set(RelativeFace.LEFT, IoMode.INPUT);
        for (int i = 0; i < 2; i++) {
            output.set(RelativeFace.LEFT, IoMode.INPUT);
            click(h, player, second, false);
            h.assertTrue(output.get(RelativeFace.LEFT) == IoMode.DISABLED && target.energy.stored() == 0,
                "Repeated paste restores relative sides without transferring energy");
        }
        click(h, player, second, true);
        h.assertTrue(MMDWrenchItem.mode(wrench) == Mode.PICKUP, "Mode wraps to pickup");
        target.screenItems().insertItem(0, new ItemStack(Items.POTATO), false);
        target.screenItems().setStackInSlot(1, new ItemStack(Items.BUCKET));
        target.screenFluids().fill(new FluidStack(Fluids.LAVA, 100), FluidAction.EXECUTE);
        var automation = target.screenAutomation();
        int slot = AutomationInventory.addonSlot(automation.index("fuel"), 0);
        var filter = BuiltInRegistries.ITEM.get(ResourceLocation.parse("mmdlib:basic_item_filter"));
        automation.slots().setStackInSlot(slot, new ItemStack(filter));
        target.serverTick();
        var facing = target.facing();
        h.assertTrue(target.getProgress() == 1584, "One tick of a catalysed burn");
        var retained = level.getCapability(Capabilities.ItemHandler.BLOCK, second, null);
        h.assertTrue(retained != null && retained.extractItem(1, 1, true).is(Items.BUCKET),
            "The unsided handler can access the unreserved output before pickup");
        click(h, player, second, false);
        h.assertTrue(retained.extractItem(1, 1, false).isEmpty(),
            "A retained handler cannot extract a second copy from the packaged generator");
        var packageItem = BuiltInRegistries.ITEM.get(MachineContent.PACKAGE);
        var bag = player.getInventory();
        h.assertTrue(level.isEmptyBlock(second) && bag.countItem(packageItem) == 1
            && bag.countItem(block.asItem()) == 0
            && level.getEntitiesOfClass(ItemEntity.class, new AABB(second).inflate(1)).isEmpty(),
            "Only the package is returned, with no loose fuel or module");
        int packedSlot = bag.findSlotMatchingItem(bag.items.stream().filter(s -> s.is(packageItem)).findFirst().orElseThrow());
        var packed = bag.removeItemNoUpdate(packedSlot);
        player.setItemInHand(HAND, packed);
        var destination = second.south();
        var base = destination.below();
        level.setBlockAndUpdate(base, Blocks.STONE.defaultBlockState());
        var hit = new BlockHitResult(Vec3.atCenterOf(base), Direction.UP, base, false);
        level.setBlockAndUpdate(destination, Blocks.STONE.defaultBlockState());
        h.assertTrue(!packed.useOn(new UseOnContext(player, HAND, hit)).consumesAction() && packed.getCount() == 1,
            "An obstructed placement keeps the package");
        level.removeBlock(destination, false);
        h.assertTrue(packed.useOn(new UseOnContext(player, HAND, hit)).consumesAction()
            && player.getItemInHand(HAND).isEmpty(), "Successful placement consumes one package");
        var restored = (GeneratorEntity) level.getBlockEntity(destination);
        h.assertTrue(restored.facing() == facing && restored.energy.stored() == 16 && restored.getProgress() == 1584
            && restored.screenItems().getStackInSlot(0).is(Items.POTATO)
            && restored.screenItems().getStackInSlot(1).is(Items.BUCKET)
            && restored.screenItems().getStackInSlot(1).getCount() == 1
            && restored.screenFluids().getFluidInTank(0).getAmount() == 100
            && restored.screenAutomation().slots().getStackInSlot(slot).is(filter)
            && restored.screenAutomation().group(automation.index("fuel")).sides().get(RelativeFace.LEFT) == IoMode.DISABLED,
            "Facing, stored resources, active burn, filter and relative sides move together");
        for (int tick = 1; tick < 100; tick++) restored.serverTick();
        h.assertTrue(restored.getProgress() == 0 && restored.energy.stored() == 1600
            && restored.screenItems().getStackInSlot(0).isEmpty() && restored.screenFluids().getFluidInTank(0).isEmpty(),
            "The original reservation finishes exactly once");
        h.succeed();
    }
}
