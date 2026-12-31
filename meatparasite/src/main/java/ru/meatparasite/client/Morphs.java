package ru.meatparasite.client;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import ru.meatparasite.Net;

/** Вселившийся игрок рисуется как моб, в которого он вселился. */
final class Morphs {
    private record Body(CompoundTag data, LivingEntity entity) { }

    private static final Map<Integer, Body> BODIES = new HashMap<>();

    static void clear() {
        BODIES.clear();
    }

    private static LivingEntity body(Player player) {
        CompoundTag data = Net.CLIENT_MORPHS.get(player.getId());
        if (data == null) return null;
        Body body = BODIES.get(player.getId());
        if (body == null || body.data != data || body.entity.level() != player.level()) {
            Entity entity = EntityType.create(data.getCompound("entity").copy(), player.level()).orElse(null);
            if (!(entity instanceof LivingEntity living)) return null;
            living.setInvisible(false);
            body = new Body(data, living);
            BODIES.put(player.getId(), body);
        }
        return body.entity;
    }

    static void tick() {
        var level = Minecraft.getInstance().level;
        BODIES.keySet().removeIf(id -> !Net.CLIENT_MORPHS.containsKey(id));
        if (level == null) return;
        for (Player player : level.players()) {
            LivingEntity body = body(player);
            if (body == null) continue;
            body.tickCount++;
            body.walkAnimation.update(player.walkAnimation.speed(), 1.0F);
        }
    }

    static void render(RenderPlayerEvent.Pre event) {
        Player player = event.getEntity();
        LivingEntity body = body(player);
        if (body == null) return;
        event.setCanceled(true);
        if (player.isInvisible()) return;

        body.setPos(player.getX(), player.getY(), player.getZ());
        body.xo = player.xo;
        body.yo = player.yo;
        body.zo = player.zo;
        body.setYRot(player.getYRot());
        body.setXRot(player.getXRot());
        body.xRotO = player.xRotO;
        body.yRotO = player.yRotO;
        body.yBodyRot = player.yBodyRot;
        body.yBodyRotO = player.yBodyRotO;
        body.yHeadRot = player.yHeadRot;
        body.yHeadRotO = player.yHeadRotO;
        body.attackAnim = player.attackAnim;
        body.oAttackAnim = player.oAttackAnim;
        body.hurtTime = player.hurtTime;
        body.deathTime = player.deathTime;
        body.setOnGround(player.onGround());
        draw(body, event);
    }

    private static <T extends Entity> void draw(T body, RenderPlayerEvent.Pre event) {
        EntityRenderer<? super T> renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(body);
        renderer.render(body, body.getYRot(), event.getPartialTick(), event.getPoseStack(),
                event.getMultiBufferSource(), event.getPackedLight());
    }
}
