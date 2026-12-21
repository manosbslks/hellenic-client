package gr.hellenic.client.controllers;

import gr.hellenic.client.common.Events;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

public class SplashController {

    public static final SplashController instance = new SplashController();
    private static final Identifier COAST = Identifier.fromNamespaceAndPath("hellenicclient", "textures/gui/aegean.png");
    private static final Identifier LOGO = Identifier.fromNamespaceAndPath("hellenicclient", "textures/gui/logo.png");
    private static final Style BOLD = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("hellenicclient", "ui_bold")));
    private static final Style NORMAL = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("hellenicclient", "ui")));
    private static final Component TITLE = label("HELLENIC", true);
    private static final Component CLIENT = label("C L I E N T", true);
    private static final Component VERSION = label("v14", false);
    private static final Component BUILD = label("1.21.11", false);
    private static final Component LOADING = label("Loading world", true);
    private static final Component TERRAIN = label("Downloading terrain", true);
    private static final Component READY = label("Ready to play", true);

    private boolean shown;

    private SplashController() {
        Events.ClientTickEnd.add(this::onTick);
    }

    private void onTick() {
        if (shown) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        shown = true;
        if (!(mc.screen instanceof LevelLoadingScreen) && mc.level == null) {
            mc.setOverlay(new SplashOverlay());
        }
    }

    private static Component label(String text, boolean bold) {
        return Component.literal(text).withStyle(bold ? BOLD : NORMAL);
    }

    private static void text(GuiGraphics g, Component label, float x, float y, float scale, int color) {
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        g.drawString(Minecraft.getInstance().font, label, 0, 0, color, false);
        g.pose().popMatrix();
    }

    // The title intro has no simulated progress. Only world loads report progress.
    public static void draw(GuiGraphics g, LevelLoadTracker tracker, float opacity) {
        int w = g.guiWidth(), h = g.guiHeight();
        int a = Math.clamp(Math.round(opacity * 255), 0, 255);
        if (a < 5) return;
        int white = a << 24 | 0xF9FAFF;
        int cyan = a << 24 | 0x23E5F8;
        int muted = a << 24 | 0xBDD2E2;
        float cover = Math.max(w / 1672f, h / 941f);
        int iw = (int) Math.ceil(1672 * cover), ih = (int) Math.ceil(941 * cover);
        g.blit(RenderPipelines.GUI_TEXTURED, COAST, (w - iw) / 2, (h - ih) / 2,
                0, 0, iw, ih, 1672, 941, 1672, 941, a << 24 | 0xFFFFFF);
        g.fillGradient(0, 0, w, h, (a / 12 << 24) | 0x050A14, (a / 2 << 24) | 0x020914);

        float scale = Math.min(w / 540f, h / 304f);
        g.pose().pushMatrix();
        g.pose().scale(scale, scale);
        int x = Math.round(w / scale * 0.083f), mid = Math.round(h / scale * 0.47f);
        int base = Math.round(h / scale) - 30;
        g.blit(RenderPipelines.GUI_TEXTURED, LOGO, x, mid - 61, 0, 0, 39, 39, 256, 256, 256, 256, white);
        text(g, TITLE, x - 1, mid - 13, 3.65f, white);
        text(g, CLIENT, x + 1, mid + 35, 1.25f, cyan);
        g.fill(x + 78, mid + 37, x + 79, mid + 50, (a / 2 << 24) | 0xBDD2E2);
        text(g, VERSION, x + 88, mid + 35, 1.22f, muted);
        text(g, BUILD, w / scale - x - 31, base - 4, 0.95f, muted);
        if (tracker != null) {
            boolean ready = tracker.isLevelReady();
            boolean progress = tracker.hasProgress();
            text(g, ready ? READY : progress ? LOADING : TERRAIN, x, base - 19, 1f, white);
            int length = 165;
            g.fill(x, base, x + length, base + 2, 0x554F718D);
            if (progress || ready) {
                int filled = ready ? length : Math.round(length * Math.clamp(tracker.serverProgress(), 0f, 1f));
                if (filled > 0) g.fill(x, base, x + filled, base + 2, cyan);
            } else {
                int offset = (int) (67 * (1 + Math.sin(System.nanoTime() * 4e-9)));
                g.fill(x + offset, base, x + offset + 30, base + 2, cyan);
            }
        }
        g.pose().popMatrix();
    }

    private static class SplashOverlay extends Overlay {
        private final long start = System.nanoTime();

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            float seconds = (System.nanoTime() - start) * 1e-9f;
            if (seconds >= 1.65f) {
                Minecraft.getInstance().setOverlay(null);
                return;
            }
            float t = Math.clamp((1.65f - seconds) / 0.4f, 0f, 1f);
            draw(g, null, t * t * (3 - 2 * t));
        }
    }
}
