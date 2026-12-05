package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID)
@GameTestHolder(IndustrialOverkill.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PipeEnergyTests {
    private static final Map<BlockPos, EnergyStorage> PORTS = new HashMap<>();

    @SubscribeEvent public static void energyPorts(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.EnergyStorage.BLOCK, (level, pos, state, entity, side) -> PORTS.get(pos),
            Blocks.COPPER_BLOCK);
    }

    private static EnergyStorage generator(int amount) { return new EnergyStorage(4096, 0, 4096, amount); }
    private static EnergyStorage consumer(int space) { return new EnergyStorage(space, 4096, 0, 0); }

    @GameTest(template = "gym_empty")
    public static void redstoneGridSharesBothEndsAndSplitsImmediately(GameTestHelper h) {
        var level = h.getLevel();
        var pipe = (LogisticsPipeBlock) BuiltInRegistries.BLOCK.get(ResourceLocation.parse("industrial_overkill:logistics_pipe"));
        var a = h.absolutePos(new BlockPos(2, 2, 3));
        var b = a.east(2);
        var small = generator(5);
        var large = generator(1024);
        var first = consumer(5);
        var second = consumer(1024);
        var ports = Map.of(a.west(), small, a.north(), large, b.east(), first, b.south(), second);
        PORTS.putAll(ports);
        try {
            for (var pos : List.of(a, a.east(), b))
                level.setBlockAndUpdate(pos, Block.updateFromNeighbourShapes(pipe.defaultBlockState(), level, pos));
            for (var target : ports.keySet()) level.setBlockAndUpdate(target, Blocks.COPPER_BLOCK.defaultBlockState());
            var player = h.makeMockPlayer(GameType.SURVIVAL);
            var dust = new ItemStack(Items.REDSTONE, 3);
            player.setItemInHand(InteractionHand.MAIN_HAND, dust);
            for (var pos : List.of(a, b, a.east())) {
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                pipe.useItemOn(dust, level.getBlockState(pos), level, pos, player, InteractionHand.MAIN_HAND, hit);
                if (pos.equals(b)) {
                    PipeNetwork.in(level).energy.tick(level);
                    h.assertTrue(small.getEnergyStored() == 5 && second.getEnergyStored() == 0,
                        "An ordinary pipe cannot bridge two upgraded ends");
                }
            }
            var network = PipeNetwork.in(level).energy;
            network.tick(level);
            var middle = (CollarEntity) level.getBlockEntity(a.east());
            h.assertTrue(dust.isEmpty() && middle.powered() && small.getEnergyStored() == 0
                && large.getEnergyStored() == 773 && first.getEnergyStored() == 5 && second.getEnergyStored() == 251,
                "The grid shares one 256 FE budget and redistributes a 5 FE limit at either end");
            h.assertTrue(Block.getDrops(level.getBlockState(a.east()), level, a.east(), middle).stream()
                .anyMatch(stack -> stack.is(LogisticsPipeBlock.BASIC_ENERGY.get())), "The upgraded pipe drops intact");
            LogisticsPipeBlock.setLink(level, a, Direction.EAST, false);
            network.tick(level);
            h.assertTrue(!middle.powered() && large.getEnergyStored() == 773 && second.getEnergyStored() == 251,
                "Cutting the link de-energizes the isolated half without draining a generator");
            level.setBlockAndUpdate(a.east(), Blocks.AIR.defaultBlockState());
            var upgraded = new ItemStack(LogisticsPipeBlock.BASIC_ENERGY.get());
            var placement = new BlockPlaceContext(level, null, InteractionHand.MAIN_HAND, upgraded,
                new BlockHitResult(Vec3.atCenterOf(a), Direction.EAST, a, false));
            h.assertTrue(LogisticsPipeBlock.BASIC_ENERGY.get().place(placement).consumesAction()
                && ((CollarEntity) level.getBlockEntity(a.east())).tier() == EnergyTier.BASIC,
                "The crafted item places an upgraded pipe");
        } finally {
            ports.keySet().forEach(PORTS::remove);
        }
        h.succeed();
    }

    private static PipeEnergy.Port port(EnergyStorage storage, int priority) {
        return new PipeEnergy.Port(storage, priority, storage.extractEnergy(256, true), storage.receiveEnergy(256, true));
    }

    @GameTest(template = "gym_empty")
    public static void sharesRotateAndRejectedPowerIsRetained(GameTestHelper h) {
        var a = generator(512);
        var b = generator(512);
        var x = consumer(512);
        var y = consumer(512);
        var sources = new ArrayList<>(List.of(port(a, 0), port(b, 0)));
        var sinks = new ArrayList<>(List.of(port(x, 0), port(y, 0)));
        for (int tick = 0; tick < 2; tick++) PipeEnergy.transfer(sources, sinks, 255, 0, tick);
        h.assertTrue(a.getEnergyStored() == 257 && b.getEnergyStored() == 257 && x.getEnergyStored() == 255
            && y.getEnergyStored() == 255, "The odd FE alternates between equal peers on both sides");
        var first = consumer(256);
        var second = consumer(256);
        var capped = consumer(1);
        PipeEnergy.transfer(sources, new ArrayList<>(List.of(port(first, 0), port(second, 0), port(capped, 0))), 7, 0, 0);
        h.assertTrue(first.getEnergyStored() == 3 && second.getEnergyStored() == 3 && capped.getEnergyStored() == 1,
            "A capped port cannot award the remainder twice to the same peer");
        var preferred = consumer(5);
        var refusing = consumer(100);
        sinks = new ArrayList<>(List.of(port(refusing, 0), port(preferred, 1)));
        refusing.receiveEnergy(100, false);
        int balance = PipeEnergy.transfer(sources, sinks, 32, 0, 2);
        h.assertTrue(preferred.getEnergyStored() == 5 && balance == 27, "Higher priority fills first and rejected FE remains");
        int before = a.getEnergyStored() + b.getEnergyStored();
        var retry = consumer(27);
        balance = PipeEnergy.transfer(sources, new ArrayList<>(List.of(port(retry, 0))), 256, balance, 3);
        h.assertTrue(balance == 0 && retry.getEnergyStored() == 27 && before == a.getEnergyStored() + b.getEnergyStored(),
            "Retry uses the held FE before extracting again");
        h.succeed();
    }
}
