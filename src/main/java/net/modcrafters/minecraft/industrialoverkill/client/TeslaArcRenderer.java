package net.modcrafters.minecraft.industrialoverkill.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.Random;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.wireless.AntennaEntity;
import net.modcrafters.minecraft.industrialoverkill.wireless.WirelessPower;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class TeslaArcRenderer<T extends AntennaEntity> implements BlockEntityRenderer<T> {
    // Receiver rods pivot at x=6 and x=10; each cap is 8.5 model units above its pivot before tilting.
    private static final double RECEIVER_HALF_SPAN = (2 + 8.5 * Math.sin(Math.PI / 8)) / 16;
    private static final double RECEIVER_TIP_HEIGHT = (5.75 + 8.5 * Math.cos(Math.PI / 8)) / 16;

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(WirelessPower.ANTENNA.get(), context -> new TeslaArcRenderer<>());
        event.registerBlockEntityRenderer(WirelessPower.RECEIVER_TYPE.get(), context -> new TeslaArcRenderer<>());
    }

    @Override
    public AABB getRenderBoundingBox(T antenna) {
        return new AABB(antenna.getBlockPos()).inflate(.6);
    }

    @Override
    public void render(T antenna, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var state = antenna.getBlockState();
        if (antenna.getLevel() == null) return;
        if (!state.getValue(BlockStateProperties.LIT)) return;
        long seed = antenna.getBlockPos().asLong();
        long time = antenna.getLevel().getGameTime() + Math.floorMod(Long.hashCode(seed), 7);
        if (time % 7 >= 5) return;
        // Hold each path for a few ticks so its forks read as one discharge at any frame rate.
        var random = new Random(seed ^ ((time / 7 * 2 + time % 7 / 3) * 0x9E3779B97F4A7C15L));
        var vertices = buffers.getBuffer(RenderType.lightning());
        pose.pushPose();
        if (antenna.emitter()) {
            emitterArc(pose, vertices, random, state.getValue(BlockStateProperties.FACING));
        } else {
            receiverArc(pose, vertices, random);
        }
        pose.popPose();
    }

    private static void receiverArc(PoseStack pose, VertexConsumer vertices, Random random) {
        pose.translate(.5, RECEIVER_TIP_HEIGHT, 7.75 / 16);
        // The arc tubes run along local Y. Turn that axis across the gap between the two tips.
        pose.mulPose(Axis.ZN.rotationDegrees(90));
        var left = new Vec3(0, -RECEIVER_HALF_SPAN, 0);
        var right = new Vec3(0, RECEIVER_HALF_SPAN, 0);
        var fork = new Vec3(-.03 - random.nextDouble() * .06,
            (random.nextDouble() - .5) * .12, (random.nextDouble() - .5) * .08);
        Matrix4f matrix = pose.last().pose();
        arc(vertices, matrix, random, left, fork, 4, .0055f);
        arc(vertices, matrix, random, fork, right, 4, .0055f);
        arc(vertices, matrix, random, fork, fork.add(-.065, .10, (random.nextDouble() - .5) * .14), 3, .0035f);
    }

    static void moveToEmitterTip(PoseStack pose, Direction facing) {
        pose.translate(0.5, 0.5, 0.5);
        if (facing.getAxis().isHorizontal()) {
            pose.mulPose(Axis.YP.rotationDegrees(180 - facing.toYRot()));
            pose.mulPose(Axis.XN.rotationDegrees(90));
        } else if (facing == Direction.DOWN) {
            pose.mulPose(Axis.XN.rotationDegrees(180));
        }
        // Model-space pivot (8, 3.5, 6.5) and top of the terminal at y=14.25.
        pose.translate(0, -4.5 / 16, -1.5 / 16);
        pose.mulPose(Axis.XP.rotationDegrees(45));
        pose.translate(0, 10.75 / 16, 0);
    }

    private static void emitterArc(PoseStack pose, VertexConsumer vertices, Random random, Direction facing) {
        moveToEmitterTip(pose, facing);
        double angle = random.nextDouble() * Math.PI * 2;
        var end = new Vec3(Math.cos(angle) * .32, .15 + random.nextDouble() * .17, Math.sin(angle) * .32);
        var fork = end.scale(.42).add(random.nextGaussian() * .035, .02, random.nextGaussian() * .035);
        Matrix4f matrix = pose.last().pose();
        arc(vertices, matrix, random, Vec3.ZERO, fork, 3, .0055f);
        arc(vertices, matrix, random, fork, end, 4, .0045f);
        double branchAngle = angle + (random.nextBoolean() ? 1.2 : -1.2);
        arc(vertices, matrix, random, fork, fork.add(Math.cos(branchAngle) * .17, .12, Math.sin(branchAngle) * .17), 3, .0035f);
    }

    private static void arc(VertexConsumer out, Matrix4f matrix, Random random, Vec3 start, Vec3 end, int steps, float width) {
        arc(out, matrix, random, start, end, steps, width, 0xFFE7EAFF, 0x685B66FF);
    }

    static void arc(VertexConsumer out, Matrix4f matrix, Random random, Vec3 start, Vec3 end, int steps, float width,
                    int core, int glow) {
        var previous = start;
        for (int i = 1; i <= steps; i++) {
            var point = i == steps ? end : start.lerp(end, (double) i / steps)
                .add((random.nextDouble() - .5) * .09, (random.nextDouble() - .5) * .045, (random.nextDouble() - .5) * .09);
            tube(out, matrix, previous, point, width, core);
            tube(out, matrix, previous, point, width * 2.8f, glow);
            previous = point;
        }
    }

    // Square cross-sections share corners at every bend, even when viewed along an arc.
    private static final int[] CORNER_X = {-1, 1, 1, -1};
    private static final int[] CORNER_Z = {-1, -1, 1, 1};

    static void tube(VertexConsumer out, Matrix4f matrix, Vec3 a, Vec3 b, float radius, int color) {
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            corner(out, matrix, a, i, radius, color);
            corner(out, matrix, b, i, radius, color);
            corner(out, matrix, b, j, radius, color);
            corner(out, matrix, a, j, radius, color);
        }
    }

    private static void corner(VertexConsumer out, Matrix4f matrix, Vec3 point, int i, float radius, int color) {
        out.addVertex(matrix, (float) point.x + radius * CORNER_X[i], (float) point.y,
            (float) point.z + radius * CORNER_Z[i]).setColor(color);
    }
}
