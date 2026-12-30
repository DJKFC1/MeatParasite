package ru.meatparasite.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.HumanoidArm;

final class SuitModels {
    static final ModelLayerLocation SUIT = new ModelLayerLocation(ClientMod.id("suit"), "main");
    static final ModelLayerLocation CLAWS = new ModelLayerLocation(ClientMod.id("claws"), "main");
    static final ResourceLocation SUIT_TEXTURE = ClientMod.id("textures/entity/suit.png");
    static final ResourceLocation CLAW_TEXTURE = ClientMod.id("textures/entity/claw.png");

    static HumanoidModel<AbstractClientPlayer> suit;
    private static ModelPart claws;

    static void bake(EntityModelSet models) {
        suit = new HumanoidModel<>(models.bakeLayer(SUIT));
        claws = models.bakeLayer(CLAWS);
    }

    static LayerDefinition suitLayer() {
        MeshDefinition mesh = HumanoidModel.createMesh(new CubeDeformation(0.45F), 0.0F);
        PartDefinition root = mesh.getRoot();
        // Мясистые наросты на груди, спине и плечах.
        PartDefinition body = root.getChild("body");
        lump(body, "lump_chest", -3.0F, 1.0F, -3.4F, 4, 3, 2);
        lump(body, "lump_belly", 0.5F, 6.0F, -3.0F, 3, 3, 1);
        lump(body, "lump_back", -2.5F, 1.0F, 1.6F, 5, 5, 2);
        lump(root.getChild("right_arm"), "lump_shoulder_r", -4.0F, -3.2F, -2.5F, 4, 3, 5);
        lump(root.getChild("left_arm"), "lump_shoulder_l", 0.0F, -3.2F, -2.5F, 4, 3, 5);
        return LayerDefinition.create(mesh, 64, 64);
    }

    private static void lump(PartDefinition parent, String name, float x, float y, float z, int w, int h, int d) {
        parent.addOrReplaceChild(name, CubeListBuilder.create().texOffs(16, 16)
                .addBox(x, y, z, w, h, d, new CubeDeformation(0.2F)), PartPose.ZERO);
    }

    static LayerDefinition clawLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        for (int i = 0; i < 3; i++) {
            PartDefinition claw = root.addOrReplaceChild("claw" + i,
                    CubeListBuilder.create().texOffs(0, 0).addBox(-0.5F, 0.0F, -0.5F, 1, 4, 1),
                    PartPose.offsetAndRotation(0.0F, 0.0F, (i - 1) * 1.5F, (i - 1) * 0.18F, 0.0F, 0.0F));
            claw.addOrReplaceChild("tip",
                    CubeListBuilder.create().texOffs(4, 0)
                            .addBox(-0.5F, 0.0F, -0.5F, 1, 4, 1, new CubeDeformation(-0.2F)),
                    PartPose.offsetAndRotation(0.0F, 3.6F, 0.0F, 0.0F, 0.0F, 0.2F));
        }
        return LayerDefinition.create(mesh, 16, 16);
    }

    /** Когти растут из конца руки. */
    static void renderClaws(PoseStack pose, MultiBufferSource buffers, int light, ModelPart arm,
                            HumanoidArm side, float length) {
        if (length <= 0.0F) return;
        pose.pushPose();
        arm.translateAndRotate(pose);
        float x = side == HumanoidArm.RIGHT ? -1.0F : 1.0F;
        pose.translate(x / 16.0F, 9.5F / 16.0F, 0.0F);
        if (side == HumanoidArm.LEFT) pose.scale(-1.0F, 1.0F, 1.0F);
        pose.scale(1.0F, length, 1.0F);
        VertexConsumer consumer = buffers.getBuffer(RenderType.entityCutoutNoCull(CLAW_TEXTURE));
        claws.render(pose, consumer, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }

    static int alpha(float a) {
        return FastColor.ARGB32.color((int) (a * 255), 255, 255, 255);
    }

    static void renderFirstPersonArm(PlayerRenderer renderer, PoseStack pose, MultiBufferSource buffers, int light,
                                     AbstractClientPlayer player, HumanoidArm side, ClientMod.Anim anim) {
        boolean right = side == HumanoidArm.RIGHT;
        // Сначала обычная рука (она же выставляет позу модели).
        if (right) renderer.renderRightHand(pose, buffers, light, player);
        else renderer.renderLeftHand(pose, buffers, light, player);

        PlayerModel<AbstractClientPlayer> model = renderer.getModel();
        ModelPart base = right ? model.rightArm : model.leftArm;
        ModelPart flesh = right ? suit.rightArm : suit.leftArm;
        flesh.copyFrom(base);
        flesh.visible = true;
        flesh.render(pose, buffers.getBuffer(RenderType.entityTranslucent(SUIT_TEXTURE)), light,
                OverlayTexture.NO_OVERLAY, alpha(anim.suit));
        renderClaws(pose, buffers, light, base, side, anim.claws);
    }
}
