package ru.meatparasite.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderArmEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import ru.meatparasite.MeatParasite;
import ru.meatparasite.Net;

@Mod(value = MeatParasite.ID, dist = Dist.CLIENT)
public class ClientMod {
    private static final String CATEGORY = "key.categories.meatparasite";
    private static final KeyMapping SUIT_KEY = key("suit", GLFW.GLFW_KEY_N);
    private static final KeyMapping CLAWS_KEY = key("claws", GLFW.GLFW_KEY_Q);
    private static final KeyMapping TENTACLE_KEY = key("tentacles", GLFW.GLFW_KEY_E);
    private static final ResourceLocation OVERLAY = id("textures/gui/flesh_overlay.png");

    /** Плавные анимации: {костюм, когти}, текущие и прошлого тика. */
    static final class Anim {
        float suit, suitOld, claws, clawsOld;
    }

    static final Map<Integer, Anim> ANIMS = new HashMap<>();

    public ClientMod(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent e) -> {
            e.register(SUIT_KEY);
            e.register(CLAWS_KEY);
            e.register(TENTACLE_KEY);
        });
        modBus.addListener((EntityRenderersEvent.RegisterLayerDefinitions e) -> {
            e.registerLayerDefinition(SuitModels.SUIT, SuitModels::suitLayer);
            e.registerLayerDefinition(SuitModels.CLAWS, SuitModels::clawLayer);
        });
        modBus.addListener((EntityRenderersEvent.AddLayers e) -> {
            SuitModels.bake(e.getEntityModels());
            for (var skin : e.getSkins()) {
                EntityRenderer<?> found = e.getSkin(skin);
                if (found instanceof PlayerRenderer renderer) {
                    renderer.addLayer(new SuitLayer(renderer));
                }
            }
        });
        modBus.addListener((RegisterGuiLayersEvent e) -> e.registerBelowAll(id("flesh"), ClientMod::overlay));

        NeoForge.EVENT_BUS.addListener(ClientMod::onKey);
        NeoForge.EVENT_BUS.addListener(ClientMod::clientTick);
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Pre e) -> {
            if (e.getEntity() instanceof LocalPlayer player && (flags(player) & MeatParasite.TENTACLES) != 0) {
                Tentacles.carry(player);
            }
        });
        NeoForge.EVENT_BUS.addListener(ClientMod::renderArm);
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent e) -> {
            if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) Tentacles.render(e);
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            Net.CLIENT_FLAGS.clear();
            ANIMS.clear();
            Tentacles.clear();
        });
    }

    private static KeyMapping key(String name, int code) {
        return new KeyMapping("key.meatparasite." + name, KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM, code, CATEGORY);
    }

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MeatParasite.ID, path);
    }

    static int flags(Player player) {
        return Net.CLIENT_FLAGS.getOrDefault(player.getId(), 0);
    }

    private static void onKey(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getAction() != GLFW.GLFW_PRESS || mc.player == null || mc.screen != null) return;
        int key = event.getKey();
        int scan = event.getScanCode();

        if (SUIT_KEY.matches(key, scan)) send(MeatParasite.SUIT);

        // Без костюма Q и E работают как обычно. Shift+Q / Shift+E — ванильные действия и в костюме.
        if ((flags(mc.player) & MeatParasite.SUIT) == 0 || mc.options.keyShift.isDown()) return;
        if (CLAWS_KEY.matches(key, scan)) {
            while (mc.options.keyDrop.consumeClick()) { }
            send(MeatParasite.CLAWS);
        }
        if (TENTACLE_KEY.matches(key, scan)) {
            while (mc.options.keyInventory.consumeClick()) { }
            send(MeatParasite.TENTACLES);
        }
    }

    private static void send(int ability) {
        PacketDistributor.sendToServer(new Net.Action(ability));
    }

    private static void clientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.isPaused()) return;
        for (Player player : mc.level.players()) {
            int flags = flags(player);
            Anim a = ANIMS.computeIfAbsent(player.getId(), k -> new Anim());
            a.suitOld = a.suit;
            a.clawsOld = a.claws;
            a.suit = approach(a.suit, (flags & MeatParasite.SUIT) != 0, 0.08F);
            a.claws = approach(a.claws, (flags & MeatParasite.CLAWS) != 0, 0.25F);
            Tentacles.tick(player, (flags & MeatParasite.TENTACLES) != 0);
        }
        // Сердцебиение в режиме костюма.
        if ((flags(mc.player) & MeatParasite.SUIT) != 0 && mc.player.tickCount % 30 == 0) {
            mc.player.playSound(SoundEvents.WARDEN_HEARTBEAT, 0.35F, 1.1F);
        }
    }

    private static float approach(float value, boolean on, float step) {
        return on ? Math.min(1.0F, value + step) : Math.max(0.0F, value - step);
    }

    private static void overlay(GuiGraphics graphics, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Anim a = ANIMS.get(mc.player.getId());
        if (a == null) return;
        float partial = delta.getGameTimeDeltaPartialTick(false);
        float strength = a.suitOld + (a.suit - a.suitOld) * partial;
        if (strength <= 0.0F) return;

        float beat = (float) Math.pow(Math.max(0.0, Math.sin((mc.player.tickCount + partial) * Math.PI / 15.0)), 6);
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();
        // При включении мясо наползает от краёв, потом пульсирует.
        float grow = 1.0F + (1.0F - strength) * 0.6F + 0.04F * (1.0F - beat);
        int dw = (int) (w * grow);
        int dh = (int) (h * grow);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        graphics.setColor(1.0F, 1.0F, 1.0F, strength * (0.85F + 0.15F * beat));
        graphics.blit(OVERLAY, (w - dw) / 2, (h - dh) / 2, -90, 0.0F, 0.0F, dw, dh, dw, dh);
        graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.disableBlend();
    }

    /** renderRightHand/renderLeftHand внутри снова вызывают RenderArmEvent. */
    private static boolean renderingArm;

    private static void renderArm(RenderArmEvent event) {
        if (renderingArm) return;
        var player = event.getPlayer();
        Anim a = ANIMS.get(player.getId());
        if (a == null || a.suit <= 0.0F) return;
        if (!(Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(player)
                instanceof PlayerRenderer renderer)) return;
        event.setCanceled(true);
        renderingArm = true;
        try {
            SuitModels.renderFirstPersonArm(renderer, event.getPoseStack(), event.getMultiBufferSource(),
                    event.getPackedLight(), player, event.getArm(), a);
        } finally {
            renderingArm = false;
        }
    }
}
