package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** A tapped trunk shares its recovery time across rigs and world saves. */
final class SapCooldowns extends SavedData {
    private final Map<Long, Long> deadlines = new HashMap<>();
    private long lastPruned;

    static SapCooldowns in(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(SapCooldowns::new, SapCooldowns::load),
            "industrial_overkill_arborist_sap");
    }

    boolean ready(BlockPos trunk, long time) {
        if (time - lastPruned >= 1200) {
            if (deadlines.values().removeIf(end -> end <= time)) setDirty();
            lastPruned = time;
        }
        return deadlines.getOrDefault(trunk.asLong(), 0L) <= time;
    }

    void tapped(BlockPos trunk, long until) {
        deadlines.put(trunk.asLong(), until);
        setDirty();
    }

    private static SapCooldowns load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new SapCooldowns();
        var entries = tag.getLongArray("taps");
        for (int i = 1; i < entries.length; i += 2) data.deadlines.put(entries[i - 1], entries[i]);
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var entries = new long[deadlines.size() * 2];
        int index = 0;
        for (var entry : deadlines.entrySet()) {
            entries[index++] = entry.getKey();
            entries[index++] = entry.getValue();
        }
        tag.putLongArray("taps", entries);
        return tag;
    }
}
