package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.List;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Samples the short, synchronized flight path in dock-relative coordinates. */
public final class WoodpeckerFlight {
    private static final double BLEND = .8; // fraction of one hop

    private WoodpeckerFlight() {}

    public record Motion(Vec3 center, Vec3 velocity) {}

    public static Motion sample(List<BlockPos> path, int last, double elapsedTicks,
        BiPredicate<BlockPos, BlockPos> open) {
        double time = elapsedTicks / ArboristProcessor.HOP_TICKS;
        var center = Vec3.atCenterOf(path.get(1));
        var velocity = Vec3.ZERO;
        for (int end = 1; end <= last; end++) {
            // The first edge leads INTO the departure cell and starts one hop earlier.
            double t = time - (end - 2);
            if (t <= 0) break;
            var from = path.get(end - 1);
            var to = path.get(end);
            if (from.equals(to) || end == 1 && t >= 1 + BLEND) continue;
            if (!open.test(from, to)) {
                if (end == 1) continue;
                break;
            }
            var direction = Vec3.atLowerCornerOf(to.subtract(from));
            // Average the piecewise-linear path over the last BLEND hops. Straight
            // legs retain cruising speed, and adjacent legs share a continuous tangent.
            double progress = t >= 1 + BLEND ? 1 : (integral(t) - integral(t - BLEND)) / BLEND;
            center = center.add(direction.scale(end == 1 ? progress - 1 : progress));
            double speed = (Math.clamp(t, 0, 1) - Math.clamp(t - BLEND, 0, 1)) / BLEND;
            velocity = velocity.add(direction.scale(speed));
        }
        return new Motion(center, velocity);
    }

    // Integral of a unit-speed hop clamped to its two endpoints.
    private static double integral(double t) {
        if (t <= 0) return 0;
        return t < 1 ? .5 * t * t : t - .5;
    }
}
