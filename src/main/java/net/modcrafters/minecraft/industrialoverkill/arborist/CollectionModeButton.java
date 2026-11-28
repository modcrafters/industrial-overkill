package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.List;
import javax.xml.namespace.QName;
import net.minecraft.network.codec.ByteBufCodecs;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.gui.load.ScreenAttribute;
import zone.moddev.mc.lib.gui.load.ScreenTag;
import zone.moddev.mc.lib.gui.load.ScreenTags;
import zone.moddev.mc.lib.gui.model.Common;
import zone.moddev.mc.lib.gui.model.elements.CycleButtonElement;
import zone.moddev.mc.lib.gui.sync.ElementStateView;
import zone.moddev.mc.lib.gui.sync.ElementSync;
import zone.moddev.mc.lib.gui.sync.SynchronizedElement;

public final class CollectionModeButton extends CycleButtonElement implements SynchronizedElement {
    private static final ElementSync<Boolean> ENABLED = ElementSync.field(FarmSupplies.id("arborist_collection_enabled"),
        ByteBufCodecs.BOOL.cast(), 1, element -> false)
        .sample(source -> ArboristProcessor.from(source.machine()).collectionEnabled()).build();

    private CollectionModeButton(Common common, String variable, List<Mode> modes) {
        super(common, variable, modes);
    }

    public static void register() {
        ScreenTags.GLOBAL.register(new QName("https://moddev.zone/industrial-overkill/screen", "collection-mode"),
            ScreenTag.element(CollectionModeButton.class, xml -> new CollectionModeButton(
                xml.common(), xml.attribute("variable"), xml.children(Mode.class)))
                .attribute("variable", ScreenAttribute.required("xs:string"))
                .children(ScreenTags.name("cycle-mode"), 2, 256).build());
    }

    @Override public List<ElementSync<?>> synchronizedValues() { return List.of(ENABLED); }
    @Override public boolean enabled(ElementStateView state) { return state.get(this, ENABLED); }
}
