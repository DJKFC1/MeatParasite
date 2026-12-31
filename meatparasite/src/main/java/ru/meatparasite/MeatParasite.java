package ru.meatparasite;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(MeatParasite.ID)
public class MeatParasite {
    public static final String ID = "meatparasite";
    public static final int SUIT = 1, CLAWS = 2, TENTACLES = 4;
    private static final String TAG = "meatparasite_flags";
    private static final String MASS = "meatparasite_mass";
    public static final float MAX_MASS = 100;

    private static final DeferredRegister<ArmorMaterial> MATERIALS = DeferredRegister.create(Registries.ARMOR_MATERIAL, ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);

    // Пустой список слоёв: надетый паразит не рисуется, то есть невидим.
    private static final DeferredHolder<ArmorMaterial, ArmorMaterial> MATERIAL = MATERIALS.register("parasite", () -> {
        Map<ArmorItem.Type, Integer> defense = new EnumMap<>(ArmorItem.Type.class);
        defense.put(ArmorItem.Type.CHESTPLATE, 2);
        return new ArmorMaterial(defense, 10, SoundEvents.ARMOR_EQUIP_LEATHER,
                () -> Ingredient.of(Items.ROTTEN_FLESH), List.of(), 0.0F, 0.0F);
    });

    public static final DeferredItem<ArmorItem> PARASITE = ITEMS.register("parasite",
            () -> new ArmorItem(MATERIAL, ArmorItem.Type.CHESTPLATE, new Item.Properties().stacksTo(1).fireResistant()));

    public MeatParasite(IEventBus modBus) {
        MATERIALS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(this::registerPayloads);
        modBus.addListener(this::creativeTab);
        Abilities.register();
        NeoForge.EVENT_BUS.addListener(this::playerTick);
        NeoForge.EVENT_BUS.addListener(this::fall);
        NeoForge.EVENT_BUS.addListener(this::eat);
        NeoForge.EVENT_BUS.addListener(this::eatWhenFull);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> sync(e.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent e) -> sync(e.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> sync(e.getEntity()));
        NeoForge.EVENT_BUS.addListener(this::startTracking);
    }

    private void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.COMBAT) event.accept(PARASITE.get());
    }

    private void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("3");
        registrar.playToClient(Net.Morph.TYPE, Net.Morph.CODEC, (msg, ctx) -> ctx.enqueueWork(() -> {
            if (msg.data().isEmpty()) Net.CLIENT_MORPHS.remove(msg.entityId());
            else Net.CLIENT_MORPHS.put(msg.entityId(), msg.data());
            var entity = ctx.player().level().getEntity(msg.entityId());
            if (entity != null) entity.refreshDimensions();
        }));
        registrar.playToClient(Net.Mass.TYPE, Net.Mass.CODEC,
                (msg, ctx) -> ctx.enqueueWork(() -> Net.clientMass = msg.value()));
        registrar.playToClient(Net.Fx.TYPE, Net.Fx.CODEC,
                (msg, ctx) -> ctx.enqueueWork(() -> Net.FX_HANDLER.accept(msg)));
        registrar.playToServer(Net.Action.TYPE, Net.Action.CODEC, (msg, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player) toggle(player, msg.ability());
        }));
        registrar.playToClient(Net.Sync.TYPE, Net.Sync.CODEC,
                (msg, ctx) -> ctx.enqueueWork(() -> Net.CLIENT_FLAGS.put(msg.entityId(), msg.flags())));
    }

    public static int flags(Player player) {
        return player.getPersistentData().getInt(TAG);
    }

    private static boolean wears(Player player) {
        return player.getItemBySlot(EquipmentSlot.CHEST).is(PARASITE.get());
    }

    private static void setFlags(Player player, int flags) {
        player.getPersistentData().putInt(TAG, flags);
        sync(player);
    }

    public static float mass(Player player) {
        var data = player.getPersistentData();
        return data.contains(MASS) ? data.getFloat(MASS) : MAX_MASS;
    }

    private static void setMass(ServerPlayer player, float value) {
        float old = mass(player);
        float now = Math.max(0, Math.min(MAX_MASS, value));
        player.getPersistentData().putFloat(MASS, now);
        if ((int) Math.ceil(old) != (int) Math.ceil(now)) sendMass(player);
    }

    private static void sendMass(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new Net.Mass(mass(player)));
    }

    private static boolean rawMeat(ItemStack stack) {
        return stack.is(Items.BEEF) || stack.is(Items.PORKCHOP) || stack.is(Items.CHICKEN)
                || stack.is(Items.MUTTON) || stack.is(Items.RABBIT);
    }

    private void eat(LivingEntityUseItemEvent.Finish event) {
        if (event.getEntity() instanceof ServerPlayer player && wears(player) && rawMeat(event.getItem())) {
            setMass(player, mass(player) + 25);
        }
    }

    /** Сырое мясо можно есть и при полном голоде, пока паразит не сыт. */
    private void eatWhenFull(PlayerInteractEvent.RightClickItem event) {
        Player player = event.getEntity();
        float mass = player.level().isClientSide ? Net.clientMass : mass(player);
        if (wears(player) && rawMeat(event.getItemStack()) && !player.canEat(false) && mass < MAX_MASS) {
            player.startUsingItem(event.getHand());
            event.setCancellationResult(InteractionResult.CONSUME);
            event.setCanceled(true);
        }
    }

    static void keepOnlySuit(ServerPlayer player) {
        setFlags(player, flags(player) & SUIT);
    }

    private static void sync(Player player) {
        if (player instanceof ServerPlayer sp) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(sp, new Net.Sync(sp.getId(), flags(sp)));
            sendMass(sp);
            Abilities.applyStats(sp);
            sp.refreshDimensions();
            Abilities.syncMorph(sp);
        }
    }

    private void startTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof Player target && event.getEntity() instanceof ServerPlayer viewer) {
            PacketDistributor.sendToPlayer(viewer, new Net.Sync(target.getId(), flags(target)));
            PacketDistributor.sendToPlayer(viewer, new Net.Morph(target.getId(), Abilities.morph(target)));
        }
    }

    private static void toggle(ServerPlayer player, int ability) {
        if (!wears(player) || player.isSpectator()) return;
        int flags = flags(player);
        if (ability >= Abilities.POSSESS) {
            if ((flags & SUIT) != 0) Abilities.use(player, ability);
            return;
        }
        if (Abilities.isMorphed(player) && ability != SUIT) return;
        if (ability == SUIT) {
            if ((flags & SUIT) != 0) {
                Abilities.cancel(player);
                Abilities.release(player);
            }
            if ((flags & SUIT) == 0 && !player.isCreative() && mass(player) < 5) {
                player.displayClientMessage(Component.translatable("message.meatparasite.hungry"), true);
                return;
            }
            flags = (flags & SUIT) != 0 ? 0 : SUIT;
            squelch(player, 40);
        } else if ((ability == CLAWS || ability == TENTACLES) && (flags & SUIT) != 0) {
            flags ^= ability;
            squelch(player, 12);
        } else {
            return;
        }
        setFlags(player, flags);
    }

    private static void squelch(ServerPlayer player, int particles) {
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SLIME_BLOCK_PLACE,
                SoundSource.PLAYERS, 1.0F, 0.6F);
        player.serverLevel().sendParticles(
                new BlockParticleOption(ParticleTypes.BLOCK, Blocks.NETHER_WART_BLOCK.defaultBlockState()),
                player.getX(), player.getY() + 1.0, player.getZ(), particles, 0.3, 0.5, 0.3, 0.05);
    }

    private void playerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (flags(player) != 0 && !wears(player)) {
            Abilities.cancel(player);
            Abilities.release(player);
            setFlags(player, 0);
        }
        if ((flags(player) & SUIT) != 0 && !player.isCreative() && !player.isSpectator()) {
            // Полной шкалы хватает на 5 минут, со щупальцами или в чужом теле — вдвое меньше.
            boolean heavy = (flags(player) & TENTACLES) != 0 || Abilities.isMorphed(player);
            setMass(player, mass(player) - (heavy ? 2 : 1) * MAX_MASS / 6000);
            if (mass(player) <= 0) {
                Abilities.cancel(player);
                Abilities.release(player);
                setFlags(player, 0);
                squelch(player, 40);
                player.displayClientMessage(Component.translatable("message.meatparasite.hungry"), true);
            }
        }
        int flags = flags(player);
        boolean suit = (flags & SUIT) != 0;

        modifier(player, Attributes.ARMOR, "armor", 10, AttributeModifier.Operation.ADD_VALUE, suit);
        modifier(player, Attributes.MOVEMENT_SPEED, "speed", 0.25, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, suit);
        modifier(player, Attributes.JUMP_STRENGTH, "jump", 0.18, AttributeModifier.Operation.ADD_VALUE, suit);
        modifier(player, Attributes.SAFE_FALL_DISTANCE, "safe_fall", 6, AttributeModifier.Operation.ADD_VALUE, suit);
        modifier(player, Attributes.ATTACK_DAMAGE, "claws", 8, AttributeModifier.Operation.ADD_VALUE,
                (flags & CLAWS) != 0 && player.getMainHandItem().isEmpty());

        if ((flags & TENTACLES) != 0) player.resetFallDistance();
        // Паразит питается носителем.
        if (suit) player.causeFoodExhaustion((flags & TENTACLES) != 0 ? 0.012F : 0.004F);
    }

    private static void modifier(ServerPlayer player, Holder<Attribute> attribute, String name, double amount,
                                 AttributeModifier.Operation operation, boolean active) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) return;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(ID, name);
        if (active) {
            if (!instance.hasModifier(id)) instance.addTransientModifier(new AttributeModifier(id, amount, operation));
        } else if (instance.hasModifier(id)) {
            instance.removeModifier(id);
        }
    }

    private void fall(LivingFallEvent event) {
        if (event.getEntity() instanceof Player player && (flags(player) & TENTACLES) != 0) event.setCanceled(true);
    }
}
