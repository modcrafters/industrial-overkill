package net.modcrafters.minecraft.industrialoverkill.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;

final class DryLeafParticle extends TextureSheetParticle {
    private static final ResourceLocation LEAF = ResourceLocation.parse("industrial_overkill:block/dry_leaf");
    private final double phase = random.nextDouble() * Math.PI * 2;
    private final double breeze = random.nextDouble() * Math.PI * 2;

    DryLeafParticle(ClientLevel level, BlockPos pos) {
        super(level, pos.getX() + .2 + level.random.nextDouble() * .6, pos.getY() - .14,
            pos.getZ() + .2 + level.random.nextDouble() * .6);
        setSprite(Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(LEAF));
        setSize(.06f, .06f);
        quadSize = .08f + random.nextFloat() * .045f;
        lifetime = 180 + random.nextInt(60);
        if (random.nextBoolean()) setColor(.84f, .69f, .55f);
    }

    @Override public ParticleRenderType getRenderType() { return ParticleRenderType.TERRAIN_SHEET; }

    @Override public void tick() {
        xo = x;
        yo = y;
        zo = z;
        oRoll = roll;
        if (age++ >= lifetime || onGround) {
            remove();
            return;
        }
        double wave = phase + age * .115;
        double sway = Math.sin(wave) * .039;
        roll = (float)(phase + age * .035 + .85 * Math.cos(wave));
        move(.008 + Math.cos(breeze) * sway, -.054 - .016 * Math.cos(2 * wave), Math.sin(breeze) * sway);
    }
}
