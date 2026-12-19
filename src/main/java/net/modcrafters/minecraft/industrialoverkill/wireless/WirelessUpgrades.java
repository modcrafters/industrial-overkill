package net.modcrafters.minecraft.industrialoverkill.wireless;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import zone.moddev.mc.lib.api.capabilities.EnergyBuffer;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.ItemStorage;
import zone.moddev.mc.lib.api.capabilities.Role;
import zone.moddev.mc.lib.gui.runtime.ScreenHost;
import zone.moddev.mc.lib.machine.neoforge.BaseMachine;

public final class WirelessUpgrades {
    private WirelessUpgrades() {}

    public static ItemStorage generatorSlots(TransmitterState transmitter) {
        var slots = new ItemStorage(3).role(Role.MANUAL, 0, 1, 2).limit(1, 0, 1, 2)
            .restrict(stack -> WirelessPower.radio(stack) != null, 0, 1, 2);
        var owner = transmitter.owner();
        slots.onChange(() -> {
            owner.setChanged();
            if (owner.getLevel() != null && owner.getLevel().isClientSide) return;
            int slot = radioSlot(slots);
            transmitter.installedRadio(slot < 0 ? ItemStack.EMPTY : slots.getStackInSlot(slot));
        });
        limitRadio(slots, true, null);
        return slots;
    }

    static void limitRadio(ItemStorage slots, boolean emitter, ItemStorage legacy) {
        for (int i = 0; i < slots.getSlots(); i++) {
            int target = i;
            slots.restrict(stack -> {
                var radio = WirelessPower.radio(stack);
                if (radio == null) return true;
                if (radio.direction() != (emitter ? IoMode.OUTPUT : IoMode.INPUT)
                    || legacy != null && !legacy.getStackInSlot(0).isEmpty()) return false;
                int occupied = radioSlot(slots);
                return occupied < 0 || occupied == target;
            }, i);
        }
    }

    static int radioSlot(IItemHandler slots) {
        for (int i = 0; i < slots.getSlots(); i++) {
            if (WirelessPower.radio(slots.getStackInSlot(i)) != null) return i;
        }
        return -1;
    }

    private static IItemHandlerModifiable radioInventory(ScreenHost host) {
        var legacy = host.screenInventories().get("wireless");
        return legacy != null && !legacy.getStackInSlot(0).isEmpty() ? legacy : host.screenInventory("upgrades");
    }

    public static int channelId(ScreenHost host) {
        var slots = radioInventory(host);
        int slot = radioSlot(slots);
        return slot < 0 ? -1 : WirelessPower.channel(slots.getStackInSlot(slot)).getId();
    }

    static boolean tune(ScreenHost host, DyeColor color) {
        var slots = radioInventory(host);
        int slot = radioSlot(slots);
        if (slot < 0) return false;
        var radio = slots.getStackInSlot(slot).copy();
        radio.set(WirelessPower.CHANNEL.get(), color);
        slots.setStackInSlot(slot, radio);
        return true;
    }

    public static void transmit(BaseMachine host, ItemStorage slots, EnergyBuffer energy) {
        int slot = radioSlot(slots);
        if (slot < 0) return;
        var radio = slots.getStackInSlot(slot);
        var transfer = WirelessPower.radio(radio);
        if (transfer == null || transfer.direction() != IoMode.OUTPUT) return;
        WirelessGrid.emit(host, WirelessPower.channel(radio), WirelessPower.tier(transfer), amount -> energy.extractEnergy(amount, false),
            rejected -> {
                long pending = rejected - energy.refundExtraction(rejected);
                if (pending > 0) host.screenAutomation().refund(energy, pending);
            }, () -> slots.getStackInSlot(slot) == radio);
    }
}
