package gr.hellenic.client.menu;

import com.google.gson.*;
import gr.hellenic.client.common.Registries;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.webui.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.Items;

import java.nio.file.Path;
import java.util.*;

import static gr.hellenic.client.menu.SettingsScreen.*;

final class GameSettings extends SettingsScreen {
    private final WebModules.Def def;
    private final SimpleConfigApi<?> config;
    private final ApiHandler registry;
    private final ScriptSettings scripts = new ScriptSettings(this);
    private final RuleSettings rules = new RuleSettings(this);
    private final WorldSettings worlds = new WorldSettings(this);
    private static final Map<String, List<String>> CHOICES = Map.of(
            "mode", List.of("HOTBAR", "INVENTORY"),
            "method", List.of("VanillaFly", "CreativeFly"),
            "widthMode", List.of("PERCENT", "ABSOLUTE"),
            "heightMode", List.of("PERCENT", "ABSOLUTE"),
            "aimAssistMode", List.of("AIM_ASSIST_CENTER", "AIM_ASSIST_HEAD"),
            "renderer", List.of("VANILLA", "AWT", "STB"),
            "delayMode", List.of("ConstDelay", "Cooldown"));

    GameSettings(Screen parent, WebModules.Def def, SimpleConfigApi<?> config) {
        super(parent, def == null ? "Favorites" : def.name());
        this.def = def;
        this.config = config;
        this.registry = ApiHandler.current != null ? ApiHandler.current : new ApiHandler();
    }

    ApiBase api(String route) {
        var a = registry.find(route);
        if (a == null) throw new IllegalStateException("Unknown action " + route);
        return a;
    }

    static JsonObject obj(Object... fields) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < fields.length; i += 2) {
            Object value = fields[i + 1];
            o.add((String) fields[i], value instanceof JsonElement e ? e : ConfigStore.instance.gson.toJsonTree(value));
        }
        return o;
    }

    static String str(JsonObject o, String key) {
        JsonElement element = o.get(key);
        return element == null || element.isJsonNull() ? "" : element.getAsString();
    }

    static String label(String key) {
        String s = key.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replace('_', ' ');
        return s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    JsonElement get(String route) throws Throwable { return JsonParser.parseString(api(route).get()); }
    JsonElement post(String route, JsonElement value) throws Throwable {
        JsonElement r = JsonParser.parseString(api(route).post(value.toString()));
        if (r.isJsonObject()) {
            JsonObject o = r.getAsJsonObject();
            if (!str(o, "error").isBlank()) throw new IllegalArgumentException(str(o, "error"));
            if (o.has("ok") && !o.get("ok").getAsBoolean()) throw new IllegalArgumentException(str(o, "message"));
        }
        return r;
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    @Override void populate() throws Throwable {
        List<String> favorites = ConfigStore.instance.getConfig().menuFavorites;
        if (def == null) {
            for (var module : WebModules.ALL) {
                if (favorites.contains(module.component())) row(module.name(), label(module.group()), () -> {
                    var route = registry.find(module.api().isBlank() ? module.path() : module.api());
                    if (!(route instanceof SimpleConfigApi<?>)) route = registry.find(module.path());
                    minecraft.setScreen(new GameSettings(this, module, route instanceof SimpleConfigApi<?> c ? c : null));
                });
            }
            if (favorites.isEmpty()) info("Choose Add to favorites at the bottom of any settings page.");
            return;
        }
        String id = def.component();
        switch (id) {
            case "BlockESP" -> rules.blocks();
            case "EntityESP", "EntityOwner" -> rules.entities();
            case "KeyBindingScripts", "Blink", "TeleportHack", "FakeLag", "Zoom" -> scripts.bindings(id);
            case "Profiles" -> worlds.profiles();
            case "WorldDownload" -> worlds.download();
            case "Debugging" -> scripts.debug();
            case "Reset" -> worlds.reset();
            case "AutoDisconnect", "Tps" -> scripts.example(id);
            case "LanguageDocs", "LLM-Guide", "LLM-API" -> scripts.guide(id);
            default -> {
                if (config == null) throw new IllegalStateException("Missing local settings for " + id);
                JsonObject data = JsonParser.parseString(config.get()).getAsJsonObject();
                if (id.equals("UserName") && !data.has("name")) data.addProperty("name","");
                Action apply = () -> config.post(data.toString());
                scripts.module(id, data);
                worlds.actions(id, data, apply);
                if (id.equals("AutoCrop")) {
                    var crop = gr.hellenic.client.modules.automation.AutoCrop.instance;
                    var names = crop.savedFarms();
                    row("Saved farms (" + names.size() + ")", crop.activeFarm(), () -> page("Saved farms", () -> {
                        info("Farms for this world and dimension. Load a farm, then enable Auto Crop.");
                        for (String name : crop.savedFarms()) {
                            row(name, "Load", () -> { crop.loadFarm(name); back(); });
                            row("Delete " + name, "Delete", RED, () -> confirm("Delete " + name + "?", () -> crop.deleteFarm(name)));
                        }
                    }));
                    row("Save farm as", "+", () -> edit("Farm name", "", crop::saveFarm));
                    fields(data, apply, Set.of());
                    info("Server Auto Pickup skips drops. Enable only if the server collects them.");
                    info("Set A and B on a flat farm. Set A starts a new selection.");
                    row("Set A here", crop.corner(true), () -> { crop.select(true); refresh(); });
                    row("Set B here", crop.corner(false), () -> { crop.select(false); refresh(); });
                    row("Clear area", "Reset", () -> { crop.clear(); refresh(); });
                    info("Stand inside the farm and look at a chest. Only sugar cane moves, including hotbar stacks.");
                    row("Set chest", crop.chestLabel(), () -> { crop.selectChest(); refresh(); });
                    row("Clear chest", "Reset", () -> { crop.clearChest(); refresh(); });
                    info("Save once. Chest and settings edits are saved for the selected farm.");
                }
                if (id.equals("KillAura")) {
                    row("Attack priorities", "Manage >", () -> rules.priorities(data, apply));
                    optional(data, "maxHorizontalAngle", apply);
                    optional(data, "maxVerticalAngle", apply);
                }
                if (id.equals("ExplorationMiniMap")) optional(data, "scanFromY", apply);
                if (id.equals("Core")) info("Advanced scripting grants scripts access to files, commands and the network. Only use scripts you trust.");
                if (!id.equals("AutoCrop")) fields(data, apply, Set.of("code", "priorities", "customEntries", "maxHorizontalAngle",
                        "maxVerticalAngle", "scanFromY", "port", "entries", "cape"));
            }
        }
        if (id.equals("Reset")) return;
        boolean saved = favorites.contains(id);
        row(saved ? "Remove from favorites" : "Add to favorites", saved ? "Saved" : "+", () -> {
            if (saved) favorites.remove(id); else favorites.add(id);
            ConfigStore.instance.requestWrite();
            refresh();
        });
    }

    void optional(JsonObject data, String key, Action apply) {
        row(label(key), data.has(key) ? str(data,key) : "Default", () ->
                edit(label(key) + " (blank resets)", str(data,key), v -> {
                    if (v.isBlank()) data.remove(key);
                    else data.add(key, number(v, key.equals("scanFromY")));
                    apply.run();
                }));
    }

    static JsonPrimitive number(String v, boolean integer) {
        if (integer) return new JsonPrimitive(Integer.parseInt(v.strip()));
        double n = Double.parseDouble(v.strip().replace(',', '.'));
        require(Double.isFinite(n), "Enter a finite number");
        return new JsonPrimitive(n);
    }

    void fields(JsonObject data, Action apply, Set<String> skip) {
        for (var entry : data.entrySet()) {
            String key = entry.getKey();
            if (skip.contains(key)) continue;
            JsonElement value = entry.getValue();
            String title = label(key);
            if (value.isJsonObject()) {
                row(title, "Settings >", () -> page(title, () -> fields(value.getAsJsonObject(), apply, Set.of())));
            } else if (value.isJsonArray()) {
                var array = value.getAsJsonArray();
                row(title, array.size() + " selected >", () -> page(title, () -> itemList(key, array, apply)));
            } else if (!value.isJsonNull()) {
                JsonPrimitive p = value.getAsJsonPrimitive();
                if (p.isBoolean()) {
                    boolean on = p.getAsBoolean();
                    row(title, on ? "ON" : "OFF", on ? CYAN : 0xffabb4c6, () -> {
                        if (key.equals("advancedScripting") && !on) {
                            confirm("Allow scripts to use operating system and Java APIs? Untrusted code can damage files or steal data.", () -> {
                                data.addProperty(key,true);
                                apply.run();
                            });
                        } else {
                            data.addProperty(key, !on);
                            apply.run();
                            refresh();
                        }
                    });
                } else if (CHOICES.containsKey(key)) {
                    row(title, p.getAsString(), () -> choices(title, CHOICES.get(key), v -> {
                        data.addProperty(key, v);
                        apply.run();
                    }));
                } else if (key.equals("outlineMethod")) {
                    row(title, p.getAsInt() == 0 ? "Minecraft" : "Mod", () -> {
                        data.addProperty(key, 1 - p.getAsInt()); apply.run(); refresh();
                    });
                } else if (p.isNumber() && key.toLowerCase(Locale.ROOT).endsWith("color")) {
                    int color = p.getAsInt();
                    row(title, hex(color), color, () -> page(title, () -> colors(data,key,apply)));
                } else if (key.equals("face")) {
                    row(title, p.getAsString(), () -> async(() -> get("fonts").getAsJsonArray(), fonts -> {
                        List<String> names = new ArrayList<>();
                        for (var f : fonts) names.add(str(f.getAsJsonObject(),"name"));
                        choices("Font", names, v -> { data.addProperty(key,v); apply.run(); });
                    }));
                } else if (key.equals("json")) {
                    row("Editor preferences", "Edit >", () -> editor("Editor preferences", p.getAsString(), true, v -> {
                        if (!v.isBlank()) JsonParser.parseString(v).getAsJsonObject();
                        data.addProperty(key,v); apply.run();
                    }, null));
                } else {
                    row(title, p.getAsString(), () -> edit(title, p.getAsString(), v -> {
                        if (key.equals("timeFormat")) java.time.format.DateTimeFormatter.ofPattern(v);
                        if (key.equals("dimension")) net.minecraft.resources.Identifier.parse(v);
                        if (key.equals("replaceBlockId") && !v.isBlank()) net.minecraft.resources.Identifier.parse(v);
                        data.add(key, p.isNumber() ? number(v, p.getAsString().matches("-?[0-9]+")) : new JsonPrimitive(v));
                        apply.run();
                    }));
                }
            }
        }
    }

    void choices(String title, List<String> names, Accept<String> apply) {
        page(title, () -> {
            for (String name : names) row(name, "Select", () -> { apply.apply(name); back(); });
        });
    }

    private static String hex(int c) { return String.format(Locale.ROOT, "#%08X", c); }

    private void colors(JsonObject data, String key, Action apply) {
        int current = data.get(key).getAsInt();
        Accept<Integer> set = color -> { data.addProperty(key,color); apply.run(); };
        row("Hex  ·  AARRGGBB", hex(current), current, () -> edit("Hex  ·  RRGGBB or AARRGGBB",hex(current), v -> {
            String clean = v.trim().replaceFirst("^#", "");
            require(clean.matches("(?i)[0-9a-f]{6}([0-9a-f]{2})?"), "Expected 6 or 8 hex digits");
            set.apply((int)Long.parseLong(clean.length() == 6 ? "FF" + clean : clean,16));
        }));
        for (int i = 0; i < 4; i++) {
            int shift = (3 - i) * 8;
            String name = List.of("Opacity", "Red", "Green", "Blue").get(i);
            String n = String.valueOf((current >>> shift) & 255);
            row(name, n, () -> edit(name + " (0-255)", n, v -> {
                int channel = Integer.parseInt(v);
                require(channel >= 0 && channel <= 255, "Expected 0 to 255");
                set.apply((current & ~(255 << shift)) | (channel << shift));
            }));
        }
        int[] palette = {0xffffff,0x20e5ef,0x408aff,0xb184ff,0xfc5265,0xffaf39,0xffee63,0x45ea95,0x151821};
        String[] names = {"White","Cyan","Blue","Purple","Red","Orange","Yellow","Green","Graphite"};
        for (int i = 0; i < palette.length; i++) {
            int c = (current & 0xff000000) | palette[i];
            row(names[i], hex(c), c, () -> {set.apply(c); back();});
        }
    }

    private void itemList(String key, JsonArray list, Action apply) {
        if (key.equals("autoSelectSlots")) {
            for (int i = 1; i <= 9; i++) {
                JsonPrimitive slot = new JsonPrimitive(i);
                row("Slot " + i, list.contains(slot) ? "ON" : "OFF", () -> {
                    if (!list.remove(slot)) list.add(slot);
                    apply.run(); refresh();
                });
            }
            return;
        }
        require(key.equals("items"), "Unknown list " + key);
        row("Add item", "+", () -> page("Add item", () -> {
            for (var item : Registries.ITEMS.getValues()) {
                if (item == null || item == Items.AIR) continue;
                String id = Registries.ITEMS.getKey(item).toString();
                if (!list.contains(new JsonPrimitive(id))) itemRow(item,item.getName().getString(),id, () -> {
                    list.add(id); apply.run(); back();
                });
            }
        }));
        for (int i = 0; i < list.size(); i++) {
            int index = i;
            row(list.get(i).getAsString(), "Remove", RED, () -> {list.remove(index); apply.run(); refresh();});
        }
    }

    @Override public void onFilesDrop(List<Path> files) {
        if (def != null && def.component().equals("Schematica") && files.size() == 1) {
            perform(() -> worlds.load(files.getFirst()));
        }
    }
}
