package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.List;
import java.util.Optional;
import javax.xml.namespace.QName;
import net.minecraft.network.codec.ByteBufCodecs;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.gui.load.ScreenAttribute;
import zone.moddev.mc.lib.gui.load.ScreenTag;
import zone.moddev.mc.lib.gui.load.ScreenTags;
import zone.moddev.mc.lib.gui.model.Common;
import zone.moddev.mc.lib.gui.model.ElementSnapshot;
import zone.moddev.mc.lib.gui.runtime.ScreenHost;
import zone.moddev.mc.lib.gui.model.elements.CycleButtonElement;
import zone.moddev.mc.lib.gui.sync.ElementStateView;
import zone.moddev.mc.lib.gui.sync.ElementSync;
import zone.moddev.mc.lib.gui.sync.SynchronizedElement;

public final class ArboristModeButton extends CycleButtonElement implements SynchronizedElement {
    private static final ElementSync<Boolean> ENABLED = ElementSync.field(FarmSupplies.id("arborist_collection_enabled"),
        ByteBufCodecs.BOOL.cast(), 1, element -> false)
        .sample(source -> ((ArboristModeButton) source.element()).isCuttingMode() || ArboristProcessor.from(source.machine()).collectionEnabled()).build();

    private ArboristModeButton(Common common, String variable, List<Mode> modes) {
        super(common, variable, modes);
    }

    private boolean isCuttingMode() { return variable().name().equals("cutting"); }

    @Override
    public Optional<ElementSnapshot> snapshot(ScreenHost host) {
        var rig = ArboristProcessor.from(host);
        if (!isCuttingMode() && !rig.collectionEnabled()) {
            int value = rig.sustainable() && variable().name().equals("sap") ? 1 : 0;
            return Optional.of(new ElementSnapshot(value, modes().size() - 1));
        }
        return super.snapshot(host);
    }

    public static void register() {
        ScreenTags.GLOBAL.register(new QName("https://moddev.zone/industrial-overkill/screen", "arborist-mode"),
            ScreenTag.element(ArboristModeButton.class, xml -> new ArboristModeButton(
                xml.common(), xml.attribute("variable"), xml.children(Mode.class)))
                .attribute("variable", ScreenAttribute.required("xs:string"))
                .children(ScreenTags.name("cycle-mode"), 2, 256).build());
    }

    @Override public List<ElementSync<?>> synchronizedValues() { return List.of(ENABLED); }
    @Override public boolean enabled(ElementStateView state) { return state.get(this, ENABLED); }
}
