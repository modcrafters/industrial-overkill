package net.modcrafters.minecraft.industrialoverkill.client;

import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.inventory.tooltip.BelowOrAboveWidgetTooltipPositioner;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.modcrafters.minecraft.industrialoverkill.wireless.ReceiverEntity;
import net.modcrafters.minecraft.industrialoverkill.wireless.ReceiverEntity.PortAction;
import net.modcrafters.minecraft.industrialoverkill.wireless.WirelessPower;
import net.modcrafters.minecraft.industrialoverkill.wireless.WirelessScreenElements;
import org.lwjgl.glfw.GLFW;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.gui.client.ElementDrawing;
import zone.moddev.mc.lib.gui.client.WidgetAccess;
import zone.moddev.mc.lib.gui.client.WidgetInstance;
import zone.moddev.mc.lib.gui.layout.AutomationLayout;
import zone.moddev.mc.lib.gui.layout.Rect;
import zone.moddev.mc.lib.gui.runtime.MachineMenu;

final class ReceiverPorts implements WidgetInstance {
    private static final RelativeFace[] FACES = RelativeFace.values();
    private static final Rect GRID_ORIGIN = AutomationLayout.face(RelativeFace.LEFT.ordinal());
    private static final int GRID_TOP = AutomationLayout.face(RelativeFace.TOP.ordinal()).y();
    private final WidgetAccess access;
    private int cursor = -1;
    private boolean keyboardFocus;

    ReceiverPorts(WidgetAccess access) { this.access = access; }

    private MachineMenu menu() {
        var player = Minecraft.getInstance().player;
        return player != null && player.containerMenu instanceof MachineMenu machine ? machine : null;
    }

    private boolean hasSpare() {
        var menu = menu();
        return menu != null && menu.elementStates().get(access.element(), WirelessScreenElements.Ports.HAS_SPARE);
    }

    private int state() { return access.value() instanceof Number n ? n.intValue() : 0; }
    private PortAction action(Direction side) { return ReceiverEntity.portAction(state(), side, hasSpare()); }

    private Rect gridCell(RelativeFace face) {
        return AutomationLayout.face(face.ordinal()).offset(access.bounds().x() - GRID_ORIGIN.x(), access.bounds().y() - GRID_TOP);
    }

    private Rect faceBounds(int index) {
        var face = FACES[index];
        if (face == RelativeFace.BACK) {
            var left = gridCell(RelativeFace.LEFT);
            return left.offset(0, left.height());
        }
        return gridCell(face);
    }

    // The count occupies the drawer's usual back-face cell. The back face is mirrored to the free bottom-left cell.
    private Rect countSlot() { return gridCell(RelativeFace.BACK); }

    private int indexAt(double x, double y) {
        for (int i = 0; i < FACES.length; i++)
            if (faceBounds(i).contains(x, y)) return i;
        return -1;
    }

    // The junction has no horizontal facing property. MMDLib uses north as its front.
    private static Direction side(int index) { return FACES[index].toWorld(Direction.NORTH); }

    private BlockState neighbour(Direction side) {
        var menu = menu();
        if (menu == null) return null;
        var level = menu.blockEntity.getLevel();
        var pos = menu.blockEntity.getBlockPos().relative(side);
        return level != null && level.hasChunkAt(pos) ? level.getBlockState(pos) : null;
    }

    private void select(int index) {
        if (access.value() == null || access.pending()) return;
        var side = side(index);
        var action = action(side);
        if (action == PortAction.MISSING_RECEIVER) return;
        int request = side.get3DDataValue();
        if (action != PortAction.DISCONNECT) request |= ReceiverEntity.CONNECT;
        access.submit(ReceiverEntity.SET_PORT, request);
    }

    @Override public boolean focusable() { return true; }
    @Override public void setFocused(boolean focused) {
        keyboardFocus = focused;
        if (!focused) cursor = -1;
        else if (cursor < 0) cursor = RelativeFace.FRONT.ordinal();
    }

    @Override public Click mouseClicked(double x, double y, int button) {
        int index = indexAt(x, y);
        if (button != 0 || index < 0) return Click.PASS;
        keyboardFocus = false;
        cursor = index;
        select(index);
        return Click.CONSUME;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (cursor < 0) return false;
        keyboardFocus = true;
        switch (key) {
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_UP -> cursor = Math.floorMod(cursor - 1, FACES.length);
            case GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_DOWN -> cursor = (cursor + 1) % FACES.length;
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_SPACE -> select(cursor);
            default -> { return false; }
        }
        return true;
    }

    @Override public List<Component> tooltip(int x, int y) {
        if (countSlot().contains(x, y))
            return List.of(Component.translatable("wireless.receivers.required", ReceiverEntity.receiversNeeded(state())),
                Component.translatable("wireless.receivers.included"));
        int index = indexAt(x, y);
        if (index < 0) return List.of();
        var side = side(index);
        var block = neighbour(side);
        var rows = new ArrayList<Component>();
        rows.add(Component.translatable("wireless.face." + side.getName()));
        rows.add(block == null ? Component.translatable("screen.mmdlib.automation.unloaded") :
            block.isAir() ? Component.translatable("screen.mmdlib.automation.empty") : block.getBlock().getName());
        var action = action(side);
        if (action == PortAction.DISCONNECT) {
            if ((state() & (1 << (6 + side.get3DDataValue()))) == 0) rows.add(Component.translatable("wireless.waiting_machine"));
            rows.add(Component.translatable("wireless.disconnect"));
        } else if (action == PortAction.MISSING_RECEIVER) {
            rows.add(Component.translatable("wireless.receivers.missing").withStyle(ChatFormatting.RED));
        } else {
            rows.add(Component.translatable(action == PortAction.CONNECT_INCLUDED ? "wireless.connect" : "wireless.add_receiver"));
        }
        return rows;
    }

    @Override public void render(Context context) {
        var g = context.graphics();
        var font = Minecraft.getInstance().font;
        int hovered = indexAt(context.mouseX(), context.mouseY());
        for (int i = 0; i < FACES.length; i++) {
            var r = faceBounds(i);
            var side = side(i);
            var action = action(side);
            boolean wired = action == PortAction.DISCONNECT;
            boolean blocked = action == PortAction.MISSING_RECEIVER;
            g.fill(r.x(), r.y(), r.right(), r.bottom(), wired ? 0xffa88b6c : 0xff8b8b8b);
            drawNeighbour(g, r, neighbour(side));
            g.pose().pushPose();
            g.pose().translate(0, 0, 200);
            boolean pointed = i == hovered || (keyboardFocus && i == cursor);
            if (blocked) g.fill(r.x(), r.y(), r.right(), r.bottom(), 0x209e9e9e);
            int border = blocked ? (pointed ? 0xffba7474 : 0xff827777)
                : wired ? 0xffff8a00 : pointed ? 0xffffdf82 : 0xff555555;
            g.renderOutline(r.x(), r.y(), r.width(), r.height(), border);
            if (wired) ElementDrawing.sprite(g, "side_mode_output", new Rect(r.right() - 8, r.bottom() - 8, 7, 7));
            g.pose().popPose();
        }

        var slot = countSlot();
        ElementDrawing.sprite(g, "slot", slot);
        var menu = menu();
        if (menu == null || !(menu.blockEntity instanceof ReceiverEntity receiver)) return;
        var stack = new ItemStack(receiver.getBlockState().getBlock(), ReceiverEntity.receiversNeeded(state()));
        stack.set(WirelessPower.CHANNEL.get(), receiver.channel());
        g.renderItem(stack, slot.x() + 1, slot.y() + 1);
        g.renderItemDecorations(font, stack, slot.x() + 1, slot.y() + 1, Integer.toString(stack.getCount()));
        // Mouse users see the reason on the blocked face's tooltip. Also expose it for keyboard navigation.
        var screen = Minecraft.getInstance().screen;
        if (screen != null && keyboardFocus && cursor >= 0 && !context.hovered() && action(side(cursor)) == PortAction.MISSING_RECEIVER) {
            var face = faceBounds(cursor);
            var anchor = new ScreenRectangle(face.x(), face.y(), face.width(), face.height());
            var warning = Component.translatable("wireless.receivers.missing").withStyle(ChatFormatting.RED);
            screen.setTooltipForNextRenderPass(List.of(warning.getVisualOrderText()), new BelowOrAboveWidgetTooltipPositioner(anchor), false);
        }
    }

    private static void drawNeighbour(GuiGraphics g, Rect r, BlockState state) {
        if (state == null || state.isAir()) return;
        var pose = g.pose();
        g.flush();
        pose.pushPose();
        try {
            pose.translate(r.x() + 9, r.y() + 9, 150);
            pose.scale(7.5f, -7.5f, 7.5f);
            pose.mulPose(Axis.XP.rotationDegrees(30));
            pose.mulPose(Axis.YP.rotationDegrees(225));
            pose.translate(-.5, -.5, -.5);
            Minecraft.getInstance().getBlockRenderer().renderSingleBlock(state, pose, g.bufferSource(),
                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            g.flush();
        } finally {
            pose.popPose();
        }
    }
}
