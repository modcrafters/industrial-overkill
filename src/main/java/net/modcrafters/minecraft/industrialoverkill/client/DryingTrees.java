package net.modcrafters.minecraft.industrialoverkill.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.arborist.SapReserves;
import net.modcrafters.minecraft.industrialoverkill.arborist.SapStage;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Discovery happens on the client thread. Chunk meshing workers only look up their block. */
@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, value = Dist.CLIENT)
public final class DryingTrees {
    private record Appearance(Block block, SapStage stage) {}
    private record Tree(List<BlockPos> blocks, List<BlockPos> fringe, SapStage stage) {}
    private static final Map<BlockPos, Appearance> COLORS = new ConcurrentHashMap<>();
    private static final Map<ChunkPos, List<Tree>> TREES = new HashMap<>();
    private static final LinkedHashSet<ChunkPos> PENDING = new LinkedHashSet<>();

    private DryingTrees() {}

    static SapStage stage(BlockPos pos, BlockState state) {
        var color = COLORS.get(pos);
        if (color == null || !state.is(color.block()) || state.getOptionalValue(LeavesBlock.PERSISTENT).orElse(false))
            return SapStage.HEALTHY;
        return color.stage();
    }

    static void changed(ChunkPos pos) {
        PENDING.add(pos);
        // A crown or a second shaft can straddle the boundary of the chunk just received.
        nearby(pos);
    }

    private static void nearby(ChunkPos pos) {
        if (TREES.isEmpty()) return;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            var neighbor = new ChunkPos(pos.x + x, pos.z + z);
            if (TREES.containsKey(neighbor)) PENDING.add(neighbor);
        }
    }

    @SubscribeEvent public static void load(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel) nearby(event.getChunk().getPos());
    }

    @SubscribeEvent public static void unload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) nearby(event.getChunk().getPos());
    }

    @SubscribeEvent public static void clear(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ClientLevel)) return;
        TREES.clear();
        PENDING.clear();
        COLORS.clear();
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level == null) return;
        if (!PENDING.isEmpty()) {
            var sections = new HashSet<SectionPos>();
            for (int i = 0; i < 2 && !PENDING.isEmpty(); i++) refresh(level, PENDING.removeFirst(), sections);
            for (var section : sections) client.levelRenderer.setSectionDirty(section.x(), section.y(), section.z());
        }
        if (TREES.isEmpty() || client.isPaused() || level.getGameTime() % 5 != 0) return;
        var density = client.options.particles().get();
        if (density == ParticleStatus.MINIMAL) return;
        var camera = client.gameRenderer.getMainCamera().getPosition();
        var center = new ChunkPos(BlockPos.containing(camera));
        int budget = density == ParticleStatus.DECREASED ? 1 : 3;
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            var trees = TREES.get(new ChunkPos(center.x + x, center.z + z));
            if (trees == null) continue;
            for (var tree : trees) {
                var fringe = tree.fringe();
                if (fringe.isEmpty() || level.random.nextInt(tree.stage() == SapStage.DRY ? 6 : 12) != 0) continue;
                var pos = fringe.get(level.random.nextInt(fringe.size()));
                if (pos.distToCenterSqr(camera) > 1024 || !level.hasChunkAt(pos)
                        || stage(pos, level.getBlockState(pos)) != tree.stage() || !level.isEmptyBlock(pos.below())) continue;
                client.particleEngine.add(new DryLeafParticle(level, pos));
                if (--budget == 0) return;
            }
        }
    }

    private static void refresh(ClientLevel level, ChunkPos chunk, Set<SectionPos> sections) {
        var previous = TREES.remove(chunk);
        if (previous != null) for (var tree : previous) for (var pos : tree.blocks()) {
            COLORS.remove(pos);
            sections.add(SectionPos.of(pos));
        }
        var loaded = level.getChunkSource().getChunk(chunk.x, chunk.z, ChunkStatus.FULL, false);
        if (loaded == null) return;
        var stumps = SapReserves.visibleStumps(loaded);
        if (stumps.isEmpty()) return;
        var trees = new ArrayList<Tree>();
        stumps.forEach((root, stage) -> {
            var blocks = SapReserves.dryingBlocks(level, root);
            var fringe = new ArrayList<BlockPos>();
            for (var pos : blocks) {
                var block = level.getBlockState(pos).getBlock();
                if (stage != SapStage.FADING && block instanceof LeavesBlock && level.isEmptyBlock(pos.below()))
                    fringe.add(pos);
                COLORS.put(pos, new Appearance(block, stage));
                sections.add(SectionPos.of(pos));
            }
            trees.add(new Tree(blocks, fringe, stage));
        });
        TREES.put(chunk, trees);
    }
}
