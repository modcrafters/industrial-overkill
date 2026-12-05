package net.modcrafters.minecraft.industrialoverkill.upgrade;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import zone.moddev.mc.lib.api.automation.AutomationInventory;

public final class AutomationGroupMigration {
    private AutomationGroupMigration() {}

    /** Merge incoming faces and keep each automation add-on with its filter and pending transfer. */
    public static CompoundTag mergeInputs(CompoundTag data, String target, String... sources) {
        var groups = data.getCompound("automation").getCompound("groups");
        if (groups.contains(target)) return data;
        CompoundTag result = data;
        for (String source : sources) {
            if (!groups.contains(source)) continue;
            if (result == data) {
                result = data.copy();
                groups = result.getCompound("automation").getCompound("groups");
            }
            var transfers = result.getCompound("automation").getCompound("transfers");
            if (!groups.contains(target)) {
                groups.put(target, groups.getCompound(source));
                groups.remove(source);
                for (int i = 0; i < AutomationInventory.COLUMNS; i++)
                    moveTransfer(transfers, source + "/" + i, target + "/" + i);
            } else {
                mergeGroup(groups, transfers, source, target);
            }
        }
        return result;
    }

    private static void mergeGroup(CompoundTag groups, CompoundTag transfers, String source, String target) {
        var previous = groups.getCompound(source);
        var merged = groups.getCompound(target);
        var sides = previous.getCompound("sides");
        for (String face : sides.getAllKeys()) {
            String mode = sides.getString(face);
            if (mode.equals("input") || mode.equals("both")) merged.getCompound("sides").putString(face, "input");
        }
        int columns = AutomationInventory.COLUMNS;
        var from = previous.getList("contents", Tag.TAG_COMPOUND);
        var to = merged.getList("contents", Tag.TAG_COMPOUND);
        if (from.size() != 2 * columns || to.size() != 2 * columns) return;
        int dest = 0;
        for (int i = 0; i < columns; i++) {
            String key = source + "/" + i;
            if (from.getCompound(i).isEmpty() && from.getCompound(i + columns).isEmpty() && !transfers.contains(key)) continue;
            while (dest < columns && (!to.getCompound(dest).isEmpty() || !to.getCompound(dest + columns).isEmpty()
                || transfers.contains(target + "/" + dest))) dest++;
            // The library preserves any remaining old-group contents and transfers for recovery on break.
            if (dest == columns) return;
            to.set(dest, from.set(i, new CompoundTag()));
            to.set(dest + columns, from.set(i + columns, new CompoundTag()));
            moveTransfer(transfers, key, target + "/" + dest);
            dest++;
        }
        groups.remove(source);
    }

    private static void moveTransfer(CompoundTag transfers, String from, String to) {
        if (transfers.contains(from)) {
            transfers.put(to, transfers.getCompound(from));
            transfers.remove(from);
        }
    }
}
