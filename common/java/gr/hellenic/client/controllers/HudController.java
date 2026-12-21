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
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Transparent HUD. Only collect active modules when their optional list is visible. */
public class HudController {

    public static final HudController instance = new HudController();

    private static final Style STYLE = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("hellenicclient", "ui")));
    private static final Style STYLE_BOLD = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("hellenicclient", "ui_bold")));
    private static final int CYAN = 0xFF52F5FF;
    private static final int WHITE = 0xFFF9FAFF;
    private static final int PAD = 10;
    private static final int ROW = 14;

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
    private FormattedCharSequence watermark;
    private int displayedFps = Integer.MIN_VALUE;
    private int tickCounter = 10;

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
        return ConfigStore.instance.getConfig().hudConfig.enabled;
    }

    public void toggleHud() {
        ConfigStore.instance.getConfig().hudConfig.enabled = !isHudEnabled();
        ConfigStore.instance.requestWrite();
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
        if (!visible() || !ConfigStore.instance.getConfig().hudConfig.showModules) {
            tickCounter = 10;
            return;
        }
        if (++tickCounter < 10) {
            return;
        }
        tickCounter = 0;
        if (sources.isEmpty()) {
            resolveSources();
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
    }

    private boolean visible() {
        return mc.player != null && mc.screen == null && !mc.options.hideGui
                && isHudEnabled() && !mc.getDebugOverlay().showDebugScreen();
    }

    private void render(RenderGuiEvent event) {
        if (!visible()) return;
        var hud = ConfigStore.instance.getConfig().hudConfig;
        int fps = hud.showFps ? mc.getFps() : -1;
        if (fps != displayedFps) {
            var line = Component.literal("Hellenic").withStyle(STYLE_BOLD.withColor(WHITE & 0xFFFFFF));
            if (hud.showFps) {
                line.append(Component.literal("  ·  ").withStyle(STYLE_BOLD.withColor(CYAN & 0xFFFFFF)));
                line.append(Component.literal(fps + " FPS").withStyle(STYLE.withColor(WHITE & 0xFFFFFF)));
            }
            watermark = line.getVisualOrderText();
            displayedFps = fps;
        }

        GuiGraphics g = event.graphics();
        float scale = Math.min(g.guiWidth() / 900f, g.guiHeight() / 506f);
        g.pose().pushMatrix();
        try {
            g.pose().scale(scale, scale);
            g.drawString(mc.font, watermark, PAD, PAD, WHITE, true);
            if (hud.showModules) {
                int right = Math.round(g.guiWidth() / scale) - PAD;
                int count = Math.min(entries.size(), ((int) (g.guiHeight() / scale) - PAD - 82) / ROW);
                for (int i = 0; i < count; i++) {
                    Entry entry = entries.get(i);
                    g.drawString(mc.font, entry.text(), right - entry.width(), PAD + i * ROW, WHITE, true);
                }
            }
        } finally {
            g.pose().popMatrix();
        }
    }
}
