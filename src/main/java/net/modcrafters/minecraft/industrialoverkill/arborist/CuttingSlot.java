package net.modcrafters.minecraft.industrialoverkill.arborist;

import javax.xml.namespace.QName;
import net.minecraft.world.item.Items;
import net.modcrafters.minecraft.industrialoverkill.agri.AgriBrainScreen.HintedSlot;
import zone.moddev.mc.lib.gui.load.ScreenAttribute;
import zone.moddev.mc.lib.gui.load.ScreenTag;
import zone.moddev.mc.lib.gui.load.ScreenTags;
import zone.moddev.mc.lib.gui.model.Common;

public final class CuttingSlot extends HintedSlot {
    private CuttingSlot(Common common, int index) {
        super(common, index, Items.IRON_AXE);
    }

    public static void register() {
        ScreenTags.GLOBAL.register(new QName("https://moddev.zone/industrial-overkill/screen", "cutting-slot"),
            ScreenTag.element(CuttingSlot.class, xml -> new CuttingSlot(xml.common(), xml.integer("index")))
                .attribute("index", ScreenAttribute.required("xs:nonNegativeInteger")).group("slots").build());
    }
}
