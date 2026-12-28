package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.AttachmentSyncHandler;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;

/** Sparse, chunk-owned stump balances. Unmarked natural logs start at their species capacity. */
public final class SapReserves {
    private static final int PLACED = -1;
    // Keep the bases that shared the first draw. Growing another trunk beside them cannot join that supply.
    private record Entry(BlockPos pos, int remaining, Set<BlockPos> bases) {
        private static final Codec<Set<BlockPos>> BASES = BlockPos.CODEC.listOf(0, 4).xmap(Set::copyOf, List::copyOf);
        static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(Entry::pos),
            Codec.intRange(PLACED, Integer.MAX_VALUE).fieldOf("remaining").forGetter(Entry::remaining),
            BASES.optionalFieldOf("bases", Set.of()).forGetter(Entry::bases)
        ).apply(i, Entry::new));
    }

    private static final AttachmentType<Map<BlockPos, Entry>> DATA = AttachmentType
        .<Map<BlockPos, Entry>>builder(() -> new HashMap<>())
        .serialize(Entry.CODEC.listOf().xmap(entries -> {
            Map<BlockPos, Entry> balances = new HashMap<>();
            for (var entry : entries) balances.put(entry.pos(), entry);
            return balances;
        }, balances -> List.copyOf(balances.values())),
            balances -> !balances.isEmpty()).sync(new VisualSync()).build();

    // The client needs only a snapshot when the appearance changes or a chunk comes into view.
    public static Consumer<LevelChunk> visualsChanged = chunk -> {};

    private static final class VisualSync implements AttachmentSyncHandler<Map<BlockPos, Entry>> {
        @Override public void write(RegistryFriendlyByteBuf buf, Map<BlockPos, Entry> balances, boolean initial) {
            int count = 0;
            for (var value : balances.values()) if (value.remaining >= 0) count++;
            if (initial && count == 0) return;
            buf.writeVarInt(count);
            balances.forEach((pos, value) -> {
                if (value.remaining >= 0) {
                    buf.writeBlockPos(pos);
                    buf.writeVarInt(value.remaining);
                    buf.writeCollection(value.bases, (out, base) -> out.writeBlockPos(base));
                }
            });
        }

        @Override public Map<BlockPos, Entry> read(IAttachmentHolder holder, RegistryFriendlyByteBuf buf,
                Map<BlockPos, Entry> previous) {
            var balances = new HashMap<BlockPos, Entry>();
            for (int n = buf.readVarInt(); n > 0; n--) {
                var pos = buf.readBlockPos();
                balances.put(pos, new Entry(pos, buf.readVarInt(), Set.copyOf(buf.readList(in -> in.readBlockPos()))));
            }
            // Read the finished attachment on the next client tick, after block updates.
            visualsChanged.accept((LevelChunk) holder);
            return balances;
        }
    }

    public static Map<BlockPos, SapStage> visibleStumps(LevelChunk chunk) {
        var stumps = new HashMap<BlockPos, SapStage>();
        if (chunk.hasData(DATA)) chunk.getData(DATA).forEach((pos, value) -> {
            var state = chunk.getBlockState(pos);
            var stage = SapStage.of(value.remaining, state);
            if (stage != SapStage.HEALTHY && TreeVisit.trunk(state)) stumps.put(pos, stage);
        });
        return stumps;
    }

    /** Use the rig's ownership rules for touching crowns. Only the lowest ordered base paints a wide tree. */
    public static List<BlockPos> dryingBlocks(Level level, BlockPos root) {
        var wood = level.getBlockState(root);
        var kinds = TreeProducts.forLog(wood);
        if (!level.getBlockState(root.below()).is(BlockTags.DIRT) && kinds.stream().noneMatch(k -> k.rooted(level, root)))
            return List.of();
        for (var kind : kinds) {
            if (kind.timber().wideTrunk() && kind.bases(level, root).stream().anyMatch(p -> p.compareTo(root) < 0))
                return List.of();
        }
        var selected = OrchardTree.select(level, root, kinds);
        if (selected != null) return selected.plan().blocks();
        // The crown may cross the edge of the loaded area or exceed the rig's discovery budget.
        var shaft = new ArrayList<BlockPos>();
        for (var pos = root; shaft.size() < OrchardTree.MAX_TREE_BLOCKS && level.getBlockState(pos).is(wood.getBlock());
                pos = pos.above()) shaft.add(pos);
        return shaft;
    }

    private SapReserves() {}

    public static void register(IEventBus bus) {
        var attachments = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, IndustrialOverkill.MOD_ID);
        attachments.register("sap_reserves", () -> DATA);
        attachments.register(bus);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, SapReserves::placed);
    }

    private static void placed(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
            // Bone meal captures an entire grown feature in the same placement event.
            var snapshots = multi.getReplacedBlockSnapshots();
            if (snapshots.stream().anyMatch(s -> s.getState().is(BlockTags.SAPLINGS))) return;
            for (var snapshot : snapshots) markPlaced(level, snapshot.getPos());
        } else markPlaced(level, event.getPos());
    }

    private static void markPlaced(ServerLevel level, BlockPos pos) {
        if (level.hasChunkAt(pos) && TreeVisit.trunk(level.getBlockState(pos)))
            write(level.getChunkAt(pos), pos, PLACED, Set.of());
    }

    /** A removed log loses its entry. Growing a sapling creates a new, unmarked stump. */
    public static void changed(LevelChunk chunk, BlockPos pos, BlockState before, BlockState after) {
        if (before.is(after.getBlock())) return;
        if (before.is(Blocks.MOVING_PISTON) && TreeVisit.trunk(after)) {
            write(chunk, pos, PLACED, Set.of());
            return;
        }
        if (!chunk.hasData(DATA)) return;
        var balances = chunk.getData(DATA);
        var removed = balances.remove(pos);
        if (removed == null) return;
        // Moving the soil up one block must not give the remaining trunk a new supply.
        var above = pos.above().immutable();
        if (removed.remaining >= 0 && chunk.getBlockState(above).is(before.getBlock()))
            balances.merge(above, new Entry(above, removed.remaining, Set.of(above)),
                (existing, moved) -> existing.remaining <= moved.remaining ? existing : moved);
        chunk.setUnsaved(true);
        if (removed.remaining >= 0) chunk.syncData(DATA);
    }

    private static void write(LevelChunk chunk, BlockPos pos, int amount, Set<BlockPos> bases) {
        pos = pos.immutable();
        var old = chunk.getData(DATA).put(pos, new Entry(pos, amount, bases));
        chunk.setUnsaved(true);
        var log = chunk.getBlockState(pos);
        if ((old == null ? SapStage.HEALTHY : SapStage.of(old.remaining, log)) != SapStage.of(amount, log))
            chunk.syncData(DATA);
    }

    private static Entry entry(Level level, BlockPos pos) {
        var chunk = level.getChunkAt(pos);
        return chunk.hasData(DATA) ? chunk.getData(DATA).get(pos) : null;
    }

    static Set<BlockPos> recordedBases(Level level, BlockPos pos) {
        var data = entry(level, pos);
        return data == null ? Set.of() : data.bases;
    }

    static boolean placedLog(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return true;
        var data = entry(level, pos);
        return data != null && data.remaining == PLACED;
    }

    // A replacement log at a saved position must have its own record of exhaustion.
    static boolean exhaustedBase(ServerLevel level, BlockPos pos) {
        var data = entry(level, pos);
        return data != null && data.remaining == 0;
    }

    /** Check all four bases before charging. A partial chunk view must never split a wide tree. */
    static Set<BlockPos> bases(ServerLevel level, BlockPos stump) {
        if (!level.hasChunkAt(stump)) return Set.of();
        for (var kind : TreeProducts.forLog(level.getBlockState(stump))) {
            if (!kind.timber().wideTrunk()) continue;
            if (!level.hasChunksAt(stump.offset(-1, 0, -1), stump.offset(1, 0, 1))) return Set.of();
            return kind.bases(level, stump);
        }
        return Set.of(stump.immutable());
    }

    /** Negative means unavailable or artificial, never an exhausted natural tree. */
    public static int remaining(ServerLevel level, BlockPos stump) {
        return remaining(level, bases(level, stump));
    }

    static int remaining(ServerLevel level, Set<BlockPos> bases) {
        if (bases.isEmpty()) return PLACED;
        int remaining = Integer.MAX_VALUE;
        for (var pos : bases) {
            var log = level.getBlockState(pos);
            var capacity = log.getBlockHolder().getData(TreeProducts.SAP_CAPACITY);
            if (capacity == null && log.getBlockHolder().getData(TreeProducts.TAP_TICKS_PER_MB) == null) return PLACED;
            var data = entry(level, pos);
            remaining = Math.min(remaining, data != null ? data.remaining : capacity == null ? 4000 : capacity);
        }
        return remaining;
    }

    /** Charge a rooted tree in mB. The entire draw must be available. */
    public static boolean draw(ServerLevel level, BlockPos stump, int amount) {
        if (amount <= 0 || !level.hasChunkAt(stump)) return false;
        if (!level.getBlockState(stump.below()).is(BlockTags.DIRT)
                && TreeProducts.forLog(level.getBlockState(stump)).stream().noneMatch(tree -> tree.rooted(level, stump)))
            return false;
        var bases = bases(level, stump);
        int left = remaining(level, bases);
        if (left < amount) return false;
        // Mirror the same remainder on each shaft so a partly harvested 2x2 cannot refill.
        for (var base : bases) write(level.getChunkAt(base), base, left - amount, bases);
        return true;
    }
}
