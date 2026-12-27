package net.modcrafters.minecraft.industrialoverkill.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import org.joml.Vector3f;

/** Axis-aligned cargo cubes differ only in translation, sprite and tint within a frame. */
final class PipeCube {
    private final Vector3f[] corners = new Vector3f[24], offsets = new Vector3f[24];
    private final Vector3f[] normals = new Vector3f[6], directions = new Vector3f[6];
    private boolean prepared;

    PipeCube(float r) {
        for (var side : Direction.values()) {
            var rotation = side.getRotation();
            int face = side.ordinal();
            normals[face] = new Vector3f(0, 1, 0).rotate(rotation);
            directions[face] = new Vector3f();
            for (int i = 0; i < 4; i++) {
                int index = 4 * face + i;
                corners[index] = new Vector3f(i < 2 ? -r : r, r, i == 0 || i == 3 ? -r : r).rotate(rotation);
                offsets[index] = new Vector3f();
            }
        }
    }

    void beginFrame() {
        prepared = false;
    }

    void draw(PoseStack.Pose pose, VertexConsumer out, TextureAtlasSprite sprite, int tint) {
        draw(pose, out, sprite, tint, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
    }

    void draw(PoseStack.Pose pose, VertexConsumer out, TextureAtlasSprite sprite, int tint, int light, int overlay) {
        var matrix = pose.pose();
        // Only prepare sizes actually used at this LOD. Translation is already in camera space.
        if (!prepared) {
            for (int i = 0; i < corners.length; i++) matrix.transformDirection(corners[i], offsets[i]);
            for (int i = 0; i < normals.length; i++) pose.transformNormal(normals[i], directions[i]);
            prepared = true;
        }
        float x = matrix.m30(), y = matrix.m31(), z = matrix.m32();
        float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV1();
        for (int face = 0; face < directions.length; face++) {
            var n = directions[face];
            for (int i = 0; i < 4; i++) {
                var offset = offsets[4 * face + i];
                out.addVertex(x + offset.x, y + offset.y, z + offset.z, tint, i < 2 ? u0 : u1,
                    i == 0 || i == 3 ? v0 : v1, overlay, light, n.x, n.y, n.z);
            }
        }
    }
}
