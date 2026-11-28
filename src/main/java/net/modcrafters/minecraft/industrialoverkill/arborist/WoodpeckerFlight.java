package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.List;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Samples straight flights between the synchronized route waypoints. */
public final class WoodpeckerFlight {
    private WoodpeckerFlight() {}

    public record Motion(Vec3 center, Vec3 velocity) {}

    static int duration(BlockPos from, BlockPos to) {
        return Math.max(1, (int)Math.ceil(Math.sqrt(from.distSqr(to)) * ArboristProcessor.HOP_TICKS));
    }

    public static Motion sample(List<BlockPos> path, int last, double elapsedTicks,
        BiPredicate<BlockPos, BlockPos> open) {
        var center = Vec3.atCenterOf(path.get(1));
        double elapsed = Math.max(0, elapsedTicks);
        for (int i = 2; i <= last; i++) {
            var from = path.get(i - 1);
            var to = path.get(i);
            if (from.equals(to) || !open.test(from, to)) break;
            var end = Vec3.atCenterOf(to);
            int ticks = duration(from, to);
            if (elapsed < ticks)
                return new Motion(center.lerp(end, elapsed / ticks), end.subtract(center).scale(1.0 / ticks));
            center = end;
            elapsed -= ticks;
        }
        return new Motion(center, Vec3.ZERO);
    }
}
