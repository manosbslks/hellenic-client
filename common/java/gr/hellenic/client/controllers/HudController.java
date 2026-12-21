package gr.hellenic.client.controllers;

import com.mojang.blaze3d.platform.InputConstants;
import gr.hellenic.client.common.Events;
import gr.hellenic.client.common.IKeyBindingRegistry;
import gr.hellenic.client.common.events.RenderGuiEvent;
import gr.hellenic.client.configs.Config;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.configs.ModuleStateProvider;
import gr.hellenic.client.menu.WebModules;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gr.hellenic.client.mixins.common.accessors.GuiGraphicsAccessor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import org.joml.Matrix3x2f;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * In-game HUD: "Hellenic Client" watermark (top-left) and the ArrayList of enabled modules (top-right).
 * Toggle with the (unbound by default) "Toggle HUD" key in Controls.
 *
 * Performance: the per-frame render only draws cached sequences. The enabled-module check runs every 10 ticks as plain
 * boolean reads (reflection is resolved once) and the list is rebuilt only when the set of enabled modules changes.
 */
public class HudController {

    public static final HudController instance = new HudController();

    private static final Style STYLE = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("hellenicclient", "ui")));
    private static final Style STYLE_BOLD = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("hellenicclient", "ui_bold")));
    private static final Identifier LOGO = Identifier.fromNamespaceAndPath("hellenicclient", "textures/gui/logo.png");

    private static final int CYAN = 0xFF18E3F3;
    private static final int WHITE = 0xFFF9FAFF;
    private static final int SURFACE = 0xDB0C0D13;
    private static final int ROW = 15;
    private static final int PAD = 9;
    private static final Identifier GLYPHS = Identifier.fromNamespaceAndPath("hellenicclient", "textures/gui/graphite.png");

    private record Entry(FormattedCharSequence text, int width) {}

    /** config field -> module key, resolved once so reflection never runs while playing. */
    private record Source(Field field, String key) {}

    private final Minecraft mc = Minecraft.getInstance();
    private final KeyMapping toggleKey;

    private final List<Source> sources = new ArrayList<>();
    private final Map<String, WebModules.Def> defs = new HashMap<>();
    private final Set<String> activeKeys = new HashSet<>();
    private final Set<String> lastKeys = new HashSet<>();

    private List<Entry> entries = List.of();
    private FormattedCharSequence brand;
    private int brandWidth;
    private FormattedCharSequence frameRate, heading;
    private int lastFps = -1, fpsWidth, headingWidth;
    private boolean enabled = true;
    private int tickCounter;

    private HudController() {
        toggleKey = new KeyMapping(
                "key.hellenicclient.hud",
                InputConstants.Type.KEYSYM,
                InputConstants.UNKNOWN.getValue(),
                KeyBindingsController.instance.category);

        Events.RegisterKeyBindings.add(this::onRegisterKeyBindings);
        Events.AfterHandleKeyBindings.add(this::onHandleKeyBindings);
        Events.ClientTickEnd.add(this::onTick);
        Events.PostRenderGui.add(this::render);
    }

    public boolean isHudEnabled() {
        return enabled;
    }

    public void toggleHud() {
        enabled = !enabled;
        tickCounter = 10; // refresh the list on the next tick when turned back on
    }

    private void onRegisterKeyBindings(IKeyBindingRegistry registry) {
        registry.register(toggleKey);
    }

    private void onHandleKeyBindings() {
        while (toggleKey.consumeClick()) {
            toggleHud();
        }
    }

    private void resolveSources() {
        for (WebModules.Def d : WebModules.ALL) {
            defs.put(d.component(), d);
        }
        for (Field field : Config.class.getDeclaredFields()) {
            Class<?> type = field.getType();
            if (!ModuleStateProvider.class.isAssignableFrom(type)) {
                continue;
            }
            String key = type.getSimpleName();
            if (key.endsWith("Config")) {
                key = key.substring(0, key.length() - 6);
                if (key.equals("Blocks")) {
                    key = "BlockESP";
                }
                if (key.equals("Entities")) {
                    key = "EntityESP";
                }
            }
            // the cape is cosmetic and on by default, it would just sit in the list forever
            if (defs.containsKey(key) && !key.equals("HellenicCape")) {
                sources.add(new Source(field, key));
            }
        }
    }

    /** Every 10 ticks: boolean checks only; the list is rebuilt just when the enabled set changed. */
    private void onTick() {
        if (!enabled || mc.player == null || ++tickCounter < 10) {
            return;
        }
        tickCounter = 0;
        if (sources.isEmpty()) {
            resolveSources();
        }

        int fps = mc.getFps();
        if (lastFps != fps) {
            lastFps = fps;
            frameRate = text(fps + " FPS", STYLE_BOLD);
            fpsWidth = mc.font.width(frameRate);
        }
        Config config = ConfigStore.instance.getConfig();
        activeKeys.clear();
        for (Source src : sources) {
            try {
                if (((ModuleStateProvider) src.field().get(config)).isEnabled()) {
                    activeKeys.add(src.key());
                }
            } catch (Throwable ignored) {
            }
        }
        if (activeKeys.equals(lastKeys)) {
            return;
        }
        lastKeys.clear();
        lastKeys.addAll(activeKeys);

        Font font = mc.font;
        List<Entry> list = new ArrayList<>(activeKeys.size());
        for (String key : activeKeys) {
            FormattedCharSequence seq = Component.literal(defs.get(key).name()).withStyle(STYLE).getVisualOrderText();
            list.add(new Entry(seq, font.width(seq)));
        }
        list.sort(Comparator.comparingInt(Entry::width).reversed());

        entries = list;
        heading = text("ACTIVE   /   " + list.size(), STYLE_BOLD);
        headingWidth = font.width(heading);
    }

    private static FormattedCharSequence text(String value, Style style) {
        return Component.literal(value).withStyle(style).getVisualOrderText();
    }

    // A single GUI submission for both panels, including their dividers and row indicators.
    private record Backgrounds(int brandEnd, int separator, int left, int right, int count,
                               Matrix3x2f pose, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public ScreenRectangle scissorArea() { return null; }

        @Override
        public void buildVertices(VertexConsumer vc) {
            panel(vc, PAD, brandEnd, PAD + 26);
            quad(vc, separator, PAD + 6, separator + 1, PAD + 20, 0x88545A68);
            if (count == 0) return;
            panel(vc, left, right, PAD + 27 + count * ROW);
            quad(vc, left + 9, PAD + 19, right - 9, PAD + 20, 0x80565A67);
            for (int i = 0; i < count; i++) {
                int y = PAD + 29 + i * ROW;
                quad(vc, left + 10, y, left + 13, y + 3, CYAN);
            }
        }

        private void panel(VertexConsumer vc, int x, int end, int bottom) {
            quad(vc, x + 3, PAD, end - 3, PAD + 1, SURFACE);
            quad(vc, x + 1, PAD + 1, end - 1, PAD + 3, SURFACE);
            quad(vc, x, PAD + 3, end, bottom - 3, SURFACE);
            quad(vc, x + 1, bottom - 3, end - 1, bottom - 1, SURFACE);
            quad(vc, x + 3, bottom - 1, end - 3, bottom, SURFACE);
        }

        private void quad(VertexConsumer vc, int x, int y, int end, int bottom, int color) {
            vc.addVertexWith2DPose(pose, x, y).setColor(color);
            vc.addVertexWith2DPose(pose, x, bottom).setColor(color);
            vc.addVertexWith2DPose(pose, end, bottom).setColor(color);
            vc.addVertexWith2DPose(pose, end, y).setColor(color);
        }
    }

    private void render(RenderGuiEvent event) {
        if (!enabled || mc.player == null || mc.options.hideGui || mc.screen != null) return;
        GuiGraphics g = event.graphics();
        Font font = mc.font;
        if (brand == null) {
            brand = text("HELLENIC", STYLE_BOLD);
            brandWidth = font.width(brand);
        }
        if (frameRate == null) {
            frameRate = text(mc.getFps() + " FPS", STYLE_BOLD);
            fpsWidth = font.width(frameRate);
        }

        // Stable relative size, independent of the vanilla hotbar scale.
        float scale = Math.min(g.guiWidth() / 820f, g.guiHeight() / 460f);
        int right = Math.round(g.guiWidth() / scale) - PAD;
        int maxRows = Math.max(0, ((int) (g.guiHeight() / scale) - PAD - 82) / ROW);
        int count = Math.min(entries.size(), maxRows);
        int left = right - 30 - Math.max(headingWidth, count == 0 ? 0 : entries.getFirst().width());
        int separator = PAD + 34 + brandWidth;
        int brandEnd = separator + 32 + fpsWidth;
        g.pose().pushMatrix();
        g.pose().scale(scale, scale);
        Matrix3x2f pose = new Matrix3x2f(g.pose());
        ScreenRectangle bounds = new ScreenRectangle(PAD, PAD, (count == 0 ? brandEnd : right) - PAD,
                27 + count * ROW).transformMaxBounds(pose);
        ((GuiGraphicsAccessor) g).getGuiRenderState_CU()
                .submitGuiElement(new Backgrounds(brandEnd, separator, left, right, count, pose, bounds));

        g.blit(RenderPipelines.GUI_TEXTURED, LOGO, PAD + 4, PAD + 4, 0, 0, 18, 18, 256, 256, 256, 256);
        g.drawString(font, brand, PAD + 26, PAD + 7, WHITE, false);
        g.blit(RenderPipelines.GUI_TEXTURED, GLYPHS, separator + 6, PAD + 6, 512, 128, 14, 14, 128, 128, 1024, 512, CYAN);
        g.drawString(font, frameRate, separator + 24, PAD + 7, CYAN, false);
        if (count > 0) {
            g.drawString(font, heading, left + 10, PAD + 4, CYAN, false);
            for (int i = 0; i < count; i++) {
                g.drawString(font, entries.get(i).text(), left + 19, PAD + 24 + i * ROW, WHITE, false);
            }
        }
        g.pose().popMatrix();
    }
}
