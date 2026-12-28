package net.modcrafters.minecraft.industrialoverkill.client;

import zone.moddev.mc.lib.gui.client.RecipeFluidRenderer;

import zone.moddev.mc.lib.gui.client.FaceConfigRenderer;

import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.logistics.CollarMenu;
import net.modcrafters.minecraft.industrialoverkill.logistics.LogisticsPipeBlock;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.gui.client.ColourButtonBar;
import zone.moddev.mc.lib.gui.client.ElementDrawing;
import zone.moddev.mc.lib.gui.client.AddonDialog;
import zone.moddev.mc.lib.gui.client.MachineScreen;
import zone.moddev.mc.lib.gui.client.WidgetAccess;
import zone.moddev.mc.lib.gui.client.WidgetInstance;
import zone.moddev.mc.lib.gui.client.WidgetRenderers;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.gui.layout.AutomationLayout;
import zone.moddev.mc.lib.gui.layout.Rect;

/** Just the editor inside the machine body. MMDLib owns the screen, inventory and drawers. */
@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, value = Dist.CLIENT)
public final class CollarEditor implements WidgetInstance {
    private static final Rect LOWER = new Rect(0, 69, 18, 18);
    private static final Rect HIGHER = new Rect(68, 69, 18, 18);
    private static final int TEXT = 0xff404040;
    private final WidgetAccess access;
    private ColourButtonBar<Integer> resources;
    private Component hover;
    private final FaceConfigRenderer faces = new FaceConfigRenderer();
    private List<Component> faceTip = List.of();
    private final net.minecraft.world.item.ItemStack blocker = CollarMenu.blockerIcon();
    private Direction renderedSide;
    private static final Direction[] SIDES = Direction.values();

    private static Rect face(Direction side) {
        // A pipe has no facing. South is front, so west stays on the left.
        var face = RelativeFace.of(Direction.SOUTH, side);
        var origin = AutomationLayout.face(RelativeFace.TOP.ordinal());
        return AutomationLayout.face(face.ordinal()).offset(18 - origin.x(), -origin.y());
    }

    @SubscribeEvent
    public static void pipeModels(net.neoforged.neoforge.client.event.ModelEvent.ModifyBakingResult event) {
        EnergyPipeModel.install(event);
    }

    @SubscribeEvent
    public static void pipeTextures(net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent event) {
        if (event.getAtlas().location().equals(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS))
            PipeCargoRenderer.clearTextures();
    }

    @SubscribeEvent
    public static void screens(RegisterMenuScreensEvent event) {
        event.register(LogisticsPipeBlock.MENU.get(), MachineScreen::new);
    }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            WidgetRenderers.GLOBAL.registerInteractive(CollarMenu.EDITOR, CollarEditor::new);
            PipeCargoRenderer.register();
        });
    }

    private CollarEditor(WidgetAccess access) { this.access = access; }

    private CollarMenu menu() {
        var player = Minecraft.getInstance().player;
        return player != null && player.containerMenu instanceof CollarMenu collar ? collar : null;
    }

    private void send(int action) {
        access.submit(CollarMenu.CONFIGURE, (action << 3) | renderedSide.ordinal());
    }

    @Override
    public void render(Context context) {
        var menu = menu();
        if (menu == null) return;
        int x = context.bounds().x(), y = context.bounds().y();
        var g = context.graphics();
        var font = Minecraft.getInstance().font;
        var level = menu.blockEntity.getLevel();
        var pos = menu.blockEntity.getBlockPos();
        boolean connected = menu.connected(menu.side());
        if (connected) {
            var name = level.getBlockState(pos.relative(menu.side())).getBlock().getName();
            var owner = Component.translatable(menu.shared() ? "io.collar.shared" : "io.collar.local",
                Component.translatable("wireless.face." + menu.side().getSerializedName()));
            g.drawString(font, font.substrByWidth(name, 122).getString(), x + 62, y, TEXT, false);
            g.drawString(font, font.substrByWidth(owner, 122).getString(), x + 62, y + 11, 0xff555555, false);

            if (resources == null || renderedSide != menu.side()) {
                renderedSide = menu.side();
                var entries = IntStream.range(0, menu.groups().size())
                    .mapToObj(i -> new ColourButtonBar.Entry<>(i, menu.groups().get(i).colour())).toList();
                resources = new ColourButtonBar<>(entries, i -> send(CollarMenu.SELECT + i));
            }
            resources.layout(new Rect(x + 62, y + 25, 122, 14), menu.selected());
            hover = resources.render(g, context.mouseX(), context.mouseY(), true)
                .map(i -> menu.groups().get(i).name()).orElse(null);
            g.drawString(font, font.substrByWidth(menu.group().name(), 122).getString(), x + 62, y + 44, TEXT, false);
        } else {
            hover = null;
            g.drawString(font, level.getBlockState(pos).getBlock().getName(), x + 62, y, TEXT, false);
            g.drawWordWrap(font, Component.translatable("io.collar.transit"), x + 62, y + 14, 122, 0xff555555);
        }
        faceTip = List.of();
        for (var side : SIDES) {
            var r = face(side).offset(x, y);
            var other = pos.relative(side);
            var neighbor = level.hasChunkAt(other) ? level.getBlockState(other) : null;
            boolean pipe = neighbor != null && neighbor.getBlock() instanceof LogisticsPipeBlock;
            boolean localCap = menu.blocked(side);
            boolean remoteCap = pipe && LogisticsPipeBlock.connection(neighbor, side.getOpposite())
                == LogisticsPipeBlock.Connection.BLOCKED;
            boolean linked = pipe && menu.linked(side);
            if (localCap || remoteCap) {
                g.fill(r.x(), r.y(), r.right(), r.bottom(), 0xff705852);
                g.renderOutline(r.x(), r.y(), r.width(), r.height(), 0xffdf8842);
                g.renderItem(blocker, r.x() + 1, r.y() + 1);
            } else if (pipe) {
                g.fill(r.x(), r.y(), r.right(), r.bottom(), 0xff8b8b8b);
                g.renderOutline(r.x(), r.y(), r.width(), r.height(), linked ? 0xff52d9ef : 0xff555555);
                faces.drawNeighbour(g, r, neighbor, !linked);
            } else if (!menu.available(side)) {
                FaceConfigRenderer.unavailable(g, r);
            } else {
                var mode = menu.mode(side);
                faces.draw(g, r, neighbor, mode.canInsert(), mode.canExtract());
            }
            if (r.contains(context.mouseX(), context.mouseY())) {
                var direction = Component.translatable("wireless.face." + side.getSerializedName());
                var block = neighbor == null ? Component.translatable("screen.mmdlib.automation.unloaded")
                    : neighbor.isAir() ? Component.translatable("screen.mmdlib.automation.empty") : neighbor.getBlock().getName();
                var label = Component.translatable("io.collar.face", direction, block);
                if (localCap || remoteCap) {
                    faceTip = List.of(label, Component.translatable(localCap ? "io.collar.blocked" : "io.collar.blocked_neighbor"));
                    continue;
                }
                if (pipe) {
                    faceTip = List.of(label, Component.translatable(linked ? "io.collar.unlink" : "io.collar.link"));
                    continue;
                }
                var mode = Component.translatable(menu.available(side)
                    ? "screen.mmdlib.mode." + menu.mode(side).getSerializedName() : "screen.mmdlib.face.unavailable");
                faceTip = menu.connected(side) ? List.of(label, menu.group(side).name(), mode,
                    Component.translatable("io.collar.face_help")) : List.of(label, mode);
            }
        }
        if (connected) {
            var selected = face(menu.side()).offset(x, y);
            g.pose().pushPose();
            g.pose().translate(0, 0, 210);
            g.renderOutline(selected.x() - 1, selected.y() - 1, selected.width() + 2, selected.height() + 2, 0xffeeeeee);
            g.pose().popPose();
            g.drawString(font, Component.translatable("io.collar.priority"), x, y + 57, TEXT, false);
            button(context, LOWER, Component.literal("-"), menu.priority() > -99);
            button(context, HIGHER, Component.literal("+"), menu.priority() < 99);
            var value = Integer.toString(menu.priority());
            g.drawString(font, value, x + 43 - font.width(value) / 2, y + 74, TEXT, false);
        }
        g.drawString(font, Component.translatable("io.collar.stuck"), x, y + 92, TEXT, false);
        for (int i = 0; i < CollarMenu.STUCK_SLOTS; i++) {
            var frame = CollarMenu.stuckFrame(i).offset(x, y);
            ElementDrawing.sprite(g, "slot", frame);
            var fluid = menu.stuckFluid(i);
            if (fluid.isEmpty()) continue;
            int left = frame.x() + 3, top = frame.y() + 2;
            g.fill(left, top, left + 12, top + 14, 0xff304350);
            g.fill(left + 1, top + 1, left + 11, top + 13, 0xffa3b7bf);
            RecipeFluidRenderer.draw(g, left + 1, top + 2, 10, 10, fluid, 1f);
            g.renderOutline(left, top + 1, 12, 12, 0xff83e5f8);
            g.fill(left + 2, top + 3, left + 3, top + 7, 0xaaffffff);
            if (frame.contains(context.mouseX(), context.mouseY()))
                faceTip = List.of(Component.translatable("screen.mmdlib.tank.contents", fluid.getAmount(), fluid.getHoverName()),
                    Component.translatable("io.collar.fill_help"));
        }
        if (menu.moreStuck() > 0)
            g.drawString(font, "+ " + menu.moreStuck(), x + 61, y + 108, TEXT, false);
        if (new Rect(x, y + 91, 97, 10).contains(context.mouseX(), context.mouseY())
            || new Rect(x + 60, y + 103, 37, 18).contains(context.mouseX(), context.mouseY()))
            hover = Component.translatable("io.collar.stuck_help");

        if (!connected || !menu.addons()) return;
        g.drawString(font, Component.translatable("io.collar.addons"), x + 98, y + 57, TEXT, false);
        for (int i = 0; i < AutomationInventory.SLOTS_PER_GROUP; i++) {
            var slot = menu.module(i);
            if (!slot.isActive()) continue;
            var frame = CollarMenu.frame(i).offset(x, y);
            ElementDrawing.sprite(g, "slot", frame);
            if (i >= AutomationInventory.COLUMNS)
                g.fill(frame.x() + 6, frame.y() - 4, frame.x() + 7, frame.y(), 0xff425878);
            var button = menu.addonButton(i);
            if (button != null) {
                var config = AddonDialog.buttonBelow(frame);
                AddonDialog.drawButton(g, config, context.mouseX(), context.mouseY(), button.colour());
                if (config.contains(context.mouseX(), context.mouseY()))
                    hover = button.tooltip();
            }
            if (!slot.hasItem() && frame.contains(context.mouseX(), context.mouseY()))
                hover = Component.translatable(i < AutomationInventory.COLUMNS ? "io.collar.addons" : "io.collar.filters");
        }
    }

    private void button(Context context, Rect local, Component text, boolean enabled) {
        var r = local.offset(context.bounds().x(), context.bounds().y());
        boolean over = r.contains(context.mouseX(), context.mouseY());
        if (over) hover = Component.translatable("io.collar.priority_help");
        ElementDrawing.sprite(context.graphics(), over && enabled ? "button_flat_highlighted" : "button_flat", r);
        context.graphics().drawCenteredString(Minecraft.getInstance().font, text, r.x() + r.width() / 2,
            r.y() + (r.height() - 8) / 2, enabled ? 0xffffffff : 0xffaaaaaa);
    }

    @Override public List<Component> tooltip(int x, int y) {
        return !faceTip.isEmpty() ? faceTip : hover == null ? List.of() : List.of(hover);
    }

    @Override
    public Click mouseClicked(double mouseX, double mouseY, int button) {
        var menu = menu();
        if (menu == null || (button != 0 && button != 1)) return Click.PASS;
        double x = mouseX - access.bounds().x(), y = mouseY - access.bounds().y();
        for (int i = 0; i < CollarMenu.STUCK_SLOTS; i++) {
            if (!CollarMenu.stuckFrame(i).contains(x, y) || menu.stuckFluid(i).isEmpty()) continue;
            if (!menu.getCarried().isEmpty()) access.submit(CollarMenu.FILL, menu.tankShipment(i));
            return Click.CONSUME;
        }
        for (var side : SIDES) {
            if (!face(side).contains(x, y)) continue;
            if (menu.blocked(side)) return Click.CONSUME;
            if (menu.pipeNeighbor(side)) {
                var neighbor = menu.blockEntity.getLevel().getBlockState(menu.blockEntity.getBlockPos().relative(side));
                if (LogisticsPipeBlock.connection(neighbor, side.getOpposite()) == LogisticsPipeBlock.Connection.BLOCKED)
                    return Click.CONSUME;
                access.submit(CollarMenu.LINK, side.ordinal() * 2 + (menu.linked(side) ? 0 : 1));
                return Click.CONSUME;
            }
            if (renderedSide != menu.side()) return Click.PASS;
            if (side != menu.side() && menu.connected(side)) send(CollarMenu.selectFace(side));
            else if (side == menu.side() && menu.available() && menu.group().sides().configurable())
                send((button == 1 ? CollarMenu.REVERSE : CollarMenu.CYCLE) + menu.mode().ordinal());
            return Click.CONSUME;
        }
        if (button != 0 || renderedSide != menu.side()) return Click.PASS;
        if (menu.connected(menu.side()) && menu.addons()) {
            for (int local = 0; local < AutomationInventory.SLOTS_PER_GROUP; local++) {
                var slot = menu.module(local);
                if (menu.addonButton(local) != null
                    && AddonDialog.buttonBelow(CollarMenu.frame(local)).contains(x, y)) {
                    access.submit(CollarMenu.OPEN_ADDON, slot.index);
                    return Click.CONSUME;
                }
            }
        }
        if (resources != null && resources.click(mouseX, mouseY)) return Click.CONSUME;
        if (LOWER.contains(x, y) && menu.priority() > -99) send(CollarMenu.LOWER);
        else if (HIGHER.contains(x, y) && menu.priority() < 99) send(CollarMenu.HIGHER);
        else return Click.PASS;
        return Click.CONSUME;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        return resources != null && resources.scroll(x, y, dy);
    }
}
