package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;

@GameTestHolder("industrial_overkill_pipe_recovery")
@PrefixGameTestTemplate(false)
public final class PipeRecoveryTests {
    private static final Block PIPE = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));

    private static void place(ServerLevel level, BlockPos pos) {
        level.setBlockAndUpdate(pos, Block.updateFromNeighbourShapes(PIPE.defaultBlockState(), level, pos));
    }

    private static String input(ServerLevel level, BlockPos end) {
        level.setBlockAndUpdate(end.east(), Blocks.BARREL.defaultBlockState());
        var group = ((CollarEntity) level.getBlockEntity(end)).configuration(Direction.EAST).group(0);
        for (var side : RelativeFace.values()) group.sides().set(side, IoMode.INPUT);
        return group.id();
    }

    private static CompoundTag shipment(ServerLevel level, PipeCargo cargo, String group, BlockPos... path) {
        var tag = cargo.save(level.registryAccess());
        tag.putLongArray("path", Arrays.stream(path).mapToLong(BlockPos::asLong).toArray());
        if (group != null) {
            tag.putString("side", "east");
            tag.putString("group", group);
        }
        return tag;
    }

    private static PipeNetwork network(ServerLevel level, CompoundTag... shipments) {
        var data = new CompoundTag();
        var list = new ListTag();
        list.addAll(Arrays.asList(shipments));
        data.put("shipments", list);
        return PipeNetwork.load(data, level.registryAccess());
    }

    private static PipeCargo iron() {
        return new PipeCargo(new ItemStack(Items.IRON_INGOT, 4), FluidStack.EMPTY);
    }

    private static int stuck(PipeNetwork network, BlockPos pos) {
        var row = new PipeNetwork.StuckCargo[3];
        network.stuckCargo(pos, row);
        return row[0] == null ? 0 : row[0].stack().getCount();
    }

    @GameTest(template = "gym_empty", timeoutTicks = 400)
    public static void unloadedShipmentPausesAndUnloadedDestinationStops(GameTestHelper h) {
        var level = h.getLevel();
        // Outside the test structure's forced area. Only temporary FULL tickets are acquired.
        var west = new BlockPos(16015, 180, 16008);
        var east = west.east();
        place(level, west);
        place(level, east);
        var group = input(level, east);
        var moving = network(level, shipment(level, iron(), group, east));
        var approaching = network(level, shipment(level, iron(), group, west, east));
        var before = moving.save(new CompoundTag(), level.registryAccess());
        h.succeedWhen(() -> {
            h.assertTrue(!level.hasChunkAt(east) && level.getChunkSource().getChunkNow(east.getX() >> 4, east.getZ() >> 4) == null,
                "Waiting for remote chunk to unload");
            level.getChunk(west);
            h.assertTrue(!level.hasChunkAt(east), "Only the origin should be loaded");
            moving.advance(level);
            approaching.advance(level);
            h.assertTrue(!level.hasChunkAt(east) && before.equals(moving.save(new CompoundTag(), level.registryAccess())),
                "Paused shipment changed or forced its chunk to load");
            h.assertTrue(stuck(approaching, west) == 4, "Unavailable destination must leave all four at the origin");
            level.getChunk(east);
            moving.advance(level);
            approaching.offer(east);
            approaching.dispatch(level);
            approaching.advance(level);
            approaching.advance(level);
            var barrel = (BarrelBlockEntity) level.getBlockEntity(east.east());
            h.assertTrue(barrel.countItem(Items.IRON_INGOT) == 8 && moving.shipmentCount() + approaching.shipmentCount() == 0,
                "Both packages must arrive exactly once after reload");
            barrel.clearContent();
            for (int i = 2; i >= 0; i--) level.removeBlock(west.east(i), false);
        });
    }

    @GameTest(template = "gym_empty")
    public static void stuckItemsAndFluidsSurviveStorageRestart(GameTestHelper h) throws IOException {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        place(level, pos);
        var water = shipment(level, new PipeCargo(ItemStack.EMPTY, new FluidStack(Fluids.WATER, 250)), null, pos);
        var network = network(level, shipment(level, iron(), null, pos), water, water.copy(), water.copy(), water.copy());
        Path dir = Files.createTempDirectory("pipe-recovery-");
        try {
            var storage = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), level.registryAccess());
            storage.set("pipes", network);
            network.setDirty();
            storage.save();
            IOUtilities.waitUntilIOWorkerComplete();
            var fresh = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), level.registryAccess());
            var restored = fresh.get(new SavedData.Factory<>(PipeNetwork::new, PipeNetwork::load), "pipes");
            h.assertTrue(restored != null && restored.shipmentCount() == 5, "Missing packages on disk");
            h.assertTrue(restored.traffic(pos).equals(new PipeNetwork.Traffic(0, 4, 1000))
                && restored.traffic(pos.east()).equals(new PipeNetwork.Traffic(0, 0, 0)), "HUD totals must be node-local");
            var row = new PipeNetwork.StuckCargo[3];
            restored.stuckCargo(pos, row);
            h.assertTrue(row[0].stack().is(Items.IRON_INGOT) && row[0].stack().getCount() == 4
                && row[1].fluid().getAmount() == 1000, "Wrong recovery contents after restart");
            restored.taken(level, pos, row[0], 0);
            var bucket = new ItemStack(Items.BUCKET);
            h.assertTrue(restored.fillContainer(level, pos, row[1], bucket).is(Items.WATER_BUCKET)
                && restored.fillContainer(level, pos, row[1], bucket).isEmpty() && !restored.canTake(pos, row[0])
                && restored.shipmentCount() == 0 && restored.isDirty(), "Recovery must be durable and single-use");
            fresh.save();
            IOUtilities.waitUntilIOWorkerComplete();
            var again = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), level.registryAccess());
            h.assertTrue(again.get(new SavedData.Factory<>(PipeNetwork::new, PipeNetwork::load), "pipes").shipmentCount() == 0,
                "Recovered packages reappeared after a second restart");
        } finally {
            IOUtilities.waitUntilIOWorkerComplete();
            Files.deleteIfExists(dir.resolve("pipes.dat"));
            Files.deleteIfExists(dir);
        }
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void rerouteKeepsWholePackageUntilPartialDelivery(GameTestHelper h) {
        var level = h.getLevel();
        var start = h.absolutePos(new BlockPos(2, 2, 2));
        var end = start.east();
        place(level, start);
        place(level, end);
        input(level, end);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(end.east());
        for (int i = 0; i < barrel.getContainerSize(); i++) barrel.setItem(i, new ItemStack(Items.STONE, 64));
        barrel.setItem(0, new ItemStack(Items.IRON_INGOT, 63));
        var network = network(level, shipment(level, iron(), null, start));
        network.offer(end);
        network.dispatch(level);
        network.advance(level);
        h.assertTrue(stuck(network, start) == 0 && network.shipmentCount() == 1
            && network.traffic(end).moving() == 1, "Package split during rerouting");
        network.advance(level);
        h.assertTrue(barrel.countItem(Items.IRON_INGOT) == 64 && stuck(network, end) == 3
            && network.shipmentCount() == 1, "Three ingots should wait together at the destination");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void breakingOccupiedPipeDropsOnlyLocalPackage(GameTestHelper h) {
        var level = h.getLevel();
        var start = h.absolutePos(new BlockPos(2, 2, 2));
        var middle = start.east();
        var end = middle.east();
        place(level, start);
        place(level, middle);
        place(level, end);
        input(level, end);
        level.setBlockAndUpdate(start.west(), Blocks.BARREL.defaultBlockState());
        var source = (BarrelBlockEntity) level.getBlockEntity(start.west());
        source.setItem(0, new ItemStack(Items.IRON_INGOT, 8));
        var config = ((CollarEntity) level.getBlockEntity(start)).configuration(Direction.WEST);
        for (var side : RelativeFace.values()) config.group(0).sides().set(side, IoMode.OUTPUT);
        config.slots().insertItem(0, new ItemStack(BuiltInRegistries.ITEM.get(TransferModules.ITEM_PUSHER.type())), false);
        var network = PipeNetwork.in(level);
        for (int i = 0; i < 2; i++) {
            network.offer(start);
            network.offer(end);
            network.dispatch(level);
            if (i == 0) network.advance(level);
        }
        level.destroyBlock(middle, true);
        int dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(middle).inflate(.5)).stream()
            .map(ItemEntity::getItem).filter(s -> s.is(Items.IRON_INGOT)).mapToInt(ItemStack::getCount).sum();
        h.assertTrue(source.isEmpty() && dropped == 4 && stuck(network, start) == 4, "Local drop and approaching package");
        place(level, middle);
        network.offer(end);
        network.dispatch(level);
        for (int i = 0; i < 4; i++) network.advance(level);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(end.east());
        h.assertTrue(barrel.countItem(Items.IRON_INGOT) == 4 && stuck(network, start) == 0, "Only the upstream batch resumes");
        h.succeed();
    }
}
