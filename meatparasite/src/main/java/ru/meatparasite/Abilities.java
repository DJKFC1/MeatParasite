package ru.meatparasite;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Способности колеса (клавиша R). Всё считается на сервере. */
public final class Abilities {
    public static final int POSSESS = 10, GRAB = 11, HARVEST = 12, SLAM = 13;
    private static final String MORPH = "meatparasite_morph";
    private static final int TEAR_TICKS = 36;

    private enum Phase { IDLE, CRAWL, TEAR, GRAB }

    private static final class State {
        Phase phase = Phase.IDLE;
        Vec3 tip;
        LivingEntity target;
        int age;
        int harvestAge = -1;
        long harvestReady;
        Vec3 slam, lastPull = Vec3.ZERO;
        int slamAge, impactCooldown;
        boolean wasNoAi, wasInvulnerable;
    }

    private static final Map<UUID, State> STATES = new HashMap<>();

    static void register() {
        NeoForge.EVENT_BUS.addListener(Abilities::tick);
        NeoForge.EVENT_BUS.addListener(Abilities::size);
        NeoForge.EVENT_BUS.addListener(Abilities::death);
        NeoForge.EVENT_BUS.addListener(Abilities::targeting);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) {
                cancel(player);
                STATES.remove(player.getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> {
            for (ServerPlayer player : e.getServer().getPlayerList().getPlayers()) cancel(player);
            STATES.clear();
        });
    }

    public static CompoundTag morph(Player player) {
        return player.getPersistentData().getCompound(MORPH);
    }

    public static boolean isMorphed(Player player) {
        return !morph(player).isEmpty();
    }

    static void use(ServerPlayer player, int ability) {
        State state = STATES.computeIfAbsent(player.getUUID(), k -> new State());
        if (ability == POSSESS) {
            if (isMorphed(player)) {
                release(player);
            } else if (state.phase == Phase.IDLE) {
                state.phase = Phase.CRAWL;
                state.tip = player.position();
                state.age = 0;
                sound(player, state.tip, SoundEvents.SLIME_SQUISH, 0.5F);
            } else if (state.phase == Phase.CRAWL) {
                cancel(player);
            }
        } else if (ability == GRAB) {
            if (state.phase == Phase.GRAB) {
                throwTarget(player, state);
            } else if (state.phase == Phase.IDLE) {
                grab(player, state);
            }
        } else if (ability == SLAM) {
            if (state.phase == Phase.GRAB && state.slam == null && state.impactCooldown == 0) aimSlam(player, state);
        } else if (ability == HARVEST) {
            long now = player.serverLevel().getGameTime();
            if (now < state.harvestReady) {
                long left = (state.harvestReady - now + 19) / 20;
                player.displayClientMessage(
                        Component.translatable("message.meatparasite.cooldown", left), true);
                return;
            }
            state.harvestReady = now + 300;
            state.harvestAge = 0;
            fx(player, Net.Fx.HARVEST, -1, player.position(), 0);
            sound(player, player.position(), SoundEvents.WARDEN_EMERGE, 1.6F);
        }
    }

    /** Отмена всего незавершённого: щупальце, захват, разрывание. */
    static void cancel(ServerPlayer player) {
        State state = STATES.get(player.getUUID());
        if (state == null || state.phase == Phase.IDLE) return;
        if (state.phase == Phase.TEAR) restore(state);
        state.phase = Phase.IDLE;
        state.target = null;
        player.setInvisible(false);
        fx(player, Net.Fx.END, -1, player.position(), 0);
    }

    private static boolean valid(ServerPlayer player, Entity entity) {
        return entity instanceof Mob mob && mob.isAlive()
                && !(mob instanceof EnderDragon) && !(mob instanceof WitherBoss);
    }

    private static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        State state = STATES.get(player.getUUID());
        if (state == null) return;
        if (!player.isAlive()) {
            cancel(player);
            return;
        }
        state.age++;
        switch (state.phase) {
            case CRAWL -> crawl(player, state);
            case TEAR -> tear(player, state);
            case GRAB -> hold(player, state);
            default -> { }
        }
        if (state.harvestAge >= 0) harvest(player, state);
    }

    // ---------- 1. Вселение ----------

    private static void crawl(ServerPlayer player, State state) {
        ServerLevel level = player.serverLevel();
        // Щупальце ползёт туда, куда смотрит носитель, и само тянется к близким мобам.
        float yaw = player.getYRot() * ((float) Math.PI / 180F);
        Vec3 direction = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        Mob prey = null;
        double best = 4.0 * 4.0;
        for (Mob mob : level.getEntitiesOfClass(Mob.class, new AABB(state.tip, state.tip).inflate(4.0, 2.0, 4.0))) {
            double d = mob.position().distanceToSqr(state.tip);
            if (d < best && valid(player, mob)) {
                best = d;
                prey = mob;
            }
        }
        if (prey != null) direction = prey.position().subtract(state.tip).multiply(1, 0, 1).normalize();

        Vec3 next = state.tip.add(direction.scale(0.55));
        BlockHitResult floor = level.clip(new ClipContext(next.add(0, 1.2, 0), next.add(0, -4, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        boolean wall = floor.getType() != HitResult.Type.MISS && floor.isInside();
        if (wall || state.age > 60) {
            cancel(player);
            return;
        }
        state.tip = floor.getType() == HitResult.Type.MISS ? next.add(0, -0.5, 0) : floor.getLocation().add(0, 0.1, 0);
        fx(player, Net.Fx.CRAWL, -1, state.tip, 0);

        AABB reach = new AABB(state.tip, state.tip).inflate(0.5, 0.8, 0.5);
        for (Mob mob : level.getEntitiesOfClass(Mob.class, reach)) {
            if (!valid(player, mob)) continue;
            if (mob.getBbWidth() > 2.0F || mob.getBbHeight() > 3.2F || mob.getMaxHealth() > 120) {
                player.displayClientMessage(Component.translatable("message.meatparasite.too_big"), true);
                cancel(player);
                return;
            }
            state.phase = Phase.TEAR;
            state.target = mob;
            state.age = 0;
            state.wasNoAi = mob.isNoAi();
            state.wasInvulnerable = mob.isInvulnerable();
            mob.stopRiding();
            mob.ejectPassengers();
            mob.setNoAi(true);
            mob.setInvulnerable(true);
            mob.setInvisible(true);
            burst(level, mob, true);
            sound(player, mob.position(), SoundEvents.PLAYER_ATTACK_CRIT, 0.4F);
            sound(player, mob.position(), SoundEvents.SLIME_BLOCK_BREAK, 0.5F);
            return;
        }
    }

    private static void tear(ServerPlayer player, State state) {
        LivingEntity mob = state.target;
        if (mob == null || !mob.isAlive() || mob.level() != player.level()) {
            cancel(player);
            return;
        }
        player.setInvisible(true);
        player.setDeltaMovement(Vec3.ZERO);
        player.hurtMarked = true;
        fx(player, Net.Fx.FLOW, mob.getId(), mob.position(), state.age / (float) TEAR_TICKS);
        // Части собираются обратно вместе с массой паразита.
        if (state.age > TEAR_TICKS / 2 && state.age % 3 == 0) burst(player.serverLevel(), mob, false);
        if (state.age % 8 == 0) sound(player, mob.position(), SoundEvents.SLIME_SQUISH, 0.6F);
        if (state.age < TEAR_TICKS) return;

        restore(state);
        CompoundTag data = new CompoundTag();
        CompoundTag entity = new CompoundTag();
        mob.saveWithoutId(entity);
        entity.remove("UUID");
        entity.remove("Passengers");
        entity.putString("id", EntityType.getKey(mob.getType()).toString());
        data.put("entity", entity);
        data.putFloat("width", mob.getBbWidth());
        data.putFloat("height", mob.getBbHeight());
        data.putFloat("eye", mob.getEyeHeight());
        data.putDouble("health", mob.getMaxHealth());
        AttributeInstance attack = mob.getAttribute(Attributes.ATTACK_DAMAGE);
        data.putDouble("attack", attack == null ? 0 : attack.getValue());
        Vec3 pos = mob.position();
        mob.discard();

        state.phase = Phase.IDLE;
        state.target = null;
        player.teleportTo(pos.x, pos.y, pos.z);
        player.setInvisible(false);
        setMorph(player, data);
        MeatParasite.keepOnlySuit(player);
        fx(player, Net.Fx.END, -1, pos, 0);
        sound(player, pos, SoundEvents.ZOMBIE_VILLAGER_CONVERTED, 1.4F);
    }

    private static void restore(State state) {
        if (state.target instanceof Mob mob) {
            mob.setNoAi(state.wasNoAi);
            mob.setInvulnerable(state.wasInvulnerable);
            mob.setInvisible(false);
        }
    }

    /** Выйти из тела: оболочка остаётся на месте и умирает. */
    static void release(ServerPlayer player) {
        CompoundTag data = morph(player);
        if (data.isEmpty()) return;
        ServerLevel level = player.serverLevel();
        setMorph(player, new CompoundTag());
        EntityType.create(data.getCompound("entity").copy(), level).ifPresent(entity -> {
            entity.moveTo(player.getX(), player.getY(), player.getZ(), player.getYRot(), 0);
            entity.setInvulnerable(false);
            if (level.addFreshEntity(entity)) {
                if (entity instanceof LivingEntity living) burst(level, living, true);
                entity.kill();
            }
        });
        sound(player, player.position(), SoundEvents.SLIME_BLOCK_BREAK, 0.5F);
    }

    private static void setMorph(ServerPlayer player, CompoundTag data) {
        player.getPersistentData().put(MORPH, data);
        applyStats(player);
        player.refreshDimensions();
        syncMorph(player);
    }

    static void applyStats(ServerPlayer player) {
        CompoundTag data = morph(player);
        stat(player.getAttribute(Attributes.MAX_HEALTH), "morph_health",
                Math.max(0, data.getDouble("health") - 20));
        stat(player.getAttribute(Attributes.ATTACK_DAMAGE), "morph_attack",
                Math.max(0, data.getDouble("attack")));
        if (player.getHealth() > player.getMaxHealth()) player.setHealth(player.getMaxHealth());
    }

    private static void stat(AttributeInstance instance, String name, double amount) {
        if (instance == null) return;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(MeatParasite.ID, name);
        instance.removeModifier(id);
        if (amount > 0) {
            instance.addTransientModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    static void syncMorph(ServerPlayer player) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new Net.Morph(player.getId(), morph(player)));
    }

    private static void size(EntityEvent.Size event) {
        if (!(event.getEntity() instanceof Player player)) return;
        CompoundTag data = player.level().isClientSide
                ? Net.CLIENT_MORPHS.getOrDefault(player.getId(), new CompoundTag()) : morph(player);
        if (data.isEmpty()) return;
        event.setNewSize(EntityDimensions.scalable(data.getFloat("width"), data.getFloat("height"))
                .withEyeHeight(data.getFloat("eye")));
    }

    private static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player);
            release(player);
        }
    }

    /** Пока носитель в чужом теле, мобы не нападают первыми. */
    private static void targeting(LivingChangeTargetEvent event) {
        if (event.getNewAboutToBeSetTarget() instanceof ServerPlayer player && isMorphed(player)
                && event.getEntity().getLastHurtByMob() != player) {
            event.setCanceled(true);
        }
    }

    // ---------- 2. Захват ----------

    private static void grab(ServerPlayer player, State state) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        BlockHitResult block = player.level().clip(new ClipContext(eye, eye.add(look.scale(16)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 end = block.getType() == HitResult.Type.MISS ? eye.add(look.scale(16)) : block.getLocation();
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(player.level(), player, eye, end,
                new AABB(eye, end).inflate(1.0), e -> valid(player, e), 0.4F);
        if (hit == null || !(hit.getEntity() instanceof LivingEntity target)) return;
        state.phase = Phase.GRAB;
        state.target = target;
        state.age = 0;
        state.slam = null;
        state.lastPull = Vec3.ZERO;
        state.impactCooldown = 0;
        target.stopRiding();
        sound(player, target.position(), SoundEvents.SLIME_ATTACK, 0.6F);
    }

    private static void hold(ServerPlayer player, State state) {
        LivingEntity target = state.target;
        if (target == null || !target.isAlive() || target.level() != player.level()
                || target.distanceTo(player) > 24) {
            cancel(player);
            return;
        }
        if (player.isShiftKeyDown() && state.age > 10) {
            cancel(player);
            return;
        }
        if (state.impactCooldown > 0) state.impactCooldown--;
        Vec3 last = state.lastPull;
        // Удар о поверхность: на прошлом тике летел быстро и во что-то врезался.
        double speed = Math.max(target.horizontalCollision ? last.horizontalDistance() : 0,
                target.verticalCollision ? Math.abs(last.y) : 0);
        boolean arrived = state.slam != null
                && target.getBoundingBox().inflate(0.3).contains(state.slam);
        if (arrived) speed = Math.max(speed, last.length());
        if (speed > 0.45 && state.impactCooldown == 0) {
            impact(player, target, (float) Math.min(16, speed * 7));
            state.impactCooldown = 10;
            state.slam = null;
            if (!target.isAlive()) return;
        }

        Vec3 pull;
        if (state.slam != null && ++state.slamAge <= 14) {
            Vec3 center = target.position().add(0, target.getBbHeight() / 2, 0);
            pull = state.slam.subtract(center).normalize().scale(2.0);
        } else {
            state.slam = null;
            Vec3 want = player.getEyePosition().add(player.getLookAngle().scale(4.5))
                    .subtract(0, target.getBbHeight() / 2, 0);
            pull = want.subtract(target.position()).scale(0.35);
            if (pull.length() > 1.2) pull = pull.normalize().scale(1.2);
        }
        state.lastPull = pull;
        target.setDeltaMovement(pull);
        target.hurtMarked = true;
        target.resetFallDistance();
        if (target instanceof Mob mob) mob.getNavigation().stop();
        fx(player, Net.Fx.GRAB, target.getId(), target.position(), 0);
    }

    /** Впечатать туда, куда смотрит носитель; если там пусто — в землю. */
    private static void aimSlam(ServerPlayer player, State state) {
        Vec3 eye = player.getEyePosition();
        BlockHitResult hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(16)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.MISS) {
            Vec3 from = state.target.position().add(0, 0.5, 0);
            hit = player.level().clip(new ClipContext(from, from.add(0, -16, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        }
        if (hit.getType() == HitResult.Type.MISS) return;
        state.slam = hit.getLocation();
        state.slamAge = 0;
        sound(player, state.target.position(), SoundEvents.TRIDENT_THROW.value(), 0.5F);
    }

    private static Vec3 surface(LivingEntity target) {
        Vec3 center = target.position().add(0, target.getBbHeight() / 2, 0);
        double side = target.getBbWidth() / 2 + 0.2;
        for (Vec3 p : new Vec3[] {target.position().add(0, -0.2, 0), center.add(side, 0, 0),
                center.add(-side, 0, 0), center.add(0, 0, side), center.add(0, 0, -side),
                target.position().add(0, target.getBbHeight() + 0.2, 0)}) {
            if (!target.level().getBlockState(BlockPos.containing(p)).isAir()) return p;
        }
        return center;
    }

    private static void impact(ServerPlayer player, LivingEntity target, float damage) {
        target.invulnerableTime = 0;
        target.hurt(player.damageSources().playerAttack(player), damage);
        burst(player.serverLevel(), target, true);
        // Осколки блока, о который ударили.
        BlockState block = player.level().getBlockState(BlockPos.containing(surface(target)));
        if (!block.isAir()) {
            Vec3 p = target.position();
            player.serverLevel().sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, block),
                    p.x, p.y + 0.3, p.z, 40, 0.5, 0.3, 0.5, 0.15);
        }
        sound(player, target.position(), SoundEvents.GENERIC_BIG_FALL, 0.7F);
    }

    private static void throwTarget(ServerPlayer player, State state) {
        LivingEntity target = state.target;
        cancel(player);
        if (target == null || !target.isAlive()) return;
        target.setDeltaMovement(player.getLookAngle().scale(2.2).add(0, 0.2, 0));
        target.hurtMarked = true;
        sound(player, target.position(), SoundEvents.TRIDENT_THROW.value(), 0.6F);
    }

    // ---------- 3. Кровавая жатва ----------

    private static void harvest(ServerPlayer player, State state) {
        int age = ++state.harvestAge;
        // Волна шипов расходится от носителя: по кольцу каждые 4 тика.
        if (age % 4 == 0 && age <= 16) {
            double outer = age / 2.0;
            double inner = outer - 2.0;
            float healed = 0;
            for (LivingEntity target : player.serverLevel().getEntitiesOfClass(LivingEntity.class,
                    player.getBoundingBox().inflate(8.0, 3.0, 8.0))) {
                double d = Math.hypot(target.getX() - player.getX(), target.getZ() - player.getZ());
                if (d <= inner || d > outer || !valid(player, target)) continue;
                if (target instanceof OwnableEntity pet && player.getUUID().equals(pet.getOwnerUUID())) continue;
                if (target.hurt(player.damageSources().playerAttack(player), 12.0F)) {
                    target.setDeltaMovement(0, 0.8, 0);
                    target.hurtMarked = true;
                    burst(player.serverLevel(), target, true);
                    healed += 2.0F;
                }
            }
            if (healed > 0) player.heal(healed);
            sound(player, player.position(), SoundEvents.SLIME_BLOCK_BREAK, 0.6F);
        }
        if (age > 30) state.harvestAge = -1;
    }

    // ---------- Эффекты ----------

    /** Куски мяса: наружу (разрыв) или внутрь (сборка). */
    private static void burst(ServerLevel level, LivingEntity mob, boolean outward) {
        ParticleOptions meat = new ItemParticleOption(ParticleTypes.ITEM, new ItemStack(Items.BEEF));
        ParticleOptions blood = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.REDSTONE_BLOCK.defaultBlockState());
        Vec3 c = mob.position().add(0, mob.getBbHeight() / 2, 0);
        for (int i = 0; i < 30; i++) {
            Vec3 d = new Vec3(mob.getRandom().nextGaussian(), mob.getRandom().nextGaussian(),
                    mob.getRandom().nextGaussian()).normalize();
            Vec3 from = outward ? c : c.add(d.scale(1.8));
            Vec3 v = outward ? d : d.scale(-1);
            // count = 0: частица летит в заданном направлении.
            level.sendParticles(i % 3 == 0 ? blood : meat, from.x, from.y, from.z, 0, v.x, v.y, v.z, 0.25);
        }
    }

    private static void sound(ServerPlayer player, Vec3 pos, SoundEvent sound, float pitch) {
        player.serverLevel().playSound(null, pos.x, pos.y, pos.z, sound, SoundSource.PLAYERS, 1.0F, pitch);
    }

    private static void fx(ServerPlayer player, int kind, int target, Vec3 pos, float progress) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player,
                new Net.Fx(player.getId(), kind, target, pos.x, pos.y, pos.z, progress));
    }
}
