package ru.meatparasite.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import ru.meatparasite.Net;

/** Щупальца способностей и шипы жатвы. */
final class Effects {
    private static final class Line {
        int kind, target, age;
        float progress;
        final List<Vec3> trail = new ArrayList<>();
    }

    private static final class Spikes {
        final List<Vec3> points = new ArrayList<>();
        final List<Float> delays = new ArrayList<>();
        int age;
    }

    private static final Map<Integer, Line> LINES = new HashMap<>();
    private static final List<Spikes> SPIKES = new ArrayList<>();

    static void clear() {
        LINES.clear();
        SPIKES.clear();
    }

    static boolean isGrabbing(int playerId) {
        Line line = LINES.get(playerId);
        return line != null && line.kind == Net.Fx.GRAB;
    }

    static void receive(Net.Fx fx) {
        if (fx.kind() == Net.Fx.HARVEST) {
            harvest(new Vec3(fx.x(), fx.y(), fx.z()));
        } else if (fx.kind() == Net.Fx.END) {
            LINES.remove(fx.owner());
        } else {
            Line line = LINES.computeIfAbsent(fx.owner(), k -> new Line());
            line.kind = fx.kind();
            line.target = fx.target();
            line.progress = fx.progress();
            line.age = 0;
            if (fx.kind() == Net.Fx.CRAWL) line.trail.add(new Vec3(fx.x(), fx.y(), fx.z()));
        }
    }

    private static void harvest(Vec3 center) {
        var level = Minecraft.getInstance().level;
        var viewer = Minecraft.getInstance().player;
        if (level == null || viewer == null) return;
        Spikes spikes = new Spikes();
        for (int ring = 1; ring <= 4; ring++) {
            int count = ring * 9;
            for (int i = 0; i < count; i++) {
                double a = i * Math.PI * 2 / count + ring;
                double r = ring * 2.0 - level.random.nextDouble();
                Vec3 p = center.add(Math.cos(a) * r, 0, Math.sin(a) * r);
                BlockHitResult floor = level.clip(new ClipContext(p.add(0, 2, 0), p.add(0, -4, 0),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));
                if (floor.getType() == HitResult.Type.MISS) continue;
                spikes.points.add(floor.getLocation());
                spikes.delays.add(ring * 4.0F - 2 + level.random.nextFloat() * 2);
            }
        }
        SPIKES.add(spikes);
    }

    static void tick() {
        // Если сервер перестал присылать обновления, щупальце исчезает.
        LINES.values().removeIf(line -> ++line.age > 8);
        SPIKES.removeIf(spikes -> ++spikes.age > 36);
    }

    static void render(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || (LINES.isEmpty() && SPIKES.isEmpty())) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camera = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        RenderType type = RenderType.entityCutoutNoCull(ClientMod.id("textures/entity/tentacle.png"));
        VertexConsumer consumer = buffers.getBuffer(type);

        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        for (var entry : LINES.entrySet()) {
            if (!(mc.level.getEntity(entry.getKey()) instanceof Player player)) continue;
            Line line = entry.getValue();
            Vec3 origin = Tentacles.origin(player, partial);
            List<Vec3> path = new ArrayList<>();
            path.add(origin);
            if (line.kind == Net.Fx.CRAWL) {
                path.addAll(line.trail);
                tube(consumer, pose.last(), smooth(path), 0.2, 0.12, -1);
            } else {
                Entity target = mc.level.getEntity(line.target);
                if (target == null) continue;
                Vec3 end = target.getPosition(partial).add(0, target.getBbHeight() / 2, 0);
                Vec3 middle = origin.lerp(end, 0.5).add(0, line.kind == Net.Fx.GRAB ? 1.2 : -0.6, 0);
                path.add(middle);
                path.add(end);
                double bulge = line.kind == Net.Fx.FLOW ? line.progress : -1;
                tube(consumer, pose.last(), smooth(path), 0.18, 0.1, bulge);
                if (line.kind == Net.Fx.GRAB) coil(consumer, pose.last(), target, partial);
            }
        }
        for (Spikes spikes : SPIKES) {
            for (int i = 0; i < spikes.points.size(); i++) {
                float t = spikes.age + partial - spikes.delays.get(i);
                if (t <= 0) continue;
                double height = 2.2 * Mth.clamp(Math.min(t / 4.0F, (20 - t) / 6.0F), 0.0F, 1.0F);
                if (height <= 0) continue;
                Vec3 base = spikes.points.get(i);
                double lean = Math.sin(i * 2.4) * 0.5;
                tube(consumer, pose.last(), smooth(List.of(base, base.add(lean * 0.3, height * 0.6, 0),
                        base.add(lean, height, Math.cos(i * 1.7) * 0.4))), 0.2, 0.01, -1);
            }
        }
        pose.popPose();
        buffers.endBatch(type);
    }

    /** Кольца щупальца вокруг схваченного. */
    private static void coil(VertexConsumer consumer, PoseStack.Pose pose, Entity target, float partial) {
        Vec3 base = target.getPosition(partial);
        double radius = target.getBbWidth() / 2 + 0.08;
        List<Vec3> path = new ArrayList<>();
        for (int i = 0; i <= 40; i++) {
            double a = i / 40.0 * Math.PI * 5;
            path.add(base.add(Math.cos(a) * radius, target.getBbHeight() * (0.3 + 0.35 * i / 40.0),
                    Math.sin(a) * radius));
        }
        tube(consumer, pose, path, 0.08, 0.05, -1);
    }

    /** Catmull-Rom через все точки. */
    private static List<Vec3> smooth(List<Vec3> points) {
        List<Vec3> out = new ArrayList<>();
        for (int i = 0; i + 1 < points.size(); i++) {
            Vec3 p0 = points.get(Math.max(0, i - 1));
            Vec3 p1 = points.get(i);
            Vec3 p2 = points.get(i + 1);
            Vec3 p3 = points.get(Math.min(points.size() - 1, i + 2));
            int steps = Math.max(2, (int) (p1.distanceTo(p2) * 6));
            for (int s = 0; s < steps; s++) {
                double t = s / (double) steps;
                double t2 = t * t;
                double t3 = t2 * t;
                out.add(p1.scale(2).add(p2.subtract(p0).scale(t))
                        .add(p0.scale(2).subtract(p1.scale(5)).add(p2.scale(4)).subtract(p3).scale(t2))
                        .add(p1.scale(3).subtract(p0).subtract(p2.scale(3)).add(p3).scale(t3))
                        .scale(0.5));
            }
        }
        out.add(points.get(points.size() - 1));
        return out;
    }

    /** Труба вдоль пути. bulge 0..1 — положение комка массы, -1 — без него. */
    private static void tube(VertexConsumer consumer, PoseStack.Pose pose, List<Vec3> path,
                             double start, double end, double bulge) {
        var level = Minecraft.getInstance().level;
        int sides = 7;
        Vec3[] prevRing = null;
        Vec3[] prevNormal = null;
        int last = path.size() - 1;
        for (int s = 0; s <= last; s++) {
            double t = s / (double) last;
            Vec3 point = path.get(s);
            Vec3 dir = path.get(Math.min(last, s + 1)).subtract(path.get(Math.max(0, s - 1))).normalize();
            Vec3 side = dir.cross(Math.abs(dir.y) > 0.95 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize();
            Vec3 up = side.cross(dir).normalize();
            double radius = Mth.lerp(t, start, end) * (1.0 + 0.15 * Math.sin(s * 1.9));
            if (bulge >= 0) {
                double d = (t - bulge) / 0.12;
                radius += 0.4 * Math.exp(-d * d);
            }
            Vec3[] ring = new Vec3[sides + 1];
            Vec3[] normal = new Vec3[sides + 1];
            for (int k = 0; k <= sides; k++) {
                double angle = k * 2 * Math.PI / sides;
                normal[k] = side.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
                ring[k] = point.add(normal[k].scale(radius));
            }
            if (prevRing != null) {
                int light = LevelRenderer.getLightColor(level, BlockPos.containing(point.add(0, 0.2, 0)));
                float v0 = (s - 1) / 4.0F;
                float v1 = s / 4.0F;
                for (int k = 0; k < sides; k++) {
                    float u0 = k / (float) sides;
                    float u1 = (k + 1) / (float) sides;
                    Tentacles.vertex(consumer, pose, prevRing[k], prevNormal[k], u0, v0, light);
                    Tentacles.vertex(consumer, pose, prevRing[k + 1], prevNormal[k + 1], u1, v0, light);
                    Tentacles.vertex(consumer, pose, ring[k + 1], normal[k + 1], u1, v1, light);
                    Tentacles.vertex(consumer, pose, ring[k], normal[k], u0, v1, light);
                }
            }
            prevRing = ring;
            prevNormal = normal;
        }
    }
}
