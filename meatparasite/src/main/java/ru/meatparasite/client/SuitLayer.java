package ru.meatparasite.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.HumanoidArm;

final class SuitLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    SuitLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float partialTick, float age,
                       float headYaw, float headPitch) {
        ClientMod.Anim anim = ClientMod.ANIMS.get(player.getId());
        if (anim == null || player.isInvisible()) return;
        float strength = anim.suitOld + (anim.suit - anim.suitOld) * partialTick;
        if (strength <= 0.0F) return;

        var model = SuitModels.suit;
        getParentModel().copyPropertiesTo(model);
        model.setAllVisible(true);
        model.hat.visible = false;
        model.renderToBuffer(pose, buffers.getBuffer(RenderType.entityTranslucent(SuitModels.SUIT_TEXTURE)),
                light, OverlayTexture.NO_OVERLAY, SuitModels.alpha(strength));

        float claws = anim.clawsOld + (anim.claws - anim.clawsOld) * partialTick;
        SuitModels.renderClaws(pose, buffers, light, getParentModel().rightArm, HumanoidArm.RIGHT, claws);
        SuitModels.renderClaws(pose, buffers, light, getParentModel().leftArm, HumanoidArm.LEFT, claws);
    }
}
