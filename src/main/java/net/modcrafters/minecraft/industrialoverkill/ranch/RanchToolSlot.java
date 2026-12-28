package net.modcrafters.minecraft.industrialoverkill.ranch;

import java.util.Locale;
import java.util.Optional;

import javax.xml.namespace.QName;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.modcrafters.minecraft.industrialoverkill.courier.CritterCourierProcessor;
import zone.moddev.mc.lib.gui.load.ScreenAttribute;
import zone.moddev.mc.lib.gui.load.ScreenTag;
import zone.moddev.mc.lib.gui.load.ScreenTags;
import zone.moddev.mc.lib.gui.model.Common;
import zone.moddev.mc.lib.gui.model.SlotKind;
import zone.moddev.mc.lib.gui.model.SlotSize;
import zone.moddev.mc.lib.gui.model.elements.ConditionalItemSlot;
import zone.moddev.mc.lib.machine.feature.ProcessorMachine;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;

/** An ordinary tool slot with a synchronized indication of its add-on requirement. */
public final class RanchToolSlot extends ConditionalItemSlot {
    private final RanchTool tool;

    private RanchToolSlot(Common common, RanchTool tool) {
        super(common, tool.slot, SlotKind.NORMAL, Appearance.standard(SlotSize.NORMAL, Optional.empty(), Optional.empty()),
            tool.addon == null, Component.translatable("ranch.slot_disabled").withStyle(ChatFormatting.RED));
        this.tool = tool;
    }

    static void register() {
        ScreenTags.GLOBAL.register(new QName("https://moddev.zone/industrial-overkill/screen", "tool-slot"),
            ScreenTag.element(RanchToolSlot.class, xml -> new RanchToolSlot(xml.common(),
                RanchTool.valueOf(xml.attribute("tool").toUpperCase(Locale.ROOT))))
                .attribute("tool", ScreenAttribute.required("xs:string")).group("slots").build());
    }

    @Override
    protected boolean enabledOn(Object host) {
        return tool.addon == null || host instanceof ProcessorMachine machine && RanchClientState.installed(machine, tool.addon);
    }

    @Override
    public ItemStack sample() {
        return switch (tool) {
            case SHEARS -> Items.SHEARS.getDefaultInstance();
            case BUCKET -> Items.BUCKET.getDefaultInstance();
            case COURIER -> new ItemStack(MachineContent.item(CritterCourierProcessor.ID));
        };
    }
}
