package gr.hellenic.client.menu;

import com.google.gson.*;
import com.mojang.blaze3d.platform.InputConstants;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.controllers.KeyBindingsController;
import gr.hellenic.client.controllers.ScriptsController;
import gr.hellenic.client.scripting.ScriptType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static gr.hellenic.client.menu.GameSettings.*;
import static gr.hellenic.client.menu.SettingsScreen.*;

final class ScriptSettings {
    private final GameSettings ui;
    ScriptSettings(GameSettings ui) { this.ui = ui; }

    void module(String id, JsonObject data) {
        switch (id) {
            case "EventsScripting" -> code(data, "events-scripting-code", "EVENTS");
            case "BlockAutomation" -> code(data, "block-automation-code", "BLOCK_AUTOMATION");
            case "VillagerRoller" -> code(data, "villager-roller-code", "VILLAGER_ROLLER");
            case "StatusOverlay" -> code(data, "status-overlay-code", "OVERLAY");
            case "KillAura" -> code(data, "kill-aura-code", "KILL_AURA");
            case "HitboxSize" -> code(data, "hitbox-size-code", "HITBOX_SIZE");
        }
    }

    private void code(JsonObject data, String route, String type) {
        script(data, type, v -> check(ui.post(route, new JsonPrimitive(v))));
    }

    void esp(JsonObject data, boolean block) {
        script(data, block ? "BLOCK_ESP" : "ENTITY_ESP", v -> {
            var request = block ? obj("block",data.getAsJsonArray("blocks").get(0),"code",v)
                                : obj("clazz",data.get("clazz"),"code",v);
            check(ui.post(block ? "block-esp-code" : "entity-esp-code", request));
        });
    }

    private void script(JsonObject data, String type, Accept<String> save) {
        String title = label(type.toLowerCase(java.util.Locale.ROOT)) + " script";
        ui.row(title, "Edit code  >", () -> ui.editor(title, str(data,"code"), true, v -> {
            save.apply(v);
            data.addProperty("code", v);
        }, () -> reference(type)));
    }

    private static void check(JsonElement response) {
        if (!response.isJsonArray()) return;
        var errors = response.getAsJsonArray();
        if (errors.isEmpty()) return;
        var first = errors.get(0);
        String msg = first.isJsonObject() ? str(first.getAsJsonObject(),"message") : "";
        throw new IllegalArgumentException(msg.isBlank() ? first.toString() : msg);
    }

    void example(String id) throws Throwable {
        boolean overlay = id.equals("Tps");
        String route = overlay ? "status-overlay" : "events-scripting";
        String title = overlay ? "Status Overlay" : "Events Scripting";
        JsonObject data = ui.get(route).getAsJsonObject();
        String sample = switch (id) {
            case "Tps" -> "overlay.add(\"TPS: \" + tps.get().toStandardString(1));";
            case "Zoom" -> "events.onHandleKeys(() => {\n    if (input.isKeyDown(\"C\")) zoom.start(10, 0.2);\n    else zoom.stop();\n});";
            default -> "events.onTickEnd(() => {\n    if (player.getHealth() < 10) player.disconnect(\"\", \"Low HP\");\n});";
        };
        ui.info("Uses the shared " + title + " script. Review the example before saving.");
        ui.row("Append example to draft", "Preview  >", () -> ui.editor(title,
                (str(data,"code") + "\n" + sample).strip(), true,
                v -> check(ui.post(route+"-code",new JsonPrimitive(v))),
                () -> reference(overlay ? "OVERLAY" : "EVENTS")));
        module(overlay ? "StatusOverlay" : "EventsScripting",data);
        ui.fields(data, () -> ui.post(route,data), java.util.Set.of("code","font"));
    }

    void bindings(String id) throws Throwable {
        if (id.equals("Zoom")) { example(id); return; }
        String example = switch (id) {
            case "Blink" -> "if (blink.isEnabled()) { blink.apply(); } else { blink.enable(); }";
            case "FakeLag" -> "fakeLag.toggle();";
            case "TeleportHack" -> "teleport.toCrosshair(20, 5);";
            default -> "";
        };
        ui.row("New key binding", "+", () -> ui.edit("Script name", example.isEmpty() ? "" : id, name -> {
            validateName(name);
            ui.editor(name, example, true, code -> {
                update(null,name,code);
                ui.page(name, () -> binding(name));
            }, () -> reference("KEYBINDING"));
        }));
        for (var item : ui.get("keybinding-scripts").getAsJsonArray()) {
            var entry = item.getAsJsonObject();
            String name = str(entry,"name");
            int slot = entry.get("key").getAsInt();
            ui.row(name, keyLabel(slot), () -> ui.page(name, () -> binding(name)));
        }
    }

    private static void validateName(String name) {
        require(!name.isBlank() && name.equals(name.strip()), "Enter a name without leading or trailing spaces");
        require(!ScriptsController.instance.exists(name), "Name already in use");
    }

    private String keyLabel(int i) {
        return i < 0 ? "Unassigned" : (i+1) + "  /  " + KeyBindingsController.instance.keys[i].getTranslatedKeyMessage().getString();
    }

    private void update(String old, String name, String code) throws Throwable {
        require(!code.isBlank(), "Enter a script");
        var result = ScriptsController.instance.compileKeys(code);
        if (result.getProgram() == null) {
            check(ConfigStore.instance.gson.toJsonTree(result.getDiagnostics()));
            throw new IllegalArgumentException("Invalid script");
        }
        var body = obj("name", name, "code", code);
        check(old == null ? ui.post("keybinding-scripts", body) :
                JsonParser.parseString(ui.api("keybinding-scripts").put(old, body.toString())));
    }

    private void assign(String name, int slot) throws Throwable {
        ui.api("keybinding-scripts-assign").put(name, Integer.toString(slot));
    }

    private void binding(String name) throws Throwable {
        var entry = JsonParser.parseString(ui.api("keybinding-scripts").get(name)).getAsJsonObject();
        String code = str(entry,"code");
        String[] slots = ConfigStore.instance.getConfig().keyBindingsConfig.bindings;
        int index = Arrays.asList(slots).indexOf(name);
        ui.row("Record key or mouse button", keyLabel(index), () -> ui.recordKey(key -> {
            if (key.equals(InputConstants.UNKNOWN)) { assign(name,-1); return; }
            int target = index;
            KeyMapping[] keys = KeyBindingsController.instance.keys;
            for (int i = 0; i < slots.length; i++) {
                if (i != index && keys[i].saveString().equals(key.getName())) {
                    require(slots[i] == null, "Key used by " + slots[i]);
                    target = i;
                }
            }
            if (target < 0) target = Arrays.asList(slots).indexOf(null);
            require(target >= 0, "No free slots");
            for (KeyMapping existing : Minecraft.getInstance().options.keyMappings) {
                if (existing != keys[target] && existing.saveString().equals(key.getName()))
                    throw new IllegalArgumentException("Key used by " + existing.getName());
            }
            assign(name, target);
            keys[target].setKey(key);
            KeyMapping.resetMapping();
            Minecraft.getInstance().options.save();
        }));
        ui.row("Choose existing slot", "Select  >", () -> ui.page("Key slots", () -> {
            for (int i = 0; i < slots.length; i++) {
                int slot = i;
                ui.row(keyLabel(i), slots[i] == null ? "Free" : slots[i], slots[i] != null ? null :
                        () -> { assign(name,slot); ui.back(); });
            }
        }));
        if (index >= 0) ui.row("Unassign", "Clear", () -> {assign(name,-1); ui.refresh();});
        ui.row("Script", "Edit code  >", () -> ui.editor(name, code, true,
                v -> update(name,name,v), () -> reference("KEYBINDING")));
        ui.row("Rename", name, () -> ui.edit("Rename script", name, v -> {
            if (v.equals(name)) return;
            validateName(v);
            update(name,v,code);
            ui.home();
        }));
        ui.row("Remove script", "Delete", RED, () -> ui.confirm("Remove " + name + "?", () -> {
            ui.api("keybinding-scripts").delete(name);
            ui.back();
        }));
    }

    private void reference(String type) throws Throwable {
        for (var text : JsonParser.parseString(ui.api("scripts-doc").get(type)).getAsJsonArray()) {
            ui.info(text.getAsString().replaceAll("<[^>]+>","").replace("&nbsp;"," ")
                    .replace("&lt;","<").replace("&gt;",">").replace("&amp;","&"));
        }
    }

    void guide(String id) throws Throwable {
        if (id.equals("LLM-API")) {
            ui.row("API definitions", "View  >", () -> ui.async(
                    () -> String.join("\n", new gr.hellenic.client.webui.ApiGenHandler().generateLines()),
                    text -> ui.page("API definitions", () -> {
                        ui.row("Copy all","Copy", () -> Minecraft.getInstance().keyboardHandler.setClipboard(text));
                        ui.info(text);
                    })));
        }
        if (id.equals("LLM-Guide")) {
            try (var stream = getClass().getResourceAsStream("/llm/hellenicclient-llm-guide.md")) {
                require(stream != null,"Missing guide");
                String text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                ui.row("Copy guide", "Copy", () -> Minecraft.getInstance().keyboardHandler.setClipboard(text));
                ui.info(text);
            }
        } else {
            for (var type : ScriptType.values()) ui.row(type.name(), "API  >", () ->
                    ui.page(type.name(), () -> reference(type.name())));
        }
    }

    void debug() throws Throwable {
        ui.row("Debug messages", "Refresh", ui::refresh);
        var entries = JsonParser.parseString(ui.api("debugging").get("0")).getAsJsonObject().getAsJsonArray("entries");
        for (var e : entries) ui.info(str(e.getAsJsonObject(),"time") + "  " + str(e.getAsJsonObject(),"message"));
    }
}
