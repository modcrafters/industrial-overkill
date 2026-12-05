package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Locale;
import javax.xml.namespace.QName;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.item.ItemStack;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.gui.load.ScreenAttribute;
import zone.moddev.mc.lib.gui.load.ScreenTag;
import zone.moddev.mc.lib.gui.load.ScreenTags;
import zone.moddev.mc.lib.gui.model.Common;
import zone.moddev.mc.lib.gui.model.Orientation;
import zone.moddev.mc.lib.gui.model.elements.ButtonElement;
import zone.moddev.mc.lib.gui.model.elements.CustomElement;
import zone.moddev.mc.lib.gui.model.elements.EnergyGaugeElement;
import zone.moddev.mc.lib.gui.runtime.ScreenHost;
import zone.moddev.mc.lib.gui.sync.ElementSync;
import zone.moddev.mc.lib.gui.sync.SynchronizedElement;

public final class WirelessScreenElements {
    private static final String NS = "https://moddev.zone/industrial-overkill/screen";
    private WirelessScreenElements() {}

    static void register() {
        WirelessSettings.register();
        ScreenTags.GLOBAL.register(new QName(NS, "receiver-ports"),
            ScreenTag.element(Ports.class, xml -> new Ports(xml.common())).build());
        ScreenTags.GLOBAL.register(new QName(NS, "wireless-overlay"),
            ScreenTag.element(OverlayButton.class, xml -> new OverlayButton(xml.common(),
                Overlay.valueOf(xml.attribute("mode").toUpperCase(Locale.ROOT))))
                .attribute("mode", ScreenAttribute.required("xs:string")).build());
        ScreenTags.GLOBAL.register(new QName(NS, "wireless-buffer"),
            ScreenTag.element(Buffer.class, xml -> new Buffer(xml.common())).build());
    }

    public static final class Ports extends CustomElement implements SynchronizedElement {
        // Inventory is hidden. Sample each viewer separately, including changes made while the menu is open.
        public static final ElementSync<Boolean> HAS_SPARE = ElementSync.field(FarmSupplies.id("has_spare_receiver"),
            ByteBufCodecs.BOOL.cast(), 1, element -> false)
            .sample(source -> source.machine() instanceof ReceiverEntity receiver && receiver.spareSlot(source.viewer()) >= 0).immutable().build();

        Ports(Common common) { super(common, ReceiverEntity.PORTS, 54, 54, Map.of()); }

        @Override public List<ElementSync<?>> synchronizedValues() { return List.of(HAS_SPARE); }
    }

    public enum Overlay { RANGE, LINKS }

    public static final class OverlayButton extends ButtonElement {
        public final Overlay mode;

        OverlayButton(Common common, Overlay mode) {
            super(common, Optional.empty(), Optional.of(FarmSupplies.id("wireless_" + mode.name().toLowerCase(Locale.ROOT))),
                Optional.empty(), List.of(), List.of(), true);
            this.mode = mode;
        }
    }

    public static final class Buffer extends EnergyGaugeElement {
        Buffer(Common common) { super(common, Orientation.VERTICAL, 54, 0xFFE64B38); }

        @Override public List<Component> tooltip(ScreenHost host, ItemStack carried) {
            var antenna = (AntennaEntity) host;
            return List.of(Component.translatable(antenna.emitter() ? "wireless.meter" : "wireless.receiver.meter",
                antenna.getTransfer(), antenna.getTransferLimit()));
        }
    }
}
