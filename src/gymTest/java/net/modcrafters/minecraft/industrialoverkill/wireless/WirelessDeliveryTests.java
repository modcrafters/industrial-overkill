package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import zone.moddev.mc.lib.api.capabilities.EnergyBuffer;

@GameTestHolder("industrial_overkill_wireless")
@PrefixGameTestTemplate(false)
public final class WirelessDeliveryTests {
    @GameTest(template = "gym_empty")
    public static void onlyAcceptedEnergyCountsAsSent(GameTestHelper h) {
        var source = new EnergyBuffer(100, 100);
        source.setStored(100);
        var receiver = new EnergyBuffer(100, 100) {
            @Override public int receiveEnergy(int amount, boolean simulate) {
                return simulate ? amount : super.receiveEnergy(Math.min(amount, 7), false);
            }
        };
        int moved = WirelessGrid.deliver(source, receiver, 50, n -> h.fail("Unexpected overflow"), () -> true);
        h.assertTrue(moved == 7 && receiver.stored() == 7 && source.stored() == 93, "Return the rejected portion");
        h.assertTrue(source.extracted().intValueExact() == 7 && source.inserted().signum() == 0,
            "Refunds reverse output without reporting new input");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void disconnectDuringExtractionRefundsTheEntireOffer(GameTestHelper h) {
        var source = new EnergyBuffer(100, 100);
        var receiver = new EnergyBuffer(100, 100);
        source.setStored(100);
        var active = new AtomicBoolean(true);
        source.onChange(() -> active.set(false));
        int moved = WirelessGrid.deliver(source, receiver, 30, n -> h.fail("Unexpected overflow"), active::get);
        h.assertTrue(moved == 0 && receiver.stored() == 0 && source.stored() == 100 && source.extracted().signum() == 0,
            "Disconnection after extraction cancels delivery and reverses the output counter");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void concurrentRefillQueuesOnlyTheExcess(GameTestHelper h) {
        var source = new EnergyBuffer(100, 100);
        var receiver = new EnergyBuffer(100, 100);
        var pending = new AtomicLong();
        source.setStored(100);
        source.onChange(() -> {
            source.onChange(() -> {});
            receiver.setStored(97);
            source.insert(6, false);
        });
        int moved = WirelessGrid.deliver(source, receiver, 10, pending::addAndGet, () -> true);
        h.assertTrue(moved == 3 && receiver.stored() == 100 && source.stored() == 100, "Both buffers stay within capacity");
        h.assertTrue(source.extracted().intValueExact() == 3 && pending.get() == 3, "Only the excess needs a later refund");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void receiverCapacityBoundsExtraction(GameTestHelper h) {
        var source = new EnergyBuffer(100, 100);
        var receiver = new EnergyBuffer(3, 3);
        source.setStored(50);
        source.onChange(() -> h.assertTrue(source.stored() >= 47, "Do not extract more than the receiver offered"));
        int moved = WirelessGrid.deliver(source, receiver, 10, n -> h.fail("Unexpected overflow"), () -> true);
        h.assertTrue(moved == 3 && receiver.stored() == 3 && source.stored() == 47, "Respect receiver capacity");
        h.succeed();
    }
}
