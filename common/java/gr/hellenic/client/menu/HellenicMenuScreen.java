package gr.hellenic.client.menu;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.configs.HellenicCapeConfig;
import gr.hellenic.client.controllers.HudController;
import gr.hellenic.client.controllers.FpsBoost;
import gr.hellenic.client.mixins.common.accessors.GuiGraphicsAccessor;
import gr.hellenic.client.modules.visuals.HellenicCape;
import gr.hellenic.client.webui.ApiBase;
import gr.hellenic.client.webui.ApiHandler;
import gr.hellenic.client.webui.ModulesStatusApi;
import gr.hellenic.client.webui.SimpleConfigApi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Matrix3x2f;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-game Hellenic Client menu: a floating window (icon rail, module list and independent settings pane), built on the same
 * module list, descriptions, field labels and API objects as the web control panel.
 *
 * Rendering: the UI is laid out in a virtual space (1 unit = u real pixels) and every rectangle is snapped to whole
 * device pixels, so lines stay 1px crisp and corners are clean at any GUI scale / resolution.
 *
 * Performance: nothing runs while closed. Layout is computed on init/resize/page change; every frame draws only the
 * visible cards; text widths, ellipsized strings, Components and wrapped lines are all cached, so a frame allocates
 * almost nothing and costs a few hundred cheap fills.
 */
public class HellenicMenuScreen extends Screen {

    private static final int PANEL      = 0xF5101115;
    private static final int EDGE       = 0xFF41444E;
    private static final int EDGE_HOVER = 0xFF787D89;
    private static final int ACCENT     = 0xFF12E4F6;
    private static final int ACCENT_DK  = 0xFF127684;
    private static final int GREEN      = ACCENT;
    private static final int TEXT       = 0xFFF9F9FB;
    private static final int TEXT_SOFT  = 0xFFE0E1E9;
    private static final int TEXT_DIM   = 0xFFC0C2CE;
    private static final int TEXT_FAINT = 0xFF9398A8;
    private static final int TRACK_OFF  = 0xFF464853;
    private static final Identifier GLYPHS = Identifier.fromNamespaceAndPath("hellenicclient", "textures/gui/graphite.png");
    private static final Identifier BOX = Identifier.fromNamespaceAndPath("hellenicclient", "textures/gui/shulker_preview.png");

    static final Style STYLE = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("hellenicclient", "ui")));
    static final Style STYLE_BOLD = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("hellenicclient", "ui_bold")));
    private static final Identifier LOGO = Identifier.fromNamespaceAndPath("hellenicclient", "textures/gui/logo.png");
    private static final Map<String, Identifier> ICONS = new HashMap<>();

    private static final int SIDEBAR_W = 58, TOP_H = 43, LIST_W = 360, LIST_TOP = 32, STEP = 39;
    private static final int NAV_STEP = 24, NAV_TOP = 5;
    private static final String[] NAV = {"All modules", "Automation", "ESP", "Hacks", "Visuals", "Scripting",
            "Utility", "Active modules", "Favorites", "Screenshots", "Capes", "Credits", "FPS Boost", "Close"};
    private static final String[] NAV_ICONS = {"all", "automation", "esp", "hacks", "visuals", "scripting",
            null, null, null, null, "cape", "info", null, "close"};

    // remembered between openings
    private static String lastSearch = "";
    private static int lastCategory = 4;
    private static String lastSelection = "ShulkerTooltip";
    private static float lastScroll = 0;
    private static Map<String, Meta> metaCache;

    private enum View { HOME, CREDITS, SHOTS, ACTIVE, CAPES, BOOST }

    // ---- capes tab ----
    private static final int CAPE_TOP = 100;
    private int capeCols, capeW, capeImgH, capeRowH;
    private String capeNote;
    private long capeNoteAt;

    // ---- active modules tab ----
    private static final int ACTIVE_TOP = 100;
    private final List<WebModules.Def> active = new ArrayList<>();

    // ---- screenshot manager ----
    private static final int SHOT_LIMIT = 30;
    private static final int SHOT_TOP = 100;
    private static final AtomicInteger SHOT_IDS = new AtomicInteger();

    private static final class Shot {
        File file;
        String name;
        Identifier tex;
        int tw, th;
        boolean failed;
    }

    private final List<Shot> shots = new ArrayList<>();
    private int shotCols, shotW, shotImgH, shotRowH;
    private String shotNote;
    private long shotNoteAt;

    private static final String[] CREDIT_NAMES = {"basilakos1", "kotaidis", "gourounaki12", "gls"};
    private static final String DISCORD_URL = "https://discord.gg/tx3Z54Qmkt";
    private static final int[] CREDIT_COLORS = {0xFFE040F0, 0xFF8B5CF6, 0xFF38BDF8, 0xFF34D399};

    private record Meta(String desc, List<String[]> labels) {}

    private static final class Field {
        String value = "";
        int max = 48;
        boolean focused;

        void type(String s) {
            if (value.length() + s.length() <= max) {
                value += s;
            }
        }

        void backspace() {
            if (!value.isEmpty()) {
                value = value.substring(0, value.length() - 1);
            }
        }
    }

    private View view = View.HOME;
    private WebModules.Def current;
    private int category = lastCategory; // 0 = all, 1.. = groups

    private final Field search = new Field();
    private final Field editor = new Field();
    private int editingRow = -1;

    private float scroll;
    private float scrollTarget;
    private float contentH;

    private final Map<String, Boolean> statuses = new HashMap<>();
    private final Map<String, Float> switchAnim = new HashMap<>();
    private final long openedAt = System.currentTimeMillis();

    // ---- caches (a frame must not allocate or re-measure text) ----
    private final Map<String, FormattedCharSequence> seqN = new HashMap<>();
    private final Map<String, FormattedCharSequence> seqB = new HashMap<>();
    private final Map<String, Integer> widthN = new HashMap<>();
    private final Map<String, Integer> widthB = new HashMap<>();
    private final Map<String, String> fitCache = new HashMap<>();

    // ---- window layout (virtual units) ----
    private double gs = 1.0;     // gui scale
    private float u = 1f;        // real pixels per virtual unit
    private float us = 1f;       // u / gs (virtual -> gui coords)
    private int bw = 1;          // border width in real pixels
    private int px, py, pw, ph;
    private int mainX, mainW;
    private int vx, vy, vw, vh;
    private int searchX, searchW;

    private final List<WebModules.Def> shown = new ArrayList<>();
    private int cols, cardW;
    private static final int CARD_H = 44, GAP = 7;
    private String heading, resultLabel, enabledLabel;
    private record Card(String name, String subtitle, int glyph) {}
    private final Map<String, Card> cards = new HashMap<>();
    private long previousFrame;
    private float motion;
    private boolean gridReady;
    private int gridMouseX, gridMouseY, gridScroll;
    private int navHover;
    private int detailX, detailW;
    private float detailScroll, detailTarget, detailMax;
    private int previewY = -1;
    private int previewPercent = 100;
    private String previewLabel = "100 %";
    private boolean draggingPreview;
    private ItemStack[] sampleItems;

    // ---- module page ----
    private static final int K_BOOL = 1, K_VALUE = 2, K_NOTE = 3, K_SECTION = 4;

    private static final class Row {
        int kind;
        String label;
        JsonObject owner;
        String key;
        int y;
    }

    private static final class Leaf {
        JsonObject owner;
        String key;
    }

    private final Map<String, SimpleConfigApi<?>> configs = new HashMap<>();
    private SimpleConfigApi<?> api;
    private JsonObject json;
    private final List<Row> rows = new ArrayList<>();
    private List<FormattedCharSequence> descLines = List.of();
    private int rowsTop;

    public HellenicMenuScreen() {
        super(Component.literal("Hellenic Client"));
    }

    // ============================================================ batched drawing
    //
    // 1.21.11's GuiRenderState checks every submitted GUI element against the ones submitted before it (to find the
    // layer it belongs to), so the cost grows with the square of the element count. The menu used to submit several
    // hundred rectangles a frame (a rounded panel is 3-8 of them) and that cost ~30% of the frame while it was open.
    // Now every rectangle of a layer goes into ONE element (QuadBatch), and the layer's text and icons are drawn right
    // after it, so the stacking is the same as before: rectangles below, text/icons on top, next layer above that.

    /** Many colored quads in one GUI element, vertices exactly like GuiGraphics.fill / fillGradient. */
    private record QuadBatch(int[] q, int count, Matrix3x2f pose, ScreenRectangle scissorArea, ScreenRectangle bounds)
            implements GuiElementRenderState {

        @Override
        public void buildVertices(VertexConsumer vc) {
            for (int i = 0, o = 0; i < count; i++, o += 6) {
                float x0 = q[o], y0 = q[o + 1], x1 = q[o + 2], y1 = q[o + 3];
                int top = q[o + 4], bottom = q[o + 5];
                vc.addVertexWith2DPose(pose, x0, y0).setColor(top);
                vc.addVertexWith2DPose(pose, x0, y1).setColor(bottom);
                vc.addVertexWith2DPose(pose, x1, y1).setColor(bottom);
                vc.addVertexWith2DPose(pose, x1, y0).setColor(top);
            }
        }

        @Override
        public RenderPipeline pipeline() {
            return RenderPipelines.GUI;
        }

        @Override
        public TextureSetup textureSetup() {
            return TextureSetup.noTexture();
        }
    }

    /** Rectangles + deferred text/blits of one layer; arrays are reused between frames (no per-frame garbage). */
    private static final class Layer {
        int[] q = new int[6 * 512];
        int n;
        private int[] frozen = new int[0];

        // The renderer consumes this after render() returns. Never mutate a submitted array.
        int[] snapshot() {
            int length = n * 6;
            if (length != frozen.length || !Arrays.equals(q, 0, length, frozen, 0, length)) {
                frozen = Arrays.copyOf(q, length);
            }
            return frozen;
        }

        int minX, minY, maxX, maxY;

        int ops;
        boolean[] isText = new boolean[256];
        FormattedCharSequence[] seq = new FormattedCharSequence[256];
        Identifier[] tex = new Identifier[256];
        int[] oi = new int[256 * 9];     // x, y, w, h, regionW, regionH, texW, texH, color
        float[] of = new float[256 * 3]; // u, v, text scale

        void clear() {
            n = 0;
            ops = 0;
            minX = minY = Integer.MAX_VALUE;
            maxX = maxY = Integer.MIN_VALUE;
        }

        void rect(int x0, int y0, int x1, int y1, int top, int bottom) {
            if (x0 == x1 || y0 == y1) {
                return;
            }
            if (n * 6 + 6 > q.length) {
                q = Arrays.copyOf(q, q.length * 2);
            }
            int o = n * 6;
            q[o] = x0;
            q[o + 1] = y0;
            q[o + 2] = x1;
            q[o + 3] = y1;
            q[o + 4] = top;
            q[o + 5] = bottom;
            n++;
            minX = Math.min(minX, Math.min(x0, x1));
            minY = Math.min(minY, Math.min(y0, y1));
            maxX = Math.max(maxX, Math.max(x0, x1));
            maxY = Math.max(maxY, Math.max(y0, y1));
        }

        private int nextOp() {
            if (ops == isText.length) {
                int cap = ops * 2;
                isText = Arrays.copyOf(isText, cap);
                seq = Arrays.copyOf(seq, cap);
                tex = Arrays.copyOf(tex, cap);
                oi = Arrays.copyOf(oi, cap * 9);
                of = Arrays.copyOf(of, cap * 3);
            }
            return ops++;
        }

        void text(FormattedCharSequence s, int x, int y, int color, float scale) {
            int i = nextOp();
            isText[i] = true;
            seq[i] = s;
            tex[i] = null;
            oi[i * 9] = x;
            oi[i * 9 + 1] = y;
            oi[i * 9 + 8] = color;
            of[i * 3 + 2] = scale;
        }

        void blit(Identifier id, int x, int y, float u, float v, int w, int h, int regionW, int regionH, int texW, int texH, int color) {
            int i = nextOp();
            isText[i] = false;
            seq[i] = null;
            tex[i] = id;
            int b = i * 9;
            oi[b] = x;
            oi[b + 1] = y;
            oi[b + 2] = w;
            oi[b + 3] = h;
            oi[b + 4] = regionW;
            oi[b + 5] = regionH;
            oi[b + 6] = texW;
            oi[b + 7] = texH;
            oi[b + 8] = color;
            of[i * 3] = u;
            of[i * 3 + 1] = v;
        }
    }

    private final Layer chrome = new Layer();   // window, sidebar, top bar
    private final Layer content = new Layer();  // the scrolled page, clipped to the content area
    private final Layer inspector = new Layer();
    private final Layer overlay = new Layer();  // scrollbar + tooltip, above everything
    private Layer cur = chrome;

    /** Submits the layer: its rectangles as one element, then its text and icons in the order they were drawn. */
    private void flush(GuiGraphics g, Layer l, boolean clipToContent) {
        boolean list = l == content && view == View.HOME;
        int sx0 = r(l == inspector ? mainX + LIST_W + 1 : mainX);
        int sx1 = r(list ? mainX + LIST_W : mainX + mainW - 1);
        int sy0 = r(vy + (list ? LIST_TOP : 0)), sy1 = r(vy + vh);
        if (clipToContent) {
            g.enableScissor(sx0, sy0, sx1, sy1);
        }
        if (l.n > 0) {
            Matrix3x2f pose = new Matrix3x2f(g.pose());
            ScreenRectangle scissor = clipToContent
                    ? new ScreenRectangle(sx0, sy0, sx1 - sx0, sy1 - sy0).transformAxisAligned(pose) : null;
            ScreenRectangle bounds = new ScreenRectangle(l.minX, l.minY, l.maxX - l.minX, l.maxY - l.minY).transformMaxBounds(pose);
            if (scissor != null) {
                bounds = scissor.intersection(bounds);
            }
            if (bounds != null) {
                ((GuiGraphicsAccessor) g).getGuiRenderState_CU()
                        .submitGuiElement(new QuadBatch(l.snapshot(), l.n, pose, scissor, bounds));
            }
        }
        for (int i = 0; i < l.ops; i++) {
            int b = i * 9;
            if (l.isText[i]) {
                float s = l.of[i * 3 + 2];
                g.pose().pushMatrix();
                g.pose().translate(l.oi[b], l.oi[b + 1]);
                g.pose().scale(s, s);
                g.drawString(font, l.seq[i], 0, 0, l.oi[b + 8], false);
                g.pose().popMatrix();
            } else {
                g.blit(RenderPipelines.GUI_TEXTURED, l.tex[i], l.oi[b], l.oi[b + 1], l.of[i * 3], l.of[i * 3 + 1],
                        l.oi[b + 2], l.oi[b + 3], l.oi[b + 4], l.oi[b + 5], l.oi[b + 6], l.oi[b + 7], l.oi[b + 8]);
            }
        }
        if (clipToContent) {
            g.disableScissor();
        }
    }

    // ============================================================ pixel / text / icon helpers

    /** virtual units -> whole device pixels */
    private int r(float v) {
        return Math.round(v * u);
    }

    private void fill(GuiGraphics g, int x, int y, int x2, int y2, int color) {
        cur.rect(r(x), r(y), r(x2), r(y2), color, color);
    }

    private void grad(GuiGraphics g, int x, int y, int x2, int y2, int top, int bottom) {
        cur.rect(r(x), r(y), r(x2), r(y2), top, bottom);
    }

    private FormattedCharSequence seq(String s, boolean b) {
        Map<String, FormattedCharSequence> m = b ? seqB : seqN;
        FormattedCharSequence c = m.get(s);
        if (c == null) {
            if (m.size() > 1500) {
                m.clear();
            }
            c = Component.literal(s).withStyle(b ? STYLE_BOLD : STYLE).getVisualOrderText();
            m.put(s, c);
        }
        return c;
    }

    private int tw0(String s, boolean b) {
        Map<String, Integer> m = b ? widthB : widthN;
        Integer w = m.get(s);
        if (w == null) {
            if (m.size() > 3000) {
                m.clear();
            }
            w = font.width(seq(s, b));
            m.put(s, w);
        }
        return w;
    }

    private int tw(String s) {
        return tw0(s, false);
    }

    private int twb(String s) {
        return tw0(s, true);
    }

    private void drawSeq(GuiGraphics g, FormattedCharSequence q, int x, int y, int color, float scale) {
        cur.text(q, r(x), r(y), color, u * scale);
    }

    private void s(GuiGraphics g, String text, int x, int y, int color) {
        drawSeq(g, seq(text, false), x, y, color, 1f);
    }

    private void sb(GuiGraphics g, String text, int x, int y, int color) {
        drawSeq(g, seq(text, true), x, y, color, 1f);
    }

    private void cs(GuiGraphics g, String text, int cx, int y, int color, boolean b) {
        drawSeq(g, seq(text, b), cx - tw0(text, b) / 2, y, color, 1f);
    }

    /** Ellipsizes to maxW; results are cached so this is a map lookup after the first frame. */
    private String fit(String text, int maxW) {
        String key = maxW + "|" + text;
        String cached = fitCache.get(key);
        if (cached != null) {
            return cached;
        }
        String out = text;
        if (tw(text) > maxW) {
            int lo = 1, hi = text.length();
            while (lo < hi) { // binary search for the longest prefix that fits with "..."
                int mid = (lo + hi + 1) >>> 1;
                if (tw(text.substring(0, mid) + "...") <= maxW) {
                    lo = mid;
                } else {
                    hi = mid - 1;
                }
            }
            out = text.substring(0, lo) + "...";
        }
        if (fitCache.size() > 4000) {
            fitCache.clear();
        }
        fitCache.put(key, out);
        return out;
    }

    private void icon(GuiGraphics g, String name, int x, int y, int size, int color) {
        Identifier id = ICONS.get(name);
        if (id == null) {
            id = Identifier.fromNamespaceAndPath("hellenicclient", "textures/gui/icons/" + name + ".png");
            ICONS.put(name, id);
        }
        int s = r(size);
        cur.blit(id, r(x), r(y), 0f, 0f, s, s, 128, 128, 128, 128, color);
    }

    private void logo(GuiGraphics g, int x, int y, int size) {
        int s = r(size);
        cur.blit(LOGO, r(x), r(y), 0f, 0f, s, s, 256, 256, 256, 256, 0xFFFFFFFF);
    }

    /** Filled shape with softly cut (two-step) corners, snapped to device pixels. cut in virtual units. */
    private void rpanel(GuiGraphics g, int x, int y, int w, int h, float cut, int color) {
        int X = r(x), Y = r(y), W = r(x + w) - X, H = r(y + h) - Y;
        int c = Math.max(1, Math.round(cut * u));
        // Non-overlapping horizontal bands avoid painting the whole panel three times.
        c = Math.min(c, Math.min(W, H) / 2);
        int c2 = c / 2;
        cur.rect(X + c, Y, X + W - c, Y + c - c2, color, color);
        cur.rect(X + c, Y + H - c + c2, X + W - c, Y + H, color, color);
        if (c2 > 0) {
            cur.rect(X + c2, Y + c - c2, X + W - c2, Y + c, color, color);
            cur.rect(X + c2, Y + H - c, X + W - c2, Y + H - c + c2, color, color);
        }
        cur.rect(X, Y + c, X + W, Y + H - c, color, color);
    }

    /** Rounded border with a vertical gradient fill. */
    private void gradPanel(GuiGraphics g, int x, int y, int w, int h, int border, int top, int bottom) {
        float cut = 2.2f;
        rpanel(g, x, y, w, h, cut, border);
        int X = r(x) + bw, Y = r(y) + bw, W = r(x + w) - r(x) - 2 * bw, H = r(y + h) - r(y) - 2 * bw;
        int c = Math.max(1, Math.round(cut * u) - bw), c2 = (c + 1) / 2;
        // inner shape in three gradient strips, each with its own slice of the gradient so it reads as one fill
        cur.rect(X + c, Y, X + W - c, Y + H, top, bottom);
        if (c2 > 0) {
            cur.rect(X + c2, Y + c2, X + c, Y + H - c2, mix(top, bottom, (float) c2 / H), mix(top, bottom, 1f - (float) c2 / H));
            cur.rect(X + W - c, Y + c2, X + W - c2, Y + H - c2, mix(top, bottom, (float) c2 / H), mix(top, bottom, 1f - (float) c2 / H));
        }
        cur.rect(X, Y + c, X + c2, Y + H - c, mix(top, bottom, (float) c / H), mix(top, bottom, 1f - (float) c / H));
        cur.rect(X + W - c2, Y + c, X + W, Y + H - c, mix(top, bottom, (float) c / H), mix(top, bottom, 1f - (float) c / H));
    }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    // ============================================================ meta

    private static synchronized Map<String, Meta> meta() {
        if (metaCache == null) {
            Map<String, Meta> map = new HashMap<>();
            try (InputStream in = HellenicMenuScreen.class.getResourceAsStream("/assets/hellenicclient/menu/meta.json")) {
                if (in != null) {
                    JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                    for (Map.Entry<String, JsonElement> e : root.entrySet()) {
                        JsonObject o = e.getValue().getAsJsonObject();
                        List<String[]> labels = new ArrayList<>();
                        for (JsonElement l : o.getAsJsonArray("labels")) {
                            labels.add(new String[]{l.getAsJsonArray().get(0).getAsString(), l.getAsJsonArray().get(1).getAsString()});
                        }
                        map.put(e.getKey(), new Meta(o.get("desc").getAsString(), labels));
                    }
                }
            } catch (Throwable ignored) {
            }
            metaCache = map;
        }
        return metaCache;
    }

    // ============================================================ init / layout

    @Override
    protected void init() {
        // Lay out in a virtual space where 1 unit = u real pixels (including compact windows), snapped to device pixels when drawn.
        gs = minecraft.getWindow().getGuiScale();
        int rw = minecraft.getWindow().getWidth(), rh = minecraft.getWindow().getHeight();
        u = (float) Math.min(rw / 850.0, rh / 468.0);
        us = (float) (u / gs);
        bw = u >= 2.6f ? 2 : 1;
        int sw = Math.round(rw / u), sh = Math.round(rh / u);

        pw = 740;
        ph = 396;
        px = (sw - pw) / 2;
        py = (sh - ph) / 2;
        mainX = px + SIDEBAR_W;
        mainW = pw - SIDEBAR_W;
        vx = mainX + 14;
        vw = mainW - 14 - 20;
        vy = py + TOP_H;
        vh = ph - TOP_H - 8;
        detailX = mainX + LIST_W + 18;
        detailW = mainW - LIST_W - 36;
        searchW = 192;
        searchX = px + pw - searchW - 12;
        fitCache.clear();
        cards.clear();
        // The web registry also contains expensive catalog queries and command handlers.
        // Auto-selecting a row must only access settings, never those other routes.
        configs.clear();
        ApiHandler handler = ApiHandler.current;
        if (handler == null) handler = new ApiHandler();
        for (WebModules.Def def : WebModules.ALL) {
            if (def.dangerous() || !def.link().isEmpty()) continue;
            String route = def.api().isEmpty() ? def.path() : def.api();
            ApiBase endpoint = handler.find(route);
            if (!(endpoint instanceof SimpleConfigApi<?>)) endpoint = handler.find(def.path());
            if (endpoint instanceof SimpleConfigApi<?> simple) configs.put(def.component(), simple);
        }
        search.value = lastSearch;
        refreshStatuses();
        if (view == View.HOME) {
            float restore = lastScroll;
            rebuildList();
            scroll = scrollTarget = lastScroll = Math.min(restore, maxScroll());
        } else if (view == View.SHOTS) {
            layoutShots();
        } else if (view == View.ACTIVE) {
            buildActive();
        } else if (view == View.CAPES) {
            layoutCapes();
        }
    }

    private void refreshStatuses() {
        gridReady = false;
        try {
            statuses.clear();
            ModulesStatusApi.collect(statuses);
        } catch (Throwable ignored) {
        }
        countEnabled();
    }

    private void countEnabled() {
        int n = 0;
        for (WebModules.Def d : shown) {
            if (Boolean.TRUE.equals(statuses.get(d.component()))) n++;
        }
        enabledLabel = n + " active";
    }

    /** Rebuilds the visible card list (category + search). */
    private void rebuildList() {
        gridReady = false;
        shown.clear();
        heading = category == 0 ? "All modules" : WebModules.GROUPS[category - 1][1];
        String[] words = search.value.trim().toLowerCase(Locale.ROOT).split(" +");
        String group = category == 0 ? null : WebModules.GROUPS[category - 1][0];
        for (WebModules.Def d : WebModules.ALL) {
            if (group != null && !d.group().equals(group)) {
                continue;
            }
            String hay = (d.name() + " " + d.group() + " " + d.path()).toLowerCase(Locale.ROOT).replace('-', ' ');
            boolean ok = true;
            for (String w : words) {
                if (!w.isEmpty() && !hay.contains(w)) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                shown.add(d);
            }
        }
        if (cardW != LIST_W - 18) cards.clear();
        cardW = LIST_W - 18;
        resultLabel = shown.size() + (shown.size() == 1 ? " module" : " modules");
        countEnabled();
        contentH = LIST_TOP + shown.size() * STEP;
        scroll = scrollTarget = lastScroll = 0;
        WebModules.Def selected = null;
        for (WebModules.Def d : shown) {
            if (d.component().equals(lastSelection)) selected = d;
        }
        if (selected == null && !shown.isEmpty()) selected = shown.getFirst();
        openModule(selected);
    }

    private float maxScroll() {
        return Math.max(0, contentH - vh);
    }

    private void clampScroll() {
        scrollTarget = Math.max(0, Math.min(maxScroll(), scrollTarget));
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
    }

    // ============================================================ render

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        long now = System.nanoTime();
        float seconds = Math.min(0.1f, (now - previousFrame) * 1e-9f);
        previousFrame = now;
        motion = 1f - (float) Math.exp(-19f * seconds);
        scroll += (scrollTarget - scroll) * motion;
        if (Math.abs(scrollTarget - scroll) < 0.05f) {
            scroll = scrollTarget;
        }

        detailScroll += (detailTarget - detailScroll) * motion;
        if (Math.abs(detailTarget - detailScroll) < 0.05f) detailScroll = detailTarget;
        if (view == View.HOME) lastScroll = scrollTarget;

        // open animation: dim fades in, window eases up into place
        float ot = Math.min(1f, (System.currentTimeMillis() - openedAt) / 200f);
        float ease = 1f - (1f - ot) * (1f - ot) * (1f - ot);
        g.fill(0, 0, width, height, ((int) (0x85 * ease) << 24));
        mx = Math.round(mx / us);
        my = Math.round(my / us);

        // from here on 1 gui unit == 1 real pixel; all geometry goes through r()
        g.pose().pushMatrix();
        g.pose().scale((float) (1.0 / gs), (float) (1.0 / gs));
        g.pose().translate(0f, (1f - ease) * 14f * u);

        chrome.clear();
        // Keep the deferred draw list while the home grid is stationary.
        boolean reuseGrid = view == View.HOME && gridReady && gridMouseX == mx
                && gridMouseY == my && gridScroll == (int) scroll;
        if (!reuseGrid) {
            content.clear();
            gridReady = false;
        }
        inspector.clear();
        overlay.clear();
        cur = chrome;

        rpanel(g, px - 3, py, pw + 6, ph + 4, 6f, 0x43000000);
        rpanel(g, px - 1, py - 1, pw + 2, ph + 2, 5f, 0xFF575863);
        rpanel(g, px, py, pw, ph, 5f, PANEL);
        rule(px, py + TOP_H, pw);
        fill(g, mainX, vy, mainX + 1, py + ph, EDGE);
        if (view == View.HOME) fill(g, mainX + LIST_W, vy, mainX + LIST_W + 1, py + ph, EDGE);

        renderSidebar(g, mx, my);
        renderTopBar(g, mx, my);

        cur = content;
        if (view == View.HOME) {
            if (!reuseGrid) {
                gridMouseX = mx;
                gridMouseY = my;
                gridScroll = (int) scroll;
                gridReady = true;
                renderCards(g, mx, my);
            }
            cur = inspector;
            renderModule(g, mx, my);
        } else if (view == View.CREDITS) {
            renderCredits(g, mx, my);
        } else if (view == View.SHOTS) {
            renderShots(g, mx, my);
        } else if (view == View.ACTIVE) {
            renderActive(g, mx, my);
        } else if (view == View.CAPES) {
            renderCapes(g, mx, my);
        } else if (view == View.BOOST) {
            FpsBoost.sample(now);
            renderBoost(g, mx, my);
        }
        cur = overlay;
        renderScrollbar(g);
        if (navHover >= 0) {
            String name = NAV[navHover];
            int y = vy + NAV_TOP + navHover * NAV_STEP + 2;
            gradPanel(g, mainX - 2, y, tw(name) + 18, 21, EDGE_HOVER, 0xFF24262F, 0xFF1E2027);
            s(g, name, mainX + 7, y + 5, TEXT);
        }

        flush(g, chrome, false);
        flush(g, content, true);
        if (view == View.HOME) {
            flush(g, inspector, true);
            if (previewY >= 0) renderSampleItems(g);
        }
        flush(g, overlay, false);
        cur = chrome;
        g.pose().popMatrix();
    }

    private void rule(int x, int y, int width) {
        cur.rect(r(x), r(y), r(x + width), r(y) + bw, EDGE, EDGE);
    }

    // White masks in one texture atlas, tinted at submission.
    private void glyph(int index, int x, int y, int size, int color) {
        int h = index == 0 ? 64 : 128;
        cur.blit(GLYPHS, r(x), r(y), (index % 8) * 128, (index / 8) * 128,
                r(size), r(size * h / 128f), 128, h, 1024, 512, color);
    }

    private int navAt(double x, double y) {
        if (!in(x, y, px + 4, vy + NAV_TOP, SIDEBAR_W - 8, NAV.length * NAV_STEP)) return -1;
        return (int) ((y - vy - NAV_TOP) / NAV_STEP);
    }

    private void renderSidebar(GuiGraphics g, int mx, int my) {
        navHover = navAt(mx, my);
        int selected = switch (view) {
            case HOME -> category;
            case ACTIVE -> 7;
            case SHOTS -> 9;
            case CAPES -> 10;
            case CREDITS -> 11;
            case BOOST -> 12;
        };
        for (int i = 0; i < NAV.length; i++) {
            int y = vy + NAV_TOP + i * NAV_STEP;
            if (i == selected || navHover == i) {
                rpanel(g, px + 7, y, SIDEBAR_W - 14, 25, 3f, i == selected ? 0xFF22252D : 0xFF1F2027);
                if (i == selected) fill(g, px + 8, y + 1, px + 10, y + 24, ACCENT);
            }
            int tint = i == selected ? ACCENT : (navHover == i ? TEXT : TEXT_SOFT);
            if (i == 12) {
                sb(g, "FPS", px + (SIDEBAR_W - twb("FPS")) / 2, y + 7, tint);
            } else if (NAV_ICONS[i] == null) {
                glyph(i == 6 ? 13 : i == 7 ? 10 : i == 8 ? 17 : 11, px + 22, y + 5, 14, tint);
            } else {
                icon(g, NAV_ICONS[i], px + 22, y + 5, 14, tint);
            }
        }
    }

    private void renderTopBar(GuiGraphics g, int mx, int my) {
        logo(g, px + 13, py + 7, 28);
        drawSeq(g, seq("HELLENIC", true), px + 49, py + 12, TEXT, 1.52f);
        drawSeq(g, seq("v15", false), px + 133, py + 15, TEXT_DIM, 1.15f);
        fill(g, px + 177, py + 9, px + 178, py + 34, EDGE);
        if (view != View.HOME) {
            s(g, "<  Back to modules", px + 201, py + 16,
                    in(mx, my, px + 196, py + 8, 118, 27) ? ACCENT : TEXT_DIM);
            return;
        }
        drawSeq(g, seq(heading, true), px + 195, py + 12, TEXT, 1.5f);
        gradPanel(g, searchX, py + 9, searchW, 25, search.focused ? ACCENT : EDGE_HOVER, 0xFF15161B, 0xFF101116);
        glyph(9, searchX + 8, py + 15, 13, TEXT_SOFT);
        boolean empty = search.value.isEmpty();
        String fitted = empty ? "" : fit(search.value, searchW - 48);
        s(g, empty && !search.focused ? "Search modules..." : fitted, searchX + 27, py + 16, empty ? TEXT_DIM : TEXT);
        if (search.focused && (System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = searchX + 28 + tw(fitted);
            fill(g, cx, py + 15, cx + 1, py + 28, ACCENT);
        }
        if (empty) {
            rpanel(g, searchX + searchW - 42, py + 13, 36, 17, 3f, 0xFF30323C);
            cs(g, "Ctrl K", searchX + searchW - 24, py + 16, TEXT_SOFT, false);
        } else {
            glyph(21, searchX + searchW - 18, py + 16, 11, TEXT_DIM);
        }
        s(g, resultLabel, mainX + 19, vy + 10, TEXT_SOFT);
        int dot = mainX + 32 + tw(resultLabel);
        glyph(1, dot, vy + 14, 4, ACCENT);
        sb(g, enabledLabel, dot + 10, vy + 10, ACCENT);
        rule(mainX + 18, vy + LIST_TOP - 1, LIST_W - 36);
    }

    private void renderCards(GuiGraphics g, int mx, int my) {
        if (shown.isEmpty()) {
            cs(g, "No modules found", mainX + LIST_W / 2, vy + 65, TEXT_DIM, false);
            return;
        }
        int first = (int) scroll / STEP;
        int end = Math.min(shown.size(), ((int) scroll + vh - LIST_TOP + STEP - 1) / STEP);
        for (int i = first; i < end; i++) {
            drawCard(g, shown.get(i), mainX + 9, vy + LIST_TOP + i * STEP - (int) scroll, mx, my);
        }
    }

    private static int moduleGlyph(WebModules.Def d) {
        return switch (d.component()) {
            case "FullBright", "LightLevel" -> 2;
            case "ArmorOverlay" -> 3;
            case "ShulkerTooltip", "BlockESP", "BlockEntityDistance", "Scaffold" -> 4;
            case "AdvancedTooltips", "ServerPlugins", "Debugging" -> 5;
            case "ExplorationMiniMap", "EndCityChunks", "AreaMine" -> 6;
            case "DeathCoordinates", "HitboxSize", "Reach" -> 7;
            case "Fog", "NoWeather", "FakeWeather", "MovementHack" -> 8;
            case "Zoom", "FreeCam" -> 9;
            case "StatusOverlay", "MonacoEditorConfig" -> 10;
            case "Core", "Profiles" -> 13;
            case "FakeLag", "StatusEffects" -> 14;
            case "KeyBindingScripts", "LockInputs", "InvMove" -> 15;
            case "Performance", "Tps" -> 16;
            case "WorldMarkers", "LogoutSpots", "TeleportHack" -> 17;
            case "BobHurt", "AutoEat", "AntiHunger" -> 18;
            case "Chunks", "NewChunks" -> 24;
            case "AutoTotem", "AutoStunner" -> 30;
            case "HellenicCape", "ElytraHack", "FlyHack" -> 29;
            case "ChatUtilities", "EntityTitle" -> 28;
            case "UserName", "EntityOwner", "EntityESP" -> 27;
            case "ContainerButtons", "ContainerSummary", "AutoCraft" -> 26;
            case "Schematica", "AutoDisconnect" -> 25;
            case "WorldDownload", "AutoDrop", "NoFall" -> 31;
            default -> switch (d.group()) {
                case "automation" -> 13;
                case "hacks" -> 19;
                case "esp" -> 7;
                default -> 23;
            };
        };
    }

    private static String summary(WebModules.Def d) {
        return switch (d.component()) {
            case "ShulkerTooltip" -> "Hover over a shulker to see its contents.";
            case "PearlCatchOptimizer" -> "Manual pearl and wind charge clicks in input order.";
            case "AdvancedTooltips" -> "Display extra item information.";
            case "ExplorationMiniMap" -> "Press Tab to show the mini map.";
            case "DeathCoordinates" -> "Show coordinates on the death screen.";
            case "Fog" -> "Disable fog from water, lava and snow.";
            case "Chunks" -> "Override the server render distance.";
            default -> {
                Meta m = meta().get(d.component());
                yield m == null || m.desc().isBlank() ? "Open settings" : m.desc();
            }
        };
    }

    private Card prepareCard(WebModules.Def d, boolean toggleable) {
        int space = cardW - 54 - (toggleable ? 53 : 30);
        String name = d.name();
        if (twb(name) > space) name = fit(name, space - 10);
        return new Card(name, fit(summary(d), space), moduleGlyph(d));
    }

    private void drawCard(GuiGraphics g, WebModules.Def d, int x, int y, int mx, int my) {
        Boolean st = statuses.get(d.component());
        boolean toggleable = st != null && configs.containsKey(d.component());
        boolean on = toggleable && st;
        int height = view == View.HOME ? STEP : CARD_H;
        boolean hover = in(mx, my, x, y, cardW, height) && my >= vy + (view == View.HOME ? LIST_TOP : 0) && my < vy + vh;

        float target = on ? 1f : 0f;
        Float previous = switchAnim.get(d.component());
        float a = previous == null ? target : previous;
        if (previous == null || a != target) {
            a += (target - a) * motion;
            if (Math.abs(target - a) < 0.02f) a = target;
            if (a != target) gridReady = false;
            switchAnim.put(d.component(), a);
        }

        Card card = cards.get(d.component());
        if (card == null) {
            card = prepareCard(d, toggleable);
            cards.put(d.component(), card);
        }
        if (view == View.HOME) rule(x + 9, y + height - 1, cardW - 18);
        if (d == current || hover || view == View.ACTIVE) {
            int bg = d == current ? 0xFF272931 : (hover ? 0xFF1D1F26 : 0xFF181A21);
            rpanel(g, x, y + 1, cardW, height - 2, 2f, bg);
            if (d == current) fill(g, x + 1, y + 2, x + 3, y + height - 2, ACCENT);
        }
        glyph(card.glyph(), x + 15, y + height / 2 - 9, 18, TEXT);
        drawSeq(g, seq(card.name(), true), x + 51, y + height / 2 - 14, TEXT, 1.11f);
        s(g, card.subtitle(), x + 51, y + height / 2 + 2, TEXT_DIM);
        if (toggleable) {
            drawSwitch(g, x + cardW - 44, y + height / 2 - 8, a);
        } else {
            glyph(20, x + cardW - 33, y + height / 2 - 6, 12, TEXT_FAINT);
        }
    }

    private void drawSwitch(GuiGraphics g, int sx, int sy, float a) {
        glyph(0, sx, sy, 32, mix(TRACK_OFF, ACCENT, a));
        glyph(1, sx + 2 + Math.round(16 * a), sy + 2, 12, TEXT);
    }

    private void renderScrollbar(GuiGraphics g) {
        boolean home = view == View.HOME;
        int offset = home ? LIST_TOP : 0;
        scrollbar(home ? mainX + LIST_W - 4 : px + pw - 6, vy + offset, vh - offset, scroll, maxScroll());
        if (home) scrollbar(px + pw - 5, vy, vh, detailScroll, detailMax);
    }

    private void scrollbar(int x, int top, int height, float offset, float max) {
        if (max <= 0) return;
        int h = Math.max(20, (int) (height * height / (height + max)));
        int y = top + (int) ((height - h) * offset / max);
        cur.rect(r(x), r(y), r(x + 2), r(y + h), 0xFF444751, 0xFF444751);
    }

    private void renderModule(GuiGraphics g, int mx, int my) {
        int x = detailX, y = vy - (int) detailScroll;
        if (current == null) {
            cs(g, "Select a module", x + detailW / 2, vy + 65, TEXT_DIM, false);
            return;
        }
        glyph(moduleGlyph(current), x, y + 18, 27, TEXT);
        float scale = Math.min(1.55f, (float) (detailW - 40) / Math.max(1, twb(current.name())));
        drawSeq(g, seq(current.name(), true), x + 40, y + 13, TEXT, scale);
        for (int i = 0; i < descLines.size(); i++) {
            drawSeq(g, descLines.get(i), x + 40, y + 36 + i * 13, TEXT_DIM, 1f);
        }
        rule(x, y + rowsTop, detailW);
        boolean over = in(mx, my, x, y + rowsTop + 4, detailW, 26);
        glyph(13, x, y + rowsTop + 11, 12, over ? TEXT : ACCENT);
        s(g, "All settings  >", x + 19, y + rowsTop + 11, over ? TEXT : ACCENT);
        rule(x, y + rowsTop + 34, detailW);
        if (previewY >= 0) drawSample(g, x, y + previewY);

        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            int ry = y + row.y;
            if (ry > vy + vh) break;
            if (ry + 36 < vy) continue;
            boolean hover = in(mx, my, x, ry, detailW, 36);
            if (hover && (row.kind == K_BOOL || row.kind == K_VALUE)) {
                rpanel(g, x - 5, ry + 2, detailW + 10, 32, 3f, 0xFF1E2026);
            }
            switch (row.kind) {
                case K_SECTION -> sb(g, row.label, x, ry + 12, ACCENT);
                case K_BOOL -> {
                    boolean on = row.owner.get(row.key).getAsBoolean();
                    if (previewY >= 0 && row.key.equals("showOriginal")) {
                        gradPanel(g, x + 2, ry + 11, 14, 14, on ? ACCENT : TEXT_DIM, PANEL, PANEL);
                        if (on) glyph(22, x + 3, ry + 12, 12, ACCENT);
                        sb(g, row.label, x + 25, ry + 12, TEXT);
                    } else {
                        sb(g, fit(row.label, detailW - 52), x, ry + 12, TEXT);
                        drawSwitch(g, x + detailW - 32, ry + 10, on ? 1f : 0f);
                    }
                }
                case K_VALUE -> {
                    s(g, fit(row.label, detailW - 112), x, ry + 12, TEXT_SOFT);
                    int fx = x + detailW - 102;
                    boolean editing = editingRow == i;
                    gradPanel(g, fx, ry + 6, 102, 24, editing ? ACCENT : EDGE, PANEL, PANEL);
                    JsonElement value = row.owner.get(row.key);
                    String text = editing ? editor.value : value == null || value.isJsonNull() ? "" : value.getAsString();
                    String fitted = fit(text, 85);
                    s(g, fitted, fx + 7, ry + 12, TEXT);
                    if (editing && System.currentTimeMillis() / 500 % 2 == 0) {
                        int cx = fx + 8 + tw(fitted);
                        fill(g, cx, ry + 11, cx + 1, ry + 25, ACCENT);
                    }
                }
                default -> {
                    s(g, fit(row.label, detailW - 85), x, ry + 12, TEXT_SOFT);
                    s(g, "Edit  >", x + detailW - 45, ry + 12, ACCENT);
                }
            }
            rule(x, ry + 36, detailW);
        }
    }

    private int tileSize() {
        return Math.round(32 * previewPercent / 100f);
    }

    private void drawSample(GuiGraphics g, int x, int y) {
        int size = r(146);
        cur.blit(BOX, r(x - 15), r(y + 7), 0, 0, size, size, 1280, 1280, 1280, 1280, -1);
        int t = tileSize(), left = x + 204 - 2 * t;
        gradPanel(g, left - 6, y + 80 - t - 6, 4 * t + 12, 2 * t + 12, TEXT_DIM, 0xFF252730, 0xFF191B21);
        for (int i = 0; i < 8; i++) {
            int sx = left + i % 4 * t, sy = y + 80 - t + i / 4 * t;
            gradPanel(g, sx, sy, t, t, EDGE, 0xFF121318, 0xFF191A20);
        }
        rule(x, y + 160, detailW);
        sb(g, "Preview size", x, y + 173, TEXT);
        int start = x + 88, end = x + detailW - 45;
        int knob = start + (previewPercent - 60) * (end - start) / 50;
        fill(g, start, y + 178, end, y + 181, TRACK_OFF);
        fill(g, start, y + 178, knob, y + 181, ACCENT);
        glyph(1, knob - 5, y + 174, 11, TEXT);
        s(g, previewLabel, end + 10, y + 173, TEXT_SOFT);
        rule(x, y + 198, detailW);
    }

    // Sample stacks are only for the menu. Never read or modify player inventory.
    private void renderSampleItems(GuiGraphics g) {
        if (sampleItems == null) {
            sampleItems = new ItemStack[] { new ItemStack(Items.DIAMOND), new ItemStack(Items.GOLD_INGOT),
                    new ItemStack(Items.EMERALD), new ItemStack(Items.REDSTONE), new ItemStack(Items.ENCHANTED_BOOK),
                    new ItemStack(Items.ENDER_PEARL), new ItemStack(Items.GOLDEN_APPLE), new ItemStack(Items.POTION) };
        }
        int t = tileSize(), left = detailX + 204 - 2 * t;
        int top = vy - (int) detailScroll + previewY + 80 - t;
        g.enableScissor(r(detailX), r(vy), r(detailX + detailW), r(vy + vh));
        for (int i = 0; i < sampleItems.length; i++) {
            int x = left + i % 4 * t, y = top + i / 4 * t;
            float scale = r(t - 8) / 16f;
            g.pose().pushMatrix();
            g.pose().translate(r(x + 4), r(y + 4));
            g.pose().scale(scale, scale);
            g.renderFakeItem(sampleItems[i], 0, 0);
            g.pose().popMatrix();
        }
        g.disableScissor();
    }

    // ============================================================ module page logic

    private void openModule(WebModules.Def def) {
        current = def;
        gridReady = false;
        editingRow = -1;
        editor.focused = false;
        draggingPreview = false;
        detailScroll = detailTarget = detailMax = 0;
        previewY = -1;
        rows.clear();
        api = null;
        json = null;
        if (def == null) return;
        lastSelection = def.component();
        api = configs.get(def.component());
        if (api != null) loadJson();
        layoutModule();
    }

    private void loadJson() {
        try {
            JsonElement e = JsonParser.parseString(api.get());
            if (e.isJsonObject()) {
                json = e.getAsJsonObject();
            } else {
                json = null;
            }
        } catch (Throwable t) {
            json = null;
        }
    }

    private void layoutModule() {
        rows.clear();
        Meta m = meta().get(current.component());
        String description = m == null ? "" : m.desc();
        if (current.component().equals("PearlCatchOptimizer")) {
            description = "Click the pearl, switch slots and click the wind charge yourself. Timing shows local clicks, not server hits.";
        }
        boolean shulker = current.component().equals("ShulkerTooltip");
        if (shulker) description = summary(current);
        descLines = description.isEmpty() ? List.of() : font.split(Component.literal(description).withStyle(STYLE), detailW - 40);
        rowsTop = 49 + Math.max(1, descLines.size()) * 13;
        int bottom = json == null ? rowsTop + 36 : buildRows(m, rowsTop + 36);
        previewY = -1;
        if (shulker && !rows.isEmpty() && "enabled".equals(rows.getFirst().key)) {
            previewY = rowsTop + 72;
            for (int i = 1; i < rows.size(); i++) rows.get(i).y += 198;
            bottom += 198;
        }
        detailMax = Math.max(0, bottom + 12 - vh);
        detailScroll = Math.min(detailScroll, detailMax);
        detailTarget = Math.min(detailTarget, detailMax);
    }

    private int buildRows(Meta m, int y) {
        Map<String, Leaf> leaves = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();
        collectLeaves(json, "", 0, leaves, notes);

        Set<String> used = new HashSet<>();
        if (m != null) {
            for (String[] lab : m.labels()) {
                String path = lab[0];
                if (lab[1].isEmpty()) {
                    // hidden field: set somewhere else (e.g. the worn cape, picked in the Capes tab)
                    used.add(path);
                    continue;
                }
                Leaf leaf = leaves.get(path);
                if (leaf != null) {
                    y = addLeafRow(leaf, lab[1], y);
                    used.add(path);
                } else {
                    for (String n : notes) {
                        if (n.equals(path) || n.startsWith(path + ".")) {
                            y = addRow(K_NOTE, lab[1], null, null, y);
                            used.add(n);
                            break;
                        }
                    }
                }
            }
        }

        boolean header = false;
        for (Map.Entry<String, Leaf> e : leaves.entrySet()) {
            if (used.contains(e.getKey())) {
                continue;
            }
            Leaf leaf = e.getValue();
            JsonElement v = leaf.owner.get(leaf.key);
            if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()
                    && (v.getAsString().length() > 48 || v.getAsString().indexOf('\n') >= 0)) {
                continue;
            }
            if (!header) {
                y = addRow(K_SECTION, "More settings", null, null, y);
                header = true;
            }
            y = addLeafRow(leaf, prettify(leaf.key), y);
        }
        return y;
    }

    private int addLeafRow(Leaf leaf, String label, int y) {
        JsonElement v = leaf.owner.get(leaf.key);
        if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isBoolean()) {
            return addRow(K_BOOL, label, leaf.owner, leaf.key, y);
        }
        if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()
                && (v.getAsString().length() > 48 || v.getAsString().indexOf('\n') >= 0)) {
            return addRow(K_NOTE, label, null, null, y);
        }
        return addRow(K_VALUE, label, leaf.owner, leaf.key, y);
    }

    private void collectLeaves(JsonObject o, String prefix, int depth, Map<String, Leaf> out, List<String> notes) {
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            String key = e.getKey();
            if (current != null && current.component().equals("Performance") &&
                    (key.equals("boost") || key.equals("profile"))) continue;
            if (key.equals("port") || key.equals("advancedScripting") || key.equals("code")) continue;
            JsonElement v = e.getValue();
            String path = prefix + key;
            if (v.isJsonPrimitive() || v.isJsonNull()) {
                Leaf l = new Leaf();
                l.owner = o;
                l.key = key;
                out.put(path, l);
            } else if (v.isJsonObject() && depth < 3) {
                collectLeaves(v.getAsJsonObject(), path + ".", depth + 1, out, notes);
            } else {
                notes.add(path);
            }
        }
    }

    private int addRow(int kind, String label, JsonObject owner, String key, int y) {
        Row r = new Row();
        r.kind = kind;
        r.label = label;
        r.owner = owner;
        r.key = key;
        r.y = y;
        rows.add(r);
        return y + 36;
    }

    private static String prettify(String id) {
        StringBuilder sb = new StringBuilder(id.length() + 4);
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (i == 0) {
                sb.append(Character.toUpperCase(c));
            } else {
                if (Character.isUpperCase(c) && !Character.isUpperCase(id.charAt(i - 1))) {
                    sb.append(' ');
                }
                sb.append(c == '_' ? ' ' : c);
            }
        }
        return sb.toString();
    }

    /** Sends the edited JSON through the same API the web panel uses, then reloads what the game actually stored. */
    private void commit() {
        if (api == null || json == null) {
            return;
        }
        try {
            api.post(json.toString());
        } catch (Throwable ignored) {
        }
        loadJson();
        layoutModule();
        refreshStatuses();
    }

    private void finishEdit(boolean apply) {
        if (editingRow < 0) {
            return;
        }
        Row r = rows.get(editingRow);
        editingRow = -1;
        editor.focused = false;
        if (!apply) {
            return;
        }
        String text = editor.value.trim();
        JsonElement old = r.owner.get(r.key);
        try {
            if (old != null && old.isJsonPrimitive() && old.getAsJsonPrimitive().isNumber()) {
                r.owner.add(r.key, GameSettings.number(text, old.getAsString().matches("-?[0-9]+")));
            } else {
                r.owner.addProperty(r.key, text);
            }
        } catch (IllegalArgumentException e) {
            return;
        }
        commit();
    }

    private void startEdit(int rowIndex) {
        Row r = rows.get(rowIndex);
        editingRow = rowIndex;
        JsonElement v = r.owner.get(r.key);
        editor.value = v == null || v.isJsonNull() ? "" : v.getAsString();
        editor.focused = true;
        search.focused = false;
    }

    // ============================================================ input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x() / us, my = event.y() / us;
        int button = event.button();

        if (!in(mx, my, px, py, pw, ph)) {
            return false;
        }

        draggingPreview = false;
        int nav = navAt(mx, my);
        if (nav >= 0 && button == 0) {
            if (view == View.BOOST && nav != 12) FpsBoost.leave();
            finishEdit(true);
            search.focused = false;
            if (nav <= WebModules.GROUPS.length) {
                lastSelection = nav == 4 ? "ShulkerTooltip" : "";
                category = lastCategory = nav;
                lastScroll = 0;
                goHome();
            } else {
                switch (nav) {
                    case 7 -> openActive();
                    case 8 -> minecraft.setScreen(new GameSettings(this, null, null));
                    case 9 -> openShots();
                    case 10 -> openCapes();
                    case 11 -> openInfoPage(View.CREDITS);
                    case 12 -> openInfoPage(View.BOOST);
                    case 13 -> onClose();
                }
            }
            return true;
        }
        if (view == View.HOME) {
            double dx = mx - detailX, dy = my - vy + (int) detailScroll;
            if (editingRow >= 0) {
                if (in(dx, dy, detailW - 102, rows.get(editingRow).y + 6, 102, 24)) return true;
                finishEdit(true);
            }
            search.focused = in(mx, my, searchX, py + 9, searchW, 25);
            if (search.focused) {
                if (mx >= searchX + searchW - 21 && !search.value.isEmpty()) {
                    search.value = "";
                    searchChanged(search);
                }
                return true;
            }
            if (my < vy || my >= vy + vh) return true;
            if (mx >= mainX + LIST_W) return clickModule(button, dx, dy);
            if (!in(mx, my, mainX + 9, vy + LIST_TOP, cardW, vh - LIST_TOP)) return true;
            int index = ((int) (my - vy - LIST_TOP) + (int) scroll) / STEP;
            if (index >= shown.size()) return true;
            WebModules.Def def = shown.get(index);
            if (button == 1 || (button == 0 && mx >= mainX + LIST_W - 62 && statuses.containsKey(def.component()) && configs.containsKey(def.component()))) {
                quickToggle(def);
                if (def == current) {
                    float saved = detailTarget;
                    openModule(def);
                    detailScroll = detailTarget = Math.min(saved, detailMax);
                }
            } else if (button == 0) {
                activate(def);
            }
            return true;
        }

        if (button == 0 && in(mx, my, px + 196, py + 8, 118, 27)) {
            goHome();
            return true;
        }
        if (!in(mx, my, vx, vy, vw, vh)) return false;
        double cy = my - vy + (int) scroll;
        double cx = mx - vx;
        return switch (view) {
            case CREDITS -> clickCredits(button, cx, cy);
            case SHOTS -> clickShots(button, cx, cy);
            case ACTIVE -> clickActive(button, cx, cy);
            case CAPES -> clickCapes(button, cx, cy);
            case BOOST -> clickBoost(button, cx, cy);
            default -> false;
        };
    }

    private static final FpsBoost.Profile[] PROFILES = FpsBoost.Profile.values();

    private boolean clickBoost(int button, double x, double y) {
        if (button != 0) return false;
        if (in(x, y, vw - 172, 14, 172, 34)) {
            FpsBoost.toggle();
        } else {
            int step = (vw + 8) / 4;
            for (int i = 0; i < PROFILES.length; i++) {
                if (in(x, y, i * step, 174, step - 8, 28)) FpsBoost.select(PROFILES[i]);
            }
        }
        return true;
    }

    private void renderBoost(GuiGraphics g, int mx, int my) {
        int x = vx, y = vy - (int) scroll;
        var cfg = ConfigStore.instance.getConfig().performanceConfig;
        var p = cfg.profile;
        drawSeq(g, seq("FPS Boost", true), x, y + 12, TEXT, 1.9f);
        s(g, "One switch for all performance settings", x, y + 39, TEXT_DIM);
        int bx = x + vw - 172;
        boolean hover = in(mx, my, bx, y + 14, 172, 34);
        rpanel(g, bx, y + 14, 172, 34, 5f, hover ? 0xFFA8F7ED : ACCENT);
        String action = FpsBoost.measuring() ? "Cancel and disable" : cfg.boost ? "Disable FPS Boost" : "Enable FPS Boost";
        sb(g, action, bx + (172 - twb(action)) / 2, y + 25, 0xFF10181F);
        int card = (vw + 8) / 3;
        for (int i = 0; i < 3; i++) {
            int left = x + i * card;
            gradPanel(g, left, y + 65, card - 8, 61, i == 2 ? ACCENT : EDGE, 0xFF202730, 0xFF15171C);
            sb(g, i == 0 ? "BEFORE" : i == 1 ? "AFTER" : "CHANGE", left + 13, y + 76, TEXT_DIM);
            String value = i == 0 ? FpsBoost.before : i == 1 ? FpsBoost.after : FpsBoost.change;
            drawSeq(g, seq(value, true), left + 13, y + 94,
                    i != 2 ? TEXT : value.startsWith("-") && !value.equals("--") ? 0xFFFF987D : ACCENT, 1.5f);
        }
        s(g, FpsBoost.status, x, y + 135, TEXT_SOFT);
        sb(g, "PRESET", x, y + 157, TEXT_DIM);
        int step = (vw + 8) / 4;
        for (int i = 0; i < PROFILES.length; i++) {
            int left = x + i * step;
            boolean selected = p == PROFILES[i];
            boolean hot = !FpsBoost.measuring() && in(mx, my, left, y + 174, step - 8, 28);
            rpanel(g, left, y + 174, step - 8, 28, 4f, selected ? 0xFF134044 : hot ? EDGE_HOVER : 0xFF20232B);
            String label = PROFILES[i].label;
            sb(g, label, left + (step - 8 - twb(label)) / 2, y + 182, selected ? ACCENT : TEXT);
        }
        sb(g, cfg.boost ? "ACTIVE SETTINGS" : "PRESET PREVIEW", x, y + 221, cfg.boost ? ACCENT : TEXT_DIM);
        rule(x, y + 240, vw);
        s(g, "Decorative particles   -" + p.reduction + "%", x, y + 252, TEXT);
        s(g, "Mobs   " + p.mobs + " blocks     /     Players   unchanged", x, y + 274, TEXT);
        s(g, "Drops   " + p.items + " blocks     /     Armor stands   " + p.stands, x, y + 296, TEXT);
        s(g, "Item clustering     /     Smart ESP", x + vw / 2, y + 252, TEXT);
        s(g, "HUD and nametag cache     /     Buffer reuse", x + vw / 2, y + 274, TEXT);
        s(g, "Background limit   up to 30 FPS", x + vw / 2, y + 296, TEXT);
    }

    private void openInfoPage(View page) {
        finishEdit(false);
        view = page;
        current = null;
        api = null;
        json = null;
        rows.clear();
        descLines = List.of();
        search.focused = false;
        contentH = page == View.BOOST ? 336 : 300;
        scroll = scrollTarget = 0;
    }

    private void renderCredits(GuiGraphics g, int mx, int my) {
        int ox = vx, oy = vy - (int) scroll;

        String kicker = "TEAM";
        int kw = twb(kicker) + 28;
        rpanel(g, ox, oy + 6, kw, 18, 3f, 0xFF11333A);
        fill(g, ox + 9, oy + 13, ox + 14, oy + 18, ACCENT);
        sb(g, kicker, ox + 20, oy + 10, ACCENT);
        drawSeq(g, seq("Credits", true), ox, oy + 32, TEXT, 1.9f);
        s(g, "The people behind Hellenic Client.", ox, oy + 72, TEXT_DIM);

        int cw = (vw - GAP) / 2;
        for (int i = 0; i < CREDIT_NAMES.length; i++) {
            int x = ox + (i % 2) * (cw + GAP), y = oy + 100 + (i / 2) * 50;
            boolean hover = in(mx, my, x, y, cw, 42) && in(mx, my, mainX, vy, mainW, vh);
            gradPanel(g, x, y, cw, 42, hover ? EDGE_HOVER : EDGE, hover ? 0xFF2C3037 : 0xFF1E2026, 0xFF15171C);
            int col = CREDIT_COLORS[i % CREDIT_COLORS.length];
            gradPanel(g, x + 8, y + 7, 28, 28, col, mix(col, 0xFF000000, 0.15f), mix(col, 0xFF000000, 0.45f));
            cs(g, CREDIT_NAMES[i].substring(0, 1).toUpperCase(Locale.ROOT), x + 22, y + 15, 0xFFFFFFFF, true);
            sb(g, fit(CREDIT_NAMES[i], cw - 56), x + 46, y + 15, TEXT);
        }

        // Discord card
        int dy = oy + 212;
        boolean dh = in(mx, my, ox, dy, vw, 64) && in(mx, my, mainX, vy, mainW, vh);
        gradPanel(g, ox, dy, vw, 64, dh ? ACCENT : ACCENT_DK, dh ? 0xFF393459 : 0xFF133741, 0xFF102028);
        sb(g, "Join our Discord", ox + 16, dy + 13, TEXT);
        s(g, "Support, updates and suggestions.", ox + 16, dy + 28, TEXT_DIM);
        s(g, "discord.gg/tx3Z54Qmkt", ox + 16, dy + 42, ACCENT);
        String btn = "Open Discord";
        int bw2 = tw(btn) + 28, bx = ox + vw - bw2 - 14, by = dy + 21;
        gradPanel(g, bx, by, bw2, 22, dh ? 0xFFFFFFFF : ACCENT, ACCENT_DK, 0xFF124753);
        cs(g, btn, bx + bw2 / 2, by + 6, 0xFFFFFFFF, true);
    }

    private boolean clickCredits(int button, double x, double y) {
        if (button == 0 && in(x, y, 0, 212, vw, 64)) {
            Util.getPlatform().openUri(DISCORD_URL);
            return true;
        }
        return false;
    }

    // ============================================================ active modules tab

    private void openActive() {
        finishEdit(false);
        view = View.ACTIVE;
        current = null;
        api = null;
        json = null;
        rows.clear();
        descLines = List.of();
        search.focused = false;
        refreshStatuses();
        buildActive();
        scroll = scrollTarget = 0;
    }

    private void buildActive() {
        active.clear();
        for (WebModules.Def d : WebModules.ALL) {
            if (Boolean.TRUE.equals(statuses.get(d.component()))) {
                active.add(d);
            }
        }
        cols = vw >= 380 ? 2 : 1;
        cardW = (vw - GAP * (cols - 1)) / cols;
        cards.clear();
        int rowsN = (active.size() + cols - 1) / cols;
        contentH = ACTIVE_TOP + Math.max(rowsN * (CARD_H + GAP), 40) + 20;
        clampScroll();
    }

    private void renderActive(GuiGraphics g, int mx, int my) {
        int ox = vx, oy = vy - (int) scroll;

        String kicker = "OVERVIEW";
        int kw = twb(kicker) + 28;
        rpanel(g, ox, oy + 6, kw, 18, 3f, 0xFF11333A);
        fill(g, ox + 9, oy + 13, ox + 14, oy + 18, ACCENT);
        sb(g, kicker, ox + 20, oy + 10, ACCENT);
        drawSeq(g, seq("Active Modules", true), ox, oy + 32, TEXT, 1.9f);

        s(g, active.isEmpty() ? "No modules are enabled right now."
                : active.size() + (active.size() == 1 ? " module is enabled." : " modules are enabled.")
                + "  Right click a card to turn it off.", ox, oy + 72, TEXT_DIM);

        var hud = ConfigStore.instance.getConfig().hudConfig;
        for (int i = 0; i < HUD_OPTIONS.length; i++) {
            int x = ox + hudOptionX(i), y = oy + 31;
            boolean hover = in(mx, my, x, y, HUD_WIDTH, 26) && in(mx, my, mainX, vy, mainW, vh);
            boolean on = switch (i) {
                case 0 -> hud.enabled;
                case 1 -> hud.showFps;
                default -> hud.showModules;
            };
            rpanel(g, x, y, HUD_WIDTH, 26, 3f, hover ? 0xFF30343D : 0xFF1E2128);
            sb(g, HUD_OPTIONS[i], x + 10, y + 7, on ? TEXT : TEXT_DIM);
            drawSwitch(g, x + HUD_WIDTH - 41, y + 5, on ? 1f : 0f);
        }

        int step = CARD_H + GAP;
        int firstRow = Math.max(0, (int) ((scroll - ACTIVE_TOP) / step));
        int lastRow = Math.min((active.size() + cols - 1) / cols - 1, (int) ((scroll + vh - ACTIVE_TOP) / step));
        for (int row = firstRow; row <= lastRow; row++) {
            int cy = oy + ACTIVE_TOP + row * step;
            for (int c = 0; c < cols; c++) {
                int idx = row * cols + c;
                if (idx >= active.size()) {
                    break;
                }
                drawCard(g, active.get(idx), ox + c * (cardW + GAP), cy, mx, my);
            }
        }
    }

    private static final String[] HUD_OPTIONS = {"HUD", "FPS", "Module list"};
    private static final int HUD_WIDTH = 116;

    private int hudOptionX(int index) {
        return vw - (HUD_OPTIONS.length - index) * (HUD_WIDTH + GAP) + GAP;
    }

    private boolean clickActive(int button, double x, double y) {
        for (int i = 0; i < HUD_OPTIONS.length; i++) {
            if (button == 0 && in(x, y, hudOptionX(i), 31, HUD_WIDTH, 26)) {
                var hud = ConfigStore.instance.getConfig().hudConfig;
                switch (i) {
                    case 0 -> HudController.instance.toggleHud();
                    case 1 -> hud.showFps = !hud.showFps;
                    case 2 -> hud.showModules = !hud.showModules;
                }
                if (i != 0) ConfigStore.instance.requestWrite();
                return true;
            }
        }
        if (y < ACTIVE_TOP) {
            return false;
        }
        int step = CARD_H + GAP;
        int row = (int) ((y - ACTIVE_TOP) / step);
        double offY = (y - ACTIVE_TOP) - row * step;
        if (offY >= CARD_H) {
            return false;
        }
        for (int c = 0; c < cols; c++) {
            double cx0 = c * (cardW + GAP);
            if (x >= cx0 && x < cx0 + cardW) {
                int idx = row * cols + c;
                if (idx >= active.size()) {
                    return false;
                }
                WebModules.Def d = active.get(idx);
                boolean onSwitch = x >= cx0 + cardW - 56 && configs.containsKey(d.component());
                if (button == 1 || (button == 0 && onSwitch)) {
                    quickToggle(d);
                    buildActive();
                } else if (button == 0) {
                    activate(d);
                }
                return true;
            }
        }
        return false;
    }

    // ============================================================ capes tab

    private void openCapes() {
        finishEdit(false);
        view = View.CAPES;
        current = null;
        api = null;
        json = null;
        rows.clear();
        descLines = List.of();
        search.focused = false;
        capeNote = null;
        scroll = scrollTarget = 0;
        layoutCapes();
    }

    /** Card grid: "No cape" first, then every cape; each card shows the cape's outer side (10:16). */
    private void layoutCapes() {
        capeCols = vw >= 520 ? 5 : vw >= 400 ? 4 : 3;
        capeW = (vw - GAP * (capeCols - 1)) / capeCols;
        capeImgH = Math.round((capeW - 28) * 1.6f);
        capeRowH = capeImgH + 52 + GAP;
        int items = HellenicCape.CAPES.size() + 1;
        int rowsN = (items + capeCols - 1) / capeCols;
        contentH = CAPE_TOP + rowsN * capeRowH + 12;
        clampScroll();
    }

    private void renderCapes(GuiGraphics g, int mx, int my) {
        int ox = vx, oy = vy - (int) scroll;

        String kicker = "COSMETICS";
        int kw = twb(kicker) + 28;
        rpanel(g, ox, oy + 6, kw, 18, 3f, 0xFF11333A);
        fill(g, ox + 9, oy + 13, ox + 14, oy + 18, ACCENT);
        sb(g, kicker, ox + 20, oy + 10, ACCENT);
        drawSeq(g, seq("Capes", true), ox, oy + 32, TEXT, 1.9f);

        boolean noteOn = capeNote != null && System.currentTimeMillis() - capeNoteAt < 2500;
        s(g, noteOn ? capeNote : "Click a cape to wear it. Only you can see it, press F5 to look.", ox, oy + 72, noteOn ? GREEN : TEXT_DIM);

        HellenicCapeConfig cfg = ConfigStore.instance.getConfig().hellenicCapeConfig;
        String worn = cfg.enabled ? HellenicCape.find(cfg.cape).id() : null;

        int items = HellenicCape.CAPES.size() + 1;
        int cardH = capeImgH + 52;
        int firstRow = Math.max(0, (int) ((scroll - CAPE_TOP) / capeRowH));
        int lastRow = Math.min((items + capeCols - 1) / capeCols - 1, (int) ((scroll + vh - CAPE_TOP) / capeRowH));
        for (int row = firstRow; row <= lastRow; row++) {
            for (int c = 0; c < capeCols; c++) {
                int idx = row * capeCols + c;
                if (idx >= items) {
                    break;
                }
                HellenicCape.Cape cape = idx == 0 ? null : HellenicCape.CAPES.get(idx - 1);
                boolean on = cape == null ? worn == null : cape.id().equals(worn);
                int x = ox + c * (capeW + GAP), y = oy + CAPE_TOP + row * capeRowH;
                boolean hover = in(mx, my, x, y, capeW, cardH) && in(mx, my, mainX, vy, mainW, vh);

                if (on) {
                    rpanel(g, x - 2, y - 2, capeW + 4, cardH + 4, 4f, 0x1812E4F6);
                    rpanel(g, x - 1, y - 1, capeW + 2, cardH + 2, 3.2f, 0x3412E4F6);
                }
                gradPanel(g, x, y, capeW, cardH,
                        on ? ACCENT : (hover ? EDGE_HOVER : EDGE),
                        on ? 0xFF143039 : (hover ? 0xFF2C3037 : 0xFF1E2026),
                        on ? 0xFF101F28 : 0xFF15171C);

                int iw = capeW - 28, ix = x + 14, iy = y + 10;
                if (cape != null) {
                    rpanel(g, ix - 1, iy - 1, iw + 2, capeImgH + 2, 2f, 0xFF07040C);
                    int X = r(ix), Y = r(iy);
                    // outer side of the cape = texture area (16,16)-(176,272) of the 1024x512 texture
                    cur.blit(cape.texturePath(), X, Y, 16f, 16f,
                            r(ix + iw) - X, r(iy + capeImgH) - Y, 160, 256, 1024, 512, 0xFFFFFFFF);
                } else {
                    gradPanel(g, ix, iy, iw, capeImgH, on ? ACCENT_DK : EDGE, 0xFF191C2C, 0xFF121420);
                    icon(g, "close", ix + iw / 2 - 9, iy + capeImgH / 2 - 9, 18, on ? ACCENT : TEXT_FAINT);
                }

                String name = cape == null ? "No cape" : cape.name();
                sb(g, fit(name, capeW - 18), x + 9, y + capeImgH + 18, TEXT);
                String sub = on ? "Equipped" : (cape == null ? "Hide the cape" : cape.note());
                s(g, fit(sub, capeW - 18), x + 9, y + capeImgH + 31, on ? GREEN : TEXT_DIM);
            }
        }
    }

    private boolean clickCapes(int button, double x, double y) {
        if (button != 0 || y < CAPE_TOP || x < 0) {
            return false;
        }
        int row = (int) ((y - CAPE_TOP) / capeRowH);
        double offY = (y - CAPE_TOP) - row * capeRowH;
        if (offY >= capeImgH + 52) {
            return false;
        }
        for (int c = 0; c < capeCols; c++) {
            double cx0 = c * (capeW + GAP);
            if (x >= cx0 && x < cx0 + capeW) {
                int idx = row * capeCols + c;
                if (idx > HellenicCape.CAPES.size()) {
                    return false;
                }
                HellenicCapeConfig cfg = ConfigStore.instance.getConfig().hellenicCapeConfig;
                if (idx == 0) {
                    cfg.enabled = false;
                    capeNote = "Cape hidden";
                } else {
                    HellenicCape.Cape cape = HellenicCape.CAPES.get(idx - 1);
                    cfg.cape = cape.id();
                    cfg.enabled = true;
                    capeNote = "Wearing " + cape.name() + " - press F5 to see it";
                }
                capeNoteAt = System.currentTimeMillis();
                ConfigStore.instance.requestWrite();
                refreshStatuses();
                return true;
            }
        }
        return false;
    }

    // ============================================================ screenshot manager

    private File shotDir() {
        return new File(minecraft.gameDirectory, "screenshots");
    }

    private void openShots() {
        finishEdit(false);
        view = View.SHOTS;
        current = null;
        api = null;
        json = null;
        rows.clear();
        descLines = List.of();
        search.focused = false;
        shotNote = null;

        releaseShots();
        shots.clear();
        File[] files = shotDir().listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".png"));
        if (files != null) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
            for (int i = 0; i < files.length && i < SHOT_LIMIT; i++) {
                Shot sh = new Shot();
                sh.file = files[i];
                String n = files[i].getName();
                sh.name = n.substring(0, n.length() - 4);
                shots.add(sh);
            }
        }
        scroll = scrollTarget = 0;
        layoutShots();
    }

    private void layoutShots() {
        shotCols = vw >= 420 ? 3 : 2;
        shotW = (vw - GAP * (shotCols - 1)) / shotCols;
        shotImgH = shotW * 9 / 16;
        shotRowH = shotImgH + 24 + GAP;
        int rowsN = (shots.size() + shotCols - 1) / shotCols;
        contentH = SHOT_TOP + Math.max(rowsN * shotRowH, 60) + 20;
        clampScroll();
    }

    /** Frees the GPU textures of the thumbnails. */
    private void releaseShots() {
        if (minecraft == null) {
            return;
        }
        for (Shot sh : shots) {
            if (sh.tex != null) {
                minecraft.getTextureManager().release(sh.tex);
                sh.tex = null;
            }
        }
    }

    /** Reads one screenshot from disk and uploads a 320px-wide thumbnail (called at most once per frame). */
    private void loadThumb(Shot sh) {
        try (InputStream in = Files.newInputStream(sh.file.toPath()); NativeImage src = NativeImage.read(in)) {
            int w = Math.min(320, src.getWidth());
            int h = Math.max(1, src.getHeight() * w / src.getWidth());
            NativeImage dst = new NativeImage(w, h, false);
            src.resizeSubRectTo(0, 0, src.getWidth(), src.getHeight(), dst);
            Identifier id = Identifier.fromNamespaceAndPath("hellenicclient", "shots/" + SHOT_IDS.incrementAndGet());
            minecraft.getTextureManager().register(id, new DynamicTexture(() -> "hellenic screenshot", dst));
            sh.tex = id;
            sh.tw = w;
            sh.th = h;
        } catch (Throwable t) {
            sh.failed = true;
        }
    }

    private void renderShots(GuiGraphics g, int mx, int my) {
        int ox = vx, oy = vy - (int) scroll;

        String kicker = "GALLERY";
        int kw = twb(kicker) + 28;
        rpanel(g, ox, oy + 6, kw, 18, 3f, 0xFF11333A);
        fill(g, ox + 9, oy + 13, ox + 14, oy + 18, ACCENT);
        sb(g, kicker, ox + 20, oy + 10, ACCENT);
        drawSeq(g, seq("Screenshots", true), ox, oy + 32, TEXT, 1.9f);

        boolean noteOn = shotNote != null && System.currentTimeMillis() - shotNoteAt < 2500;
        s(g, noteOn ? shotNote : "Click to open  -  Right click to copy the image", ox, oy + 72, noteOn ? GREEN : TEXT_DIM);

        String folder = "Open folder";
        int bw2 = tw(folder) + 28, bx = ox + vw - bw2, by = oy + 36;
        boolean fh = in(mx, my, bx, by, bw2, 22) && in(mx, my, mainX, vy, mainW, vh);
        gradPanel(g, bx, by, bw2, 22, fh ? ACCENT : EDGE, fh ? 0xFF393459 : 0xFF202437, 0xFF15171C);
        cs(g, folder, bx + bw2 / 2, by + 7, TEXT, false);

        if (shots.isEmpty()) {
            s(g, "No screenshots yet - press F2 in game to take one.", ox, oy + SHOT_TOP + 8, TEXT_DIM);
            return;
        }

        boolean loaded = false;
        int firstRow = Math.max(0, (int) ((scroll - SHOT_TOP) / shotRowH));
        int lastRow = Math.min((shots.size() + shotCols - 1) / shotCols - 1, (int) ((scroll + vh - SHOT_TOP) / shotRowH));
        for (int row = firstRow; row <= lastRow; row++) {
            for (int c = 0; c < shotCols; c++) {
                int idx = row * shotCols + c;
                if (idx >= shots.size()) {
                    break;
                }
                Shot sh = shots.get(idx);
                int x = ox + c * (shotW + GAP), y = oy + SHOT_TOP + row * shotRowH;
                boolean hover = in(mx, my, x, y, shotW, shotImgH + 22) && in(mx, my, mainX, vy, mainW, vh);

                if (sh.tex == null && !sh.failed && !loaded) {
                    loaded = true;
                    loadThumb(sh);
                }

                gradPanel(g, x, y, shotW, shotImgH + 22, hover ? ACCENT : EDGE, hover ? 0xFF2C3037 : 0xFF1E2026, 0xFF15171C);
                int ix = r(x) + bw + 1, iy = r(y) + bw + 1;
                int iw = r(x + shotW) - r(x) - 2 * (bw + 1), ih = r(y + shotImgH) - r(y) - bw - 1;
                if (sh.tex != null) {
                    cur.blit(sh.tex, ix, iy, 0f, 0f, iw, ih, sh.tw, sh.th, sh.tw, sh.th, 0xFFFFFFFF);
                } else {
                    cur.rect(ix, iy, ix + iw, iy + ih, 0xFF10121E, 0xFF10121E);
                    cs(g, sh.failed ? "Can't load" : "Loading...", x + shotW / 2, y + shotImgH / 2 - 4, TEXT_FAINT, false);
                }
                s(g, fit(sh.name, shotW - 14), x + 7, y + shotImgH + 6, hover ? TEXT : TEXT_SOFT);
            }
        }
    }

    private boolean clickShots(int button, double x, double y) {
        String folder = "Open folder";
        int bw2 = tw(folder) + 28;
        if (button == 0 && in(x, y, vw - bw2, 36, bw2, 22)) {
            File dir = shotDir();
            if (dir.isDirectory()) {
                Util.getPlatform().openFile(dir);
            }
            return true;
        }
        if (y < SHOT_TOP || x < 0) {
            return false;
        }
        int row = (int) ((y - SHOT_TOP) / shotRowH);
        double offY = (y - SHOT_TOP) - row * shotRowH;
        if (offY >= shotImgH + 22) {
            return false;
        }
        for (int c = 0; c < shotCols; c++) {
            double cx0 = c * (shotW + GAP);
            if (x >= cx0 && x < cx0 + shotW) {
                int idx = row * shotCols + c;
                if (idx >= shots.size()) {
                    return false;
                }
                Shot sh = shots.get(idx);
                if (button == 0) {
                    Util.getPlatform().openFile(sh.file);
                } else if (button == 1) {
                    copyImage(sh.file);
                }
                return true;
            }
        }
        return false;
    }

    private void setShotNote(String text) {
        shotNote = text;
        shotNoteAt = System.currentTimeMillis();
    }

    /**
     * Puts the picture itself on the clipboard (paste into Discord etc.) by asking Windows PowerShell to do it - AWT's
     * clipboard is unreliable inside Minecraft. The path goes through an environment variable, never into a command
     * string. Falls back to copying the file path if that fails.
     */
    private void copyImage(File file) {
        setShotNote("Copying image...");
        String path = file.getAbsolutePath();
        Thread t = new Thread(() -> {
            boolean ok = false;
            try {
                ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-STA", "-Command",
                        "Add-Type -AssemblyName System.Windows.Forms; Add-Type -AssemblyName System.Drawing; "
                                + "$img = [System.Drawing.Image]::FromFile($env:HC_SHOT_PATH); "
                                + "[System.Windows.Forms.Clipboard]::SetImage($img); $img.Dispose()");
                pb.environment().put("HC_SHOT_PATH", path);
                pb.redirectErrorStream(true);
                Process p = pb.start();
                p.getInputStream().readAllBytes();
                ok = p.waitFor() == 0;
            } catch (Throwable ignored) {
            }
            if (ok) {
                setShotNote("Image copied - paste it with Ctrl+V");
            } else {
                minecraft.execute(() -> minecraft.keyboardHandler.setClipboard(path));
                setShotNote("Couldn't copy the image - path copied instead");
            }
        }, "hellenic-copy-image");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void removed() {
        if (view == View.BOOST) FpsBoost.leave();
        releaseShots();
        super.removed();
    }

    private void activate(WebModules.Def d) {
        if (!d.link().isEmpty() || !configs.containsKey(d.component())) {
            openSettings(d);
            return;
        }
        if (view != View.HOME) {
            category = lastCategory = 0;
            lastSearch = search.value = "";
            lastSelection = d.component();
            goHome();
            scroll = scrollTarget = Math.min(maxScroll(), shown.indexOf(d) * STEP);
        } else {
            openModule(d);
        }
    }

    /** Flips the module's "enabled" switch through the same API the web panel uses. */
    private void quickToggle(WebModules.Def d) {
        if (d.dangerous() || !d.link().isEmpty()) {
            return;
        }
        SimpleConfigApi<?> a = configs.get(d.component());
        if (a == null) {
            return;
        }
        try {
            JsonObject o = JsonParser.parseString(a.get()).getAsJsonObject();
            JsonElement en = o.get("enabled");
            if (en != null && en.isJsonPrimitive() && en.getAsJsonPrimitive().isBoolean()) {
                o.addProperty("enabled", !en.getAsBoolean());
                a.post(o.toString());
                refreshStatuses();
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean clickModule(int button, double x, double y) {
        if (button != 0) {
            return false;
        }
        if (current == null || x < 0 || x >= detailW) return false;
        if (in(x, y, 0, rowsTop + 4, detailW, 26)) {
            openSettings(current);
            return true;
        }
        if (previewY >= 0 && in(x, y, 80, previewY + 166, detailW - 115, 26)) {
            draggingPreview = true;
            resizePreview(x);
            return true;
        }
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (!in(x, y, 0, row.y, detailW, 36)) continue;
            if (row.kind == K_BOOL) {
                row.owner.addProperty(row.key, !row.owner.get(row.key).getAsBoolean());
                commit();
            } else if (row.kind == K_VALUE && row.owner.get(row.key).isJsonPrimitive()
                    && row.owner.getAsJsonPrimitive(row.key).isNumber()
                    && !row.key.toLowerCase(java.util.Locale.ROOT).endsWith("color")
                    && !row.key.equals("outlineMethod")) {
                startEdit(i);
            } else if (row.kind == K_NOTE || row.kind == K_VALUE) openSettings(current);
            return true;
        }
        return false;
    }

    private void resizePreview(double x) {
        previewPercent = Math.clamp(60 + Math.round(50 * (x - 88) / (detailW - 133)), 60, 110);
        previewLabel = previewPercent + " %";
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!draggingPreview) return false;
        resizePreview(event.x() / us - detailX);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        boolean dragging = draggingPreview;
        draggingPreview = false;
        return dragging;
    }

    private void goHome() {
        if (view == View.BOOST) FpsBoost.leave();
        finishEdit(false);
        view = View.HOME;
        refreshStatuses();
        float restore = lastScroll;
        rebuildList();
        scroll = scrollTarget = lastScroll = Math.min(restore, maxScroll());
    }

    private void openSettings(WebModules.Def d) {
        minecraft.setScreen(new GameSettings(this, d, configs.get(d.component())));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (view == View.HOME && x / us >= mainX + LIST_W) {
            detailTarget = Math.clamp(detailTarget - (float) scrollY * 36, 0f, detailMax);
        } else {
            scrollTarget -= (float) scrollY * STEP;
            clampScroll();
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        Field f = activeField();
        if (f != null) {
            String s = event.codepointAsString();
            if (!s.isEmpty() && s.charAt(0) >= 32) {
                f.type(s);
                searchChanged(f);
            }
            return true;
        }
        return false;
    }

    private void searchChanged(Field f) {
        if (f == search) {
            lastSearch = search.value;
            lastSelection = "";
            rebuildList();
        }
    }

    private Field activeField() {
        if (editingRow >= 0 && editor.focused) {
            return editor;
        }
        if (view == View.HOME && search.focused) {
            return search;
        }
        return null;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        Field f = activeField();

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (editingRow >= 0) {
                finishEdit(false);
            } else if (f != null) {
                f.focused = false;
            } else if (view != View.HOME) {
                goHome();
            } else {
                onClose();
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_K && event.hasControlDown() && view == View.HOME) {
            finishEdit(true);
            search.focused = true;
            return true;
        }
        if (f != null) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                f.backspace();
                searchChanged(f);
            } else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (f == editor) {
                    finishEdit(true);
                } else {
                    f.focused = false;
                }
            } else if (event.isPaste()) {
                String clip = minecraft.keyboardHandler.getClipboard();
                if (clip != null) {
                    f.type(clip.replace('\n', ' ').replace('\r', ' '));
                    searchChanged(f);
                }
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT_SHIFT) {
            onClose();
            return true;
        }
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void onClose() {
        if (view == View.HOME) {
            lastScroll = scrollTarget;
        }
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        // own dim background is drawn in render(); skipping vanilla blur keeps the menu cheap
    }
}
