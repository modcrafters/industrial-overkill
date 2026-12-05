package net.modcrafters.minecraft.industrialoverkill.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import java.util.IdentityHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.level.block.state.BlockState;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.gui.client.ElementDrawing;
import zone.moddev.mc.lib.gui.layout.Rect;

/** Mirrors MMDLib's package-private FaceConfigRenderer using its GUI sprites. */
final class FaceTile {
    private static final int INPUT = 0xff30e050, OUTPUT = 0xffff8a00;
    private static final int GREEN = 0x3830e050, ORANGE = 0x38ff8a00;
    private final IdentityHashMap<RenderType, RenderType> passes = new IdentityHashMap<>();

    void draw(GuiGraphics g, Rect r, BlockState state, IoMode mode, boolean available) {
        int x = r.x(), y = r.y(), right = r.right(), bottom = r.bottom();
        if (!available) {
            g.fill(x, y, right, bottom, 0xff8b8b8b);
            g.renderOutline(x, y, r.width(), r.height(), 0xff777777);
            for (int i = 0; i < 9; i++) {
                g.fill(x + 4 + i, y + 4 + i, x + 5 + i, y + 5 + i, 0xff686868);
                g.fill(x + 12 - i, y + 4 + i, x + 13 - i, y + 5 + i, 0xff686868);
            }
            return;
        }

        boolean disabled = mode == IoMode.DISABLED;
        g.fill(x + 1, y + 1, right - 1, bottom - 1, disabled ? 0xbf8b8b8b : 0xff8b8b8b);
        if (mode == IoMode.BOTH) {
            for (int row = 1; row < r.height() - 1; row++) {
                int split = right - row;
                g.fill(x + 1, y + row, split, y + row + 1, GREEN);
                g.fill(split, y + row, right - 1, y + row + 1, ORANGE);
            }
            g.fill(x, y, right - 1, y + 1, INPUT);
            g.fill(x, y + 1, x + 1, bottom - 1, INPUT);
            g.fill(right - 1, y, right, bottom, OUTPUT);
            g.fill(x, bottom - 1, right - 1, bottom, OUTPUT);
        } else {
            if (!disabled) g.fill(x + 1, y + 1, right - 1, bottom - 1, mode.canInsert() ? GREEN : ORANGE);
            g.renderOutline(x, y, r.width(), r.height(), disabled ? 0xbf555555 : mode.canInsert() ? INPUT : OUTPUT);
        }
        drawNeighbour(g, r, state, disabled);
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        if (mode.canInsert()) ElementDrawing.sprite(g, "side_mode_input", new Rect(x + 1, y + 1, 7, 7));
        if (mode.canExtract()) ElementDrawing.sprite(g, "side_mode_output", new Rect(right - 8, bottom - 8, 7, 7));
        g.pose().popPose();
    }

    void drawNeighbour(GuiGraphics g, Rect r, BlockState state, boolean faded) {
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
            Minecraft.getInstance().getBlockRenderer().renderSingleBlock(state, pose,
                faded ? type -> g.bufferSource().getBuffer(passes.computeIfAbsent(type, FaceTile::fade)) : g.bufferSource(),
                LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            g.flush();
        } catch (RuntimeException unsupported) {
            // A block with a world-only renderer can still be configured by its badges.
        } finally {
            pose.popPose();
        }
    }

    private static RenderType fade(RenderType original) {
        return new RenderType("io_disabled_face", original.format(), original.mode(), original.bufferSize(),
            original.affectsCrumbling(), original.sortOnUpload(), () -> {
                original.setupRenderState();
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.setShaderColor(1, 1, 1, .75f);
            }, () -> {
                RenderSystem.setShaderColor(1, 1, 1, 1);
                RenderSystem.disableBlend();
                original.clearRenderState();
            }) {};
    }
}
