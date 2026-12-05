package net.modcrafters.minecraft.industrialoverkill.upgrade;

import java.util.List;
import java.util.function.Function;
import zone.moddev.mc.lib.gui.layout.LayoutContext;
import zone.moddev.mc.lib.gui.layout.TextMeasure;
import zone.moddev.mc.lib.gui.model.Align;
import zone.moddev.mc.lib.gui.model.Common;
import zone.moddev.mc.lib.gui.model.Element;
import zone.moddev.mc.lib.gui.model.containers.BoxElement;
import zone.moddev.mc.lib.gui.model.containers.SelectiveContainer;
import zone.moddev.mc.lib.gui.sync.ElementStateView;
import zone.moddev.mc.lib.gui.sync.SynchronizedElement;

public abstract class ConditionalUpgradeSettings extends BoxElement implements SynchronizedElement, SelectiveContainer {
    private static Function<Element, ElementStateView> openMenuState = element -> ElementStateView.DEFAULTS;

    protected ConditionalUpgradeSettings(Common common, int padding, List<Element> children) {
        super(common, true, padding, 2, Align.CENTER, children);
    }

    public static void setClientStateSource(Function<Element, ElementStateView> source) { openMenuState = source; }

    protected abstract boolean installed(ElementStateView state);

    @Override public boolean childVisible(Element child, ElementStateView state) { return installed(state); }

    @Override public int[] measure(TextMeasure text) {
        // MMDLib passes a LayoutContext for slot positioning, but only a font measure for the drawer background.
        var state = text instanceof LayoutContext layout ? layout.state() : openMenuState.apply(this);
        return installed(state) ? super.measure(text) : new int[]{0, 0};
    }
}
