package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.util.List;
import net.modcrafters.minecraft.industrialoverkill.upgrade.ConditionalUpgradeSettings;
import javax.xml.namespace.QName;
import net.minecraft.network.codec.ByteBufCodecs;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.gui.load.ScreenTag;
import zone.moddev.mc.lib.gui.load.ScreenTags;
import zone.moddev.mc.lib.gui.model.Common;
import zone.moddev.mc.lib.gui.model.Element;
import zone.moddev.mc.lib.gui.runtime.ScreenHost;
import zone.moddev.mc.lib.gui.sync.ElementStateView;
import zone.moddev.mc.lib.gui.sync.ElementSync;

/** Collapses the channel controls when the machine has no radio installed. */
public final class WirelessSettings extends ConditionalUpgradeSettings {
    public static final ElementSync<Integer> CHANNEL = ElementSync.field(FarmSupplies.id("upgrade_channel"),
        ByteBufCodecs.VAR_INT.cast(), 5, element -> -1)
        .sample(source -> WirelessUpgrades.channelId((ScreenHost) source.machine()))
        .affectsLayout().build();

    private WirelessSettings(Common common, List<Element> children) {
        super(common, 4, children);
    }

    static void register() {
        ScreenTags.GLOBAL.register(new QName("https://moddev.zone/industrial-overkill/screen", "wireless-settings"),
            ScreenTag.element(WirelessSettings.class, xml -> new WirelessSettings(xml.common(), xml.children()))
                .children("widget", 1, -1).build());
    }

    @Override
    public List<ElementSync<?>> synchronizedValues() { return List.of(CHANNEL); }

    @Override
    protected boolean installed(ElementStateView state) { return state.get(this, CHANNEL) >= 0; }
}
