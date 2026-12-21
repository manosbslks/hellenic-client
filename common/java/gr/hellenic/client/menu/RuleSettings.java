package gr.hellenic.client.menu;

import com.google.gson.*;
import gr.hellenic.client.common.Registries;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.Set;

import static gr.hellenic.client.menu.GameSettings.*;
import static gr.hellenic.client.menu.SettingsScreen.*;

final class RuleSettings {
    private final GameSettings ui;
    RuleSettings(GameSettings ui) { this.ui = ui; }

    void blocks() throws Throwable {
        JsonArray groups = ui.get("blocks").getAsJsonArray();
        ui.row("Add block", "+", () -> selectBlock(id -> ui.post("blocks-add",new JsonPrimitive(id))));
        ui.row("Rescan loaded chunks", "Rescan", () -> ui.post("rescan-chunks",obj()));
        for (var entry : groups) {
            var data = entry.getAsJsonObject();
            var ids = data.getAsJsonArray("blocks");
            if (ids.isEmpty()) continue;
            String name = ids.get(0).getAsString().replace("minecraft:","");
            if (ids.size() > 1) name += "  +" + (ids.size()-1);
            rule(name, data, true);
        }
    }

    private void selectBlock(Accept<String> add) {
        ui.page("Add block", () -> {
            Set<String> used = new HashSet<>();
            for (var group : ui.get("blocks").getAsJsonArray())
                for (var b : group.getAsJsonObject().getAsJsonArray("blocks")) used.add(b.getAsString());
            for (var block : Registries.BLOCKS.getValues()) {
                if (block == null || block == Blocks.AIR) continue;
                String id = Registries.BLOCKS.getKey(block).toString();
                if (!used.contains(id)) ui.itemRow(block,block.getName().getString(),id, () -> { add.apply(id); ui.back(); });
            }
        });
    }

    private void group(JsonArray ids, Action apply) {
        ui.row("Add block to group", "+", () -> selectBlock(id -> { ids.add(id); apply.run(); }));
        for (int i = 0; i < ids.size(); i++) {
            int index = i;
            ui.row(ids.get(i).getAsString(), ids.size() == 1 ? "Required" : "Remove",
                    ids.size() == 1 ? null : () -> {ids.remove(index); apply.run(); ui.refresh();});
        }
    }

    void entities() throws Throwable {
        var list = ui.get("entities").getAsJsonArray();
        ui.row("Add entity", "+", () -> selectEntity(clazz -> {
            require(!contains(list,"clazz",clazz), "Entity already configured");
            ui.post("entities",obj("clazz",clazz));
        }));
        for (var entry : list) {
            var data = entry.getAsJsonObject();
            rule(simple(str(data,"clazz")), data, false);
        }
    }

    private static String simple(String clazz) { return clazz.substring(clazz.lastIndexOf('.')+1); }

    private void selectEntity(Accept<String> add) {
        ui.page("Select entity", () -> {
            for (var entry : ui.get("entity-info").getAsJsonArray()) {
                var item = entry.getAsJsonObject();
                String clazz = str(item,"clazz");
                if (!clazz.isBlank()) ui.row(str(item,"simpleName"), str(item,"id"), () -> {
                    add.apply(clazz); ui.back();
                });
            }
        });
    }

    private void rule(String name, JsonObject data, boolean block) {
        boolean on = data.get("enabled").getAsBoolean();
        ui.row(name, on ? "ON  >" : "OFF  >", on ? CYAN : 0xffabb4c6, () -> ui.page(name, () -> {
            String id = block ? data.getAsJsonArray("blocks").get(0).getAsString() : str(data,"clazz");
            Action apply = block ? () -> ui.post("blocks",data) : () -> ui.api("entities").put(id,data.toString());
            if (block) {
                var ids = data.getAsJsonArray("blocks");
                ui.row("Block group",ids.size() == 1 ? "1 block  >" : ids.size()+" blocks  >", () -> ui.page("Block group", () -> group(ids,apply)));
            } else {
                for (String direction : new String[]{"up","down"}) {
                    ui.row("Move " + direction, "Priority", () -> {
                        ui.post("entities-move",obj("clazz",id,"direction",direction)); ui.back();
                    });
                }
            }
            ui.fields(data,apply,Set.of("blocks","clazz","code","script","tracerMaxDistance","outlineMaxDistance","glowMaxDistance"));
            ui.optional(data,"tracerMaxDistance",apply);
            ui.optional(data,"outlineMaxDistance",apply);
            if (!block) ui.optional(data,"glowMaxDistance",apply);
            new ScriptSettings(ui).esp(data,block);
            ui.row("Delete rule", "Remove", RED, () -> ui.confirm("Remove this rule and its settings?", () -> {
                ui.api(block ? "blocks" : "entities").delete(id);
                ui.back();
            }));
        }));
    }

    private static boolean contains(JsonArray list, String key, String name) {
        for (var item : list) if (name.equals(str(item.getAsJsonObject(),key))) return true;
        return false;
    }

    void priorities(JsonObject data, Action apply) {
        JsonArray list = data.getAsJsonArray("priorities");
        JsonArray custom = data.getAsJsonArray("customEntries");
        ui.page("Attack priorities", () -> {
            ui.row("Add priority", "+", () -> ui.page("Add priority", () -> {
                for (var item : ui.get("kill-aura-info").getAsJsonArray()) {
                    String name = str(item.getAsJsonObject(),"name");
                    if (!contains(list,"name",name)) ui.row(name,"Add", () -> {
                        list.add(item); apply.run(); ui.back();
                    });
                }
            }));
            ui.row("New custom priority", "Entity  >", () -> selectEntity(clazz -> {
                String name = simple(clazz);
                require(!contains(ui.get("kill-aura-info").getAsJsonArray(),"name",name), "Priority already exists");
                JsonObject item = obj("name",name,"className",clazz,"description",clazz,"enabled",true);
                custom.add(item); list.add(item.deepCopy()); apply.run();
            }));
            for (int i = 0; i < list.size(); i++) {
                int index = i;
                var entry = list.get(i).getAsJsonObject();
                String name = str(entry,"name");
                ui.row((i+1) + "  " + name, str(entry,"enabled"), () -> ui.page(name, () -> {
                    ui.info(str(entry,"description"));
                    ui.fields(entry, apply, Set.of("name","description","className"));
                    for (int delta : new int[]{-1,1}) {
                        int other = index + delta;
                        if (other >= 0 && other < list.size()) ui.row(delta < 0 ? "Move up" : "Move down", "Move", () -> {
                            list.set(index,list.set(other,entry)); apply.run(); ui.back();
                        });
                    }
                    ui.row("Remove priority","Remove",RED, () -> {list.remove(index); apply.run(); ui.back();});
                }));
            }
            for (var item : custom) {
                String name = str(item.getAsJsonObject(),"name");
                if (!contains(list,"name",name)) ui.row("Delete custom priority",name,RED, () ->
                        ui.confirm("Delete " + name + "?", () -> {custom.remove(item); apply.run();}));
            }
        });
    }
}
