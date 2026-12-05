package net.modcrafters.minecraft.industrialoverkill.client;

/** Runs without Minecraft or a graphics context, and before the client fixture starts. */
public final class PipeCargoLodTest {
    public static void main(String[] args) {
        var levels = PipeCargoLod.values();
        int[] limits = {8, 24, 40, 64};
        for (int i = 0; i < limits.length; i++) {
            int limit = limits[i];
            var near = levels[i];
            var far = levels[i + 1];
            check(limit - .01, null, near);
            check(limit, null, far);
            double outward = limit == 64 ? 64 : limit + .5;
            check(outward - .01, near, near);
            check(outward, near, far);
            check(outward - 1, far, far);
            check(outward - 1.01, far, near);
        }
        check(80, PipeCargoLod.MODEL, PipeCargoLod.HIDDEN);
        check(2, PipeCargoLod.HIDDEN, PipeCargoLod.MODEL);
    }

    private static void check(double distance, PipeCargoLod previous, PipeCargoLod expected) {
        var actual = PipeCargoLod.select(distance * distance, previous);
        if (actual != expected) throw new AssertionError(previous + " at " + distance + " gave " + actual + ", expected " + expected);
    }
}
