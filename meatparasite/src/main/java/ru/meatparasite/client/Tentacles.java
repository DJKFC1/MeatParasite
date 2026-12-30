package ru.meatparasite.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Щупальца: перенос игрока, «шагающие» точки опоры и отрисовка. */
final class Tentacles {
    private static final ResourceLocation TEXTURE = ClientMod.id("textures/entity/tentacle.png");
    private static final double REACH = 7.0;
    private static final int COUNT = 4;

    private static final class Arm {
        Vec3 from, to, normal = new Vec3(0, 1, 0);
        float step = 1, stepOld = 1;
        boolean anchored;

        Vec3 tip(float partial) {
            float p = Mth.lerp(partial, stepOld, step);
            return from.lerp(to, p).add(normal.scale(Math.sin(p * Math.PI) * 0.8));
        }
    }

    private static final class Rig {
        final Arm[] arms = new Arm[COUNT];
        float grow, growOld;
        int cooldown;
    }

    private static final Map<Integer, Rig> RIGS = new HashMap<>();

    static void clear() {
        RIGS.clear();
    }

    private static BlockHitResult ray(Player player, Vec3 from, Vec3 direction, double length) {
        Vec3 to = from.add(direction.normalize().scale(length));
        return player.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
    }

    private static double distance(Player player, Vec3 from, Vec3 direction, double length) {
        BlockHitResult hit = ray(player, from, direction, length);
        return hit.getType() == HitResult.Type.MISS ? Double.MAX_VALUE : hit.getLocation().distanceTo(from);
    }

    /** Движение в стиле доктора Октавиуса: над землёй, по стенам и под потолком. */
    static void carry(LocalPlayer player) {
        if (player.getAbilities().flying || player.isPassenger() || player.isInWater() || player.isFallFlying()) return;

        double ground = distance(player, player.position().add(0, 0.1, 0), new Vec3(0, -1, 0), 7.0);
        Vec3 center = player.position().add(0, 1.0, 0);
        double ceiling = distance(player, player.getEyePosition(), new Vec3(0, 1, 0), 5.0);
        boolean wall = false;
        for (int i = 0; i < 8 && !wall; i++) {
            double a = i * Math.PI / 4;
            wall = distance(player, center, new Vec3(Math.cos(a), 0, Math.sin(a)), 3.5) < Double.MAX_VALUE;
        }
        boolean high = wall || ceiling < Double.MAX_VALUE;
        if (ground == Double.MAX_VALUE && !high) return; // не за что держаться — падаем

        float yaw = player.getYRot() * Mth.DEG_TO_RAD;
        Vec3 forward = new Vec3(-Mth.sin(yaw), 0, Mth.cos(yaw));
        Vec3 left = new Vec3(Mth.cos(yaw), 0, Mth.sin(yaw));
        Vec3 move = forward.scale(player.input.forwardImpulse).add(left.scale(player.input.leftImpulse));
        if (move.lengthSqr() > 1) move = move.normalize();
        move = move.scale(0.42);

        double vy;
        if (player.input.jumping) vy = high || ground < 5.0 ? 0.32 : 0.0;
        else if (player.input.shiftKeyDown) vy = -0.3;
        else if (high) vy = 0.0; // цепляемся и висим
        else vy = Mth.clamp((2.6 - ground) * 0.2, -0.25, 0.3); // несут над землёй
        if (ceiling < 0.4) vy = Math.min(vy, 0.0);

        Vec3 old = player.getDeltaMovement();
        player.setDeltaMovement(Mth.lerp(0.5, old.x, move.x), vy, Mth.lerp(0.5, old.z, move.z));
        player.resetFallDistance();
    }

    private static Vec3 origin(Player player, float partial) {
        Vec3 pos = player.getPosition(partial);
        float yaw = Mth.rotLerp(partial, player.yBodyRotO, player.yBodyRot) * Mth.DEG_TO_RAD;
        double height = player.isCrouching() ? 0.95 : 1.15;
        return pos.add(Mth.sin(yaw) * 0.3, height, -Mth.cos(yaw) * 0.3);
    }

    /** Направление щупальца i: два нижних (0, 1) и два верхних (2, 3). */
    private static Vec3 outward(Player player, int i) {
        double[] angle = {-125, 125, -60, 60};
        double a = (player.yBodyRot + angle[i]) * Math.PI / 180.0;
        return new Vec3(-Math.sin(a), 0, Math.cos(a));
    }

    private static BlockHitResult findAnchor(Player player, Vec3 origin, int i) {
        Vec3 out = outward(player, i).add(player.getDeltaMovement().multiply(2.0, 0, 2.0));
        double[] heights = i < 2 ? new double[] {-1.6, -0.7, -3.0, 0.0} : new double[] {0.0, 0.8, 2.0, -0.8};
        for (double y : heights) {
            BlockHitResult hit = ray(player, origin, new Vec3(out.x, y, out.z), REACH);
            if (hit.getType() != HitResult.Type.MISS && hit.getLocation().distanceTo(origin) > 1.0) return hit;
        }
        BlockHitResult down = ray(player, origin.add(out.scale(0.8)), new Vec3(0, -1, 0), REACH);
        return down.getType() == HitResult.Type.MISS ? null : down;
    }

    static void tick(Player player, boolean active) {
        Rig rig = RIGS.get(player.getId());
        if (rig == null) {
            if (!active) return;
            rig = new Rig();
            RIGS.put(player.getId(), rig);
        }
        rig.growOld = rig.grow;
        rig.grow = Mth.clamp(rig.grow + (active ? 0.12F : -0.15F), 0.0F, 1.0F);
        if (!active && rig.grow <= 0.0F) {
            RIGS.remove(player.getId());
            return;
        }
        if (rig.cooldown > 0) rig.cooldown--;

        Vec3 origin = origin(player, 1.0F);
        for (int i = 0; i < COUNT; i++) {
            Arm arm = rig.arms[i];
            if (arm == null) {
                arm = rig.arms[i] = new Arm();
                arm.from = arm.to = origin;
            }
            arm.stepOld = arm.step;
            arm.step = Math.min(1.0F, arm.step + 0.22F);

            Vec3 ideal = origin.add(outward(player, i).scale(2.5));
            boolean broken = arm.anchored && (arm.to.distanceTo(origin) > REACH + 0.5
                    || player.level().getBlockState(BlockPos.containing(arm.to.subtract(arm.normal.scale(0.05))))
                            .isAir());
            boolean stretched = arm.anchored && arm.to.distanceTo(ideal) > 3.8;
            // Шагают по очереди, как настоящие конечности.
            boolean wants = !arm.anchored || broken || (stretched && rig.cooldown == 0 && arm.step >= 1.0F);
            if (wants) {
                BlockHitResult hit = findAnchor(player, origin, i);
                if (hit != null) {
                    arm.from = arm.tip(1.0F);
                    arm.to = hit.getLocation();
                    arm.normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
                    arm.step = arm.stepOld = 0.0F;
                    arm.anchored = true;
                    rig.cooldown = 3;
                } else {
                    arm.anchored = false;
                }
            }
            if (!arm.anchored) {
                // Без опоры щупальце извивается рядом с носителем.
                double t = player.tickCount * 0.15 + i * 1.7;
                Vec3 idle = origin.add(outward(player, i).scale(1.6))
                        .add(Math.sin(t) * 0.25, (i < 2 ? -0.5 : 0.7) + Math.cos(t) * 0.25, Math.cos(t) * 0.25);
                arm.from = arm.tip(1.0F);
                arm.to = idle;
                arm.normal = new Vec3(0, 0.1, 0);
                arm.step = arm.stepOld = 0.0F;
            }
        }
    }

    static void render(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || RIGS.isEmpty()) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camera = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        RenderType type = RenderType.entityCutoutNoCull(TEXTURE);
        VertexConsumer consumer = buffers.getBuffer(type);

        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        for (var entry : RIGS.entrySet()) {
            if (!(mc.level.getEntity(entry.getKey()) instanceof Player player) || player.isInvisible()) continue;
            Rig rig = entry.getValue();
            float grow = Mth.lerp(partial, rig.growOld, rig.grow);
            Vec3 origin = origin(player, partial);
            int light = LevelRenderer.getLightColor(mc.level, BlockPos.containing(origin));
            for (int i = 0; i < COUNT; i++) {
                Arm arm = rig.arms[i];
                if (arm == null) continue;
                Vec3 tip = arm.anchored ? arm.tip(partial) : arm.to;
                Vec3 end = origin.lerp(tip, grow);
                Vec3 c1 = origin.add(outward(player, i).scale(1.4)).add(0, i < 2 ? 0.4 : 1.2, 0);
                Vec3 c2 = end.add(arm.normal.scale(1.4));
                tube(consumer, pose.last(), origin, origin.lerp(c1, grow), origin.lerp(c2, grow), end, light);
            }
        }
        pose.popPose();
        buffers.endBatch(type);
    }

    private static Vec3 bezier(Vec3 a, Vec3 b, Vec3 c, Vec3 d, double t) {
        double u = 1 - t;
        return a.scale(u * u * u).add(b.scale(3 * u * u * t)).add(c.scale(3 * u * t * t)).add(d.scale(t * t * t));
    }

    private static void tube(VertexConsumer consumer, PoseStack.Pose pose, Vec3 a, Vec3 b, Vec3 c, Vec3 d, int light) {
        int segments = 20;
        int sides = 7;
        Vec3[] prevRing = null;
        Vec3[] prevNormal = null;
        for (int s = 0; s <= segments; s++) {
            double t = s / (double) segments;
            Vec3 point = bezier(a, b, c, d, t);
            Vec3 dir = bezier(a, b, c, d, Math.min(1, t + 0.01)).subtract(bezier(a, b, c, d, Math.max(0, t - 0.01)))
                    .normalize();
            Vec3 side = dir.cross(Math.abs(dir.y) > 0.95 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize();
            Vec3 up = side.cross(dir).normalize();
            // Утончается к кончику, с мясистыми перетяжками.
            double radius = Mth.lerp(t, 0.17, 0.04) * (1.0 + 0.18 * Math.sin(s * 1.9));
            Vec3[] ring = new Vec3[sides + 1];
            Vec3[] normal = new Vec3[sides + 1];
            for (int k = 0; k <= sides; k++) {
                double angle = k * 2 * Math.PI / sides;
                normal[k] = side.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
                ring[k] = point.add(normal[k].scale(radius));
            }
            if (prevRing != null) {
                float v0 = (s - 1) / 4.0F;
                float v1 = s / 4.0F;
                for (int k = 0; k < sides; k++) {
                    float u0 = k / (float) sides;
                    float u1 = (k + 1) / (float) sides;
                    vertex(consumer, pose, prevRing[k], prevNormal[k], u0, v0, light);
                    vertex(consumer, pose, prevRing[k + 1], prevNormal[k + 1], u1, v0, light);
                    vertex(consumer, pose, ring[k + 1], normal[k + 1], u1, v1, light);
                    vertex(consumer, pose, ring[k], normal[k], u0, v1, light);
                }
            }
            prevRing = ring;
            prevNormal = normal;
        }
    }

    private static void vertex(VertexConsumer consumer, PoseStack.Pose pose, Vec3 p, Vec3 n,
                               float u, float v, int light) {
        consumer.addVertex(pose, (float) p.x, (float) p.y, (float) p.z)
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(pose, (float) n.x, (float) n.y, (float) n.z);
    }
}
