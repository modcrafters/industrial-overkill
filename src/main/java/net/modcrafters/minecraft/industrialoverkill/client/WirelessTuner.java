package net.modcrafters.minecraft.industrialoverkill.client;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;
import net.modcrafters.minecraft.industrialoverkill.wireless.AntennaEntity;
import net.modcrafters.minecraft.industrialoverkill.wireless.WirelessSettings;
import zone.moddev.mc.lib.gui.runtime.MachineMenu;
import org.lwjgl.glfw.GLFW;
import zone.moddev.mc.lib.gui.client.WidgetAccess;
import zone.moddev.mc.lib.gui.client.WidgetInstance;

/** Shared swatches for placed antennas and installed upgrades. */
final class WirelessTuner implements WidgetInstance {
    private static final DyeColor[] PALETTE = {
        DyeColor.WHITE, DyeColor.LIGHT_GRAY, DyeColor.GRAY, DyeColor.BLACK,
        DyeColor.BROWN, DyeColor.RED, DyeColor.ORANGE, DyeColor.YELLOW,
        DyeColor.LIME, DyeColor.GREEN, DyeColor.CYAN, DyeColor.LIGHT_BLUE,
        DyeColor.BLUE, DyeColor.PURPLE, DyeColor.MAGENTA, DyeColor.PINK
    };
    private static final int CELL = 18, COLUMNS = 4;
    private final WidgetAccess access;
    private int cursor = -1;

    WirelessTuner(WidgetAccess access) { this.access = access; }

    @Override public boolean focusable() { return true; }

    private DyeColor selected() {
        if (access.value() instanceof Number channel) return DyeColor.byId(channel.intValue());
        var player = Minecraft.getInstance().player;
        if (player == null || !(player.containerMenu instanceof MachineMenu menu)) return null;
        int id = menu.bound.screen().find("wireless_settings")
            .map(settings -> menu.elementStates().get(settings, WirelessSettings.CHANNEL)).orElse(-1);
        return id < 0 ? null : DyeColor.byId(id);
    }

    @Override public void setFocused(boolean focused) {
        var dye = selected();
        cursor = focused && dye != null ? List.of(PALETTE).indexOf(dye) : -1;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (cursor < 0) return false;
        switch (key) {
            case GLFW.GLFW_KEY_LEFT -> cursor = (cursor + 15) % 16;
            case GLFW.GLFW_KEY_RIGHT -> cursor = (cursor + 1) % 16;
            case GLFW.GLFW_KEY_UP -> cursor = Math.floorMod(cursor - COLUMNS, PALETTE.length);
            case GLFW.GLFW_KEY_DOWN -> cursor = (cursor + COLUMNS) % PALETTE.length;
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_SPACE -> access.submit(AntennaEntity.SELECT_CHANNEL, PALETTE[cursor].getId());
            default -> { return false; }
        }
        return true;
    }

    private DyeColor at(double mouseX, double mouseY) {
        double x = mouseX - access.bounds().x(), y = mouseY - access.bounds().y();
        if (x < 0 || x >= COLUMNS * CELL || y < 0 || y >= PALETTE.length / COLUMNS * CELL) return null;
        return PALETTE[(int) y / CELL * COLUMNS + (int) x / CELL];
    }

    @Override public Click mouseClicked(double x, double y, int button) {
        var dye = at(x, y);
        if (button != 0 || dye == null) return Click.PASS;
        cursor = List.of(PALETTE).indexOf(dye);
        access.submit(AntennaEntity.SELECT_CHANNEL, dye.getId());
        return Click.CONSUME;
    }

    static Component channelTooltip(DyeColor dye) {
        return Component.translatable("wireless.channel.tooltip", Component.translatable("color.minecraft." + dye.getName()));
    }

    @Override public List<Component> tooltip(int x, int y) {
        var dye = at(x, y);
        return dye == null ? List.of() : List.of(channelTooltip(dye));
    }

    @Override public void render(Context context) {
        var graphics = context.graphics();
        var font = Minecraft.getInstance().font;
        int left = context.bounds().x(), top = context.bounds().y();
        var selected = selected();
        var hovered = at(context.mouseX(), context.mouseY());
        for (int i = 0; i < PALETTE.length; i++) {
            var dye = PALETTE[i];
            int x = left + i % COLUMNS * CELL, y = top + i / COLUMNS * CELL;
            graphics.fill(x, y, x + 16, y + 16, i == cursor || dye == hovered ? 0xffffdd88 : dye == selected ? -1 : 0xff555568);
            graphics.fill(x + 2, y + 2, x + 14, y + 14, dye.getTextureDiffuseColor() | 0xff000000);
            if (dye == selected) graphics.drawString(font, "✓", x + 4, y + 4, -1, true);
        }
    }
}
