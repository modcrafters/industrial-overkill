package net.modcrafters.minecraft.industrialoverkill.wireless;

public enum WirelessTier {
    I(8, 128),
    II(16, 512),
    III(32, 2048);

    public final int range;
    public final int rate;

    WirelessTier(int range, int rate) {
        this.range = range;
        this.rate = rate;
    }

    public int bufferCapacity() { return 10 * rate; }
}
