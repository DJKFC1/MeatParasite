package ru.meatparasite.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Колесо способностей: держим R, наводим мышь, отпускаем. */
final class AbilityWheel extends Screen {
    private static final String[] NAMES = {"possess", "grab", "harvest"};
    private static final int DISTANCE = 75, RADIUS = 34;
    private final KeyMapping key;

    AbilityWheel(KeyMapping key) {
        super(Component.translatable("key.meatparasite.ability"));
        this.key = key;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x50200004);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int cx = width / 2;
        int cy = height / 2;
        double dx = mouseX - cx;
        double dy = mouseY - cy;
        if (dx * dx + dy * dy > 20 * 20) {
            // Сектора по 120 градусов, первый сверху.
            double angle = (Math.toDegrees(Math.atan2(dy, dx)) + 90 + 60 + 360) % 360;
            ClientMod.selected = (int) (angle / 120) % 3;
        }
        for (int i = 0; i < 3; i++) {
            double a = Math.toRadians(-90 + i * 120);
            int x = cx + (int) (Math.cos(a) * DISTANCE);
            int y = cy + (int) (Math.sin(a) * DISTANCE);
            boolean on = i == ClientMod.selected;
            disc(graphics, x, y, on ? RADIUS + 5 : RADIUS, on ? 0xFFE0707A : 0xFF3A040C);
            disc(graphics, x, y, on ? RADIUS + 2 : RADIUS - 3, on ? 0xF0901420 : 0xD0600A14);
            graphics.drawCenteredString(font, Component.translatable("ability.meatparasite." + NAMES[i]),
                    x, y - 4, on ? 0xFFFFE0A0 : 0xFFFFFFFF);
        }
        graphics.drawCenteredString(font,
                Component.translatable("ability.meatparasite." + NAMES[ClientMod.selected] + ".hint"),
                cx, cy + DISTANCE + RADIUS, 0xFFFFC0C0);
    }

    private static void disc(GuiGraphics graphics, int cx, int cy, int r, int color) {
        for (int y = -r; y <= r; y++) {
            int half = (int) Math.sqrt(r * r - y * y);
            graphics.fill(cx - half, cy + y, cx + half, cy + y + 1, color);
        }
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (key.matches(keyCode, scanCode)) {
            onClose();
            return true;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }
}
