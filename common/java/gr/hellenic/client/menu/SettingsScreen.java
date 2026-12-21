package gr.hellenic.client.menu;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ItemLike;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/** Reusable in-game list, picker and editor. Only materialize rows on navigation or edits. */
abstract class SettingsScreen extends Screen {
    @FunctionalInterface interface Action { void run() throws Throwable; }
    @FunctionalInterface interface Accept<T> { void apply(T value) throws Throwable; }
    @FunctionalInterface interface Task<T> { T run() throws Throwable; }

    private record Row(String name, String value, int color, Action action, String search, ItemLike item) {}
    private final java.util.Map<String,Component> labels = new java.util.HashMap<>();
    private final java.util.Map<ItemLike,net.minecraft.world.item.ItemStack> icons = new java.util.HashMap<>();
    private static class Page {
        final String title;
        final Action build;
        String query = "";
        int offset;
        Page(String title, Action build) { this.title = title; this.build = build; }
    }
    private final Screen parent;
    private final ArrayDeque<Page> stack = new ArrayDeque<>();
    private final List<Row> rows = new ArrayList<>(), shown = new ArrayList<>();
    private static final int STEP = 23, WHITE = 0xfff4f6fb, MUTED = 0xffabb4c6;
    static final int CYAN = 0xff33e6ee, RED = 0xffff8287;
    private int x, y, w, h, start, capacity, selected = -1;
    private EditBox input;
    private MultiLineEditBox multiline;
    private String error = "", prompt, draft;
    private Accept<String> save;
    private Accept<InputConstants.Key> capture;
    private boolean multi, busy;
    private Action reference;
    private boolean showingReferences;
    private String refQuery = "";
    private int refOffset;

    abstract void populate() throws Throwable;

    SettingsScreen(Screen parent, String title) {
        super(Component.literal(title));
        this.parent = parent;
        stack.push(new Page(title, this::populate));
    }

    @Override protected void init() {
        w = Math.min(520, width - Math.max(18, width / 8));
        h = Math.min(350, height - Math.max(20, height / 7));
        x = (width - w) / 2;
        y = (height - h) / 2;
        start = y + 61;
        capacity = Math.max(1, (h - 88) / STEP);
        refresh();
    }

    final void page(String title, Action build) {
        stack.push(new Page(title, build));
        refresh();
    }

    final void row(String name, String value, Action action) {
        row(name, value, action == null ? MUTED : CYAN, action);
    }

    final void row(String name, String value, int color, Action action) {
        rows.add(new Row(name, value, color, action, (name + " " + value).toLowerCase(Locale.ROOT), null));
    }

    final void itemRow(ItemLike item, String name, String value, Action action) {
        rows.add(new Row(name,value,CYAN,action,(name + " " + value).toLowerCase(Locale.ROOT),item));
    }

    final void info(String message) {
        for (String line : message.split("\\R")) {
            String rest = line.trim();
            while (!rest.isEmpty()) {
                int n = font.substrByWidth(Component.literal(rest).withStyle(HellenicMenuScreen.STYLE), w - 42).getString().length();
                if (n <= 0) break;
                if (n < rest.length() && rest.lastIndexOf(' ', n) > n / 2) n = rest.lastIndexOf(' ', n);
                row(rest.substring(0, n), "", null);
                rest = rest.substring(n).stripLeading();
            }
        }
    }

    final void confirm(String question, Action action) {
        page("Confirm", () -> {
            info(question);
            row("Cancel", "Back", this::back);
            row("Confirm", "Apply", RED, () -> { action.run(); back(); });
        });
    }

    final void edit(String title, String value, Accept<String> apply) {
        editor(title, value, false, apply, null);
    }

    final void editor(String title, String value, boolean multi, Accept<String> apply, Action docs) {
        this.multi = multi;
        this.prompt = title;
        this.save = apply;
        this.reference = docs;
        this.draft = value;
        refQuery = "";
        refOffset = 0;
        refresh();
    }

    final void recordKey(Accept<InputConstants.Key> apply) {
        capture = apply;
        refresh();
    }

    private void updateFilter(String query) {
        shown.clear();
        String needle = query.strip().toLowerCase(Locale.ROOT);
        for (Row r : rows) if (r.search.contains(needle)) shown.add(r);
        selected = -1;
        scrollTo(offset());
    }

    private int offset() { return showingReferences ? refOffset : stack.peek().offset; }
    private void scrollTo(int n) {
        int value = Math.clamp(n, 0, Math.max(0, shown.size() - capacity));
        if (showingReferences) refOffset = value;
        else stack.peek().offset = value;
    }

    final void refresh() {
        clearWidgets();
        labels.clear();
        icons.clear();
        setFocused(null);
        error = "";
        input = null;
        multiline = null;
        rows.clear();
        shown.clear();
        selected = -1;
        if (capture != null || busy) return;
        if (save != null && !showingReferences) {
            if (multi) {
                multiline = addRenderableWidget(MultiLineEditBox.builder()
                        .setX(x + 12).setY(y + 34).setTextShadow(false)
                        .setTextColor(WHITE).setCursorColor(CYAN)
                        .build(font, w - 24, h - 68, Component.literal(prompt)));
                multiline.setCharacterLimit(Math.max(262144, draft.length()));
                multiline.setValue(draft);
                multiline.setValueListener(s -> draft = s);
                setInitialFocus(multiline);
            } else {
                input = field(y + 51);
                input.setMaxLength(Math.max(4096, draft.length()));
                input.setValue(draft);
                input.setHighlightPos(0);
                input.setResponder(s -> draft = s);
                setInitialFocus(input);
            }
            return;
        }
        Page p = stack.peek();
        perform(showingReferences ? reference : p.build);
        input = field(y + 32);
        input.setMaxLength(128);
        input.setHint(Component.literal("Search..."));
        String query = showingReferences ? refQuery : p.query;
        input.setValue(query);
        input.setResponder(s -> {
            if (showingReferences) refQuery = s; else p.query = s;
            scrollTo(0);
            updateFilter(s);
        });
        updateFilter(query);
        setInitialFocus(input);
    }

    private EditBox field(int top) {
        return addRenderableWidget(new EditBox(font, x + 13, top, w - 26, 19, Component.literal("Value")));
    }

    final void perform(Action action) {
        if (action == null || busy) return;
        try {
            error = "";
            action.run();
        } catch (Throwable t) {
            String message = t.getMessage();
            error = message == null || message.isBlank() ? t.getClass().getSimpleName() : message.replace('\n', ' ');
        }
    }

    /** Never block the render thread on work that needs the next client tick. */
    final <T> void async(Task<T> work, Accept<T> done) {
        busy = true;
        refresh();
        CompletableFuture.runAsync(() -> {
            try {
                T result = work.run();
                minecraft.execute(() -> {
                    busy = false;
                    if (minecraft.screen == this) {
                        refresh();
                        perform(() -> done.apply(result));
                    }
                });
            } catch (Throwable t) {
                minecraft.execute(() -> {
                    busy = false;
                    if (minecraft.screen == this) {
                        refresh();
                        perform(() -> { throw t; });
                    }
                });
            }
        });
    }

    final void home() {
        while (stack.size() > 1) stack.pop();
        refresh();
    }

    final void back() {
        if (busy) { minecraft.setScreen(parent); return; }
        if (showingReferences) showingReferences = false;
        else if (save != null || capture != null) {
            save = null;
            reference = null;
            capture = null;
        } else if (stack.size() > 1) stack.pop();
        else { minecraft.setScreen(parent); return; }
        refresh();
    }

    private void submit() {
        if (save == null) return;
        perform(() -> {
            var apply = save;
            apply.apply(draft);
            if (save == apply) {
                save = null;
                reference = null;
                if (!busy) refresh();
            }
        });
    }

    private void bind(InputConstants.Key key) {
        perform(() -> {
            capture.apply(key);
            capture = null;
            refresh();
        });
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { back(); }
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float delta) {}

    private Component clip(String s, int room) {
        Component text = labels.computeIfAbsent(s, key -> Component.literal(key).withStyle(HellenicMenuScreen.STYLE));
        if (font.width(text) <= room) return text;
        return Component.literal(font.substrByWidth(text, Math.max(0,room-14)).getString() + "...").withStyle(HellenicMenuScreen.STYLE);
    }

    private boolean inside(int mx, int my, int left, int top, int width, int height) {
        return mx >= left && my >= top && mx < left + width && my < top + height;
    }

    private void button(GuiGraphics g, int mx, int my, int left, int width, String text) {
        g.fill(left, y + 5, left + width, y + 24, inside(mx, my, left, y + 5, width, 19) ? 0xff23505a : 0xff23313b);
        g.drawCenteredString(font, clip(text,width-4), left + width / 2, y + 11, CYAN);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float delta) {
        g.fill(0, 0, width, height, 0x9a060810);
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xff454955);
        g.fill(x, y, x + w, y + h, 0xfd101217);
        g.fill(x, y + 28, x + w, y + 29, 0xff313540);
        button(g, mx, my, x + 8, 48, "< Back");
        boolean editing = save != null && !showingReferences;
        String heading = showingReferences ? "Script reference" : editing ? prompt : stack.peek().title;
        var title = clip(heading, w - (editing ? 193 : 88));
        g.drawString(font, Component.literal(title.getString()).withStyle(HellenicMenuScreen.STYLE_BOLD), x + 66, y + 11, WHITE, false);
        String footer = "Esc   Back";
        if (busy) {
            g.drawCenteredString(font, "Working...", x + w / 2, y + h / 2, CYAN);
        } else if (capture != null) {
            g.drawCenteredString(font, "Press a key or mouse button", x + w / 2, y + h / 2 - 9, WHITE);
            g.drawCenteredString(font, "Delete to unbind   /   Esc to cancel", x + w / 2, y + h / 2 + 8, MUTED);
        } else if (editing) {
            button(g, mx, my, x + w - 60, 51, "Save");
            if (reference != null) button(g, mx, my, x + w - 114, 48, "API");
            footer = multi ? "Ctrl + S   Save       Esc   Cancel" : "Enter   Save       Esc   Cancel";
        } else {
            int first = offset(), end = Math.min(first + capacity, shown.size());
            if (shown.isEmpty()) g.drawCenteredString(font, "No results", x + w / 2, start + 13, MUTED);
            for (int i = first; i < end; i++) {
                Row r = shown.get(i);
                int top = start + (i - first) * STEP;
                boolean over = inside(mx, my, x + 10, top, w - 20, STEP - 1) || selected == i;
                g.fill(x + 10, top, x + w - 10, top + STEP - 1, over ? 0xff252b35 : 0xff191c23);
                if (over) g.fill(x + 10, top, x + 12, top + STEP - 1, CYAN);
                Component value = clip(r.value, w / 2 - 16);
                int right = x + w - 19 - font.width(value);
                if (r.color != CYAN && r.color != MUTED && r.color != RED) {
                    g.fill(right - 18, top + 5, right - 6, top + 17, r.color | 0xff000000);
                    right -= 19;
                }
                int left = x + 18;
                if (r.item != null) {
                    g.renderItem(icons.computeIfAbsent(r.item, item -> item.asItem().getDefaultInstance()),left,top+3);
                    left += 23;
                }
                g.drawString(font, clip(r.name, right - left - 6), left, top + 7, r.action == null ? MUTED : WHITE, false);
                g.drawString(font, value, x + w - 19 - font.width(value), top + 7, r.color == RED ? RED : r.color == CYAN ? CYAN : MUTED, false);
            }
            if (shown.size() > capacity) {
                int track = capacity * STEP, thumb = Math.max(9, track * capacity / shown.size());
                int pos = start + (track - thumb) * first / (shown.size() - capacity);
                g.fill(x + w - 7, pos, x + w - 5, pos + thumb, CYAN);
            }
            footer = shown.isEmpty() ? "Esc   Back" : (first + 1) + " - " + end + " / " + shown.size() + "      Enter   Select      Esc   Back";
        }
        super.render(g, mx, my, delta);
        g.drawString(font, clip(error.isEmpty() ? footer : error, w - 23), x + 12, y + h - 16, error.isEmpty() ? MUTED : RED, false);
    }

    @Override public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        int mx = (int)e.x(), my = (int)e.y();
        if (inside(mx, my, x + 8, y + 5, 48, 19)) { back(); return true; }
        if (busy) return true;
        if (capture != null) { bind(InputConstants.Type.MOUSE.getOrCreate(e.button())); return true; }
        if (e.button() != 0) return super.mouseClicked(e, twice);
        if (save != null && !showingReferences) {
            if (inside(mx, my, x + w - 60, y + 5, 51, 19)) { submit(); return true; }
            if (reference != null && inside(mx, my, x + w - 114, y + 5, 48, 19)) {
                showingReferences = true;
                refresh();
                return true;
            }
        } else if (inside(mx, my, x + 10, start, w - 20, capacity * STEP)) {
            int idx = offset() + (my - start) / STEP;
            if (idx < shown.size()) perform(shown.get(idx).action);
            return true;
        }
        return super.mouseClicked(e, twice);
    }

    @Override public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (busy || capture != null) return true;
        if (save != null && !showingReferences) return super.mouseScrolled(mx, my, dx, dy);
        selected = -1;
        scrollTo(offset() - (int)Math.signum(dy) * 3);
        return true;
    }

    @Override public boolean keyPressed(KeyEvent e) {
        int key = e.key();
        if (key == GLFW.GLFW_KEY_ESCAPE) { back(); return true; }
        if (busy) return true;
        if (capture != null) {
            bind(key == GLFW.GLFW_KEY_DELETE ? InputConstants.UNKNOWN : InputConstants.getKey(e));
            return true;
        }
        boolean enter = key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER;
        if (save != null && !showingReferences) {
            if ((!multi && enter) || (key == GLFW.GLFW_KEY_S && e.hasControlDown())) { submit(); return true; }
        } else if (!shown.isEmpty()) {
            if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
                selected = selected < 0 ? offset() : Math.clamp(selected + (key == GLFW.GLFW_KEY_UP ? -1 : 1), 0, shown.size() - 1);
                if (selected < offset()) scrollTo(selected);
                if (selected >= offset() + capacity) scrollTo(selected - capacity + 1);
                return true;
            }
            if (enter) { perform(shown.get(selected < 0 ? offset() : selected).action); return true; }
        }
        return super.keyPressed(e);
    }
}
