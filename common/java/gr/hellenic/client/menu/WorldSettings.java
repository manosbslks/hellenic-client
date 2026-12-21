package gr.hellenic.client.menu;

import com.google.gson.*;
import gr.hellenic.client.common.Registries;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.modules.utilities.Profiles;
import gr.hellenic.client.modules.visuals.HellenicCape;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.*;
import java.util.*;

import static gr.hellenic.client.menu.GameSettings.*;
import static gr.hellenic.client.menu.SettingsScreen.*;

final class WorldSettings {
    private final GameSettings ui;
    private final Minecraft mc = Minecraft.getInstance();
    WorldSettings(GameSettings ui) { this.ui = ui; }

    void actions(String id, JsonObject data, Action apply) {
        switch (id) {
            case "HellenicCape" -> ui.row("Cape", str(data,"cape"), () -> ui.page("Capes", () -> {
                for (var c : HellenicCape.CAPES) ui.row(c.name(), c.note(), () -> {
                    data.addProperty("cape",c.id()); apply.run(); ui.back();
                });
            }));
            case "WorldMarkers" -> ui.row("Markers", "Manage  >", () ->
                    ui.page("World markers", () -> markers(data.getAsJsonArray("entries"), apply)));
            case "ExplorationMiniMap" -> {
                String route = "exploration-mini-map-markers";
                ui.row("Mark current position", "+", () -> ui.post(route,obj()));
                ui.row("Import markers", "Paste JSON", () -> ui.editor("Points  [ { \"x\": 1, \"z\": 2 } ]", "[]", true, v -> {
                    var points = JsonParser.parseString(v).getAsJsonArray();
                    for (var item : points) for (String key : List.of("x","z"))
                        require(Double.isFinite(item.getAsJsonObject().get(key).getAsDouble()),"Invalid point");
                    ui.api(route).put("import",points.toString());
                },null));
                ui.row("Clear markers","Clear",RED, () -> ui.confirm("Remove all minimap markers?", () -> ui.api(route).delete("all")));
            }
            case "VillagerRoller" -> {
                for (String cmd : List.of("start","stop")) ui.row(label(cmd) + " roller", "Run", () ->
                        ui.post("villager-roller-status",obj(cmd,true)));
            }
            case "FakeWeather" -> {
                ui.row("Set local time", "Ticks", () -> ui.edit("Time in ticks", "6000", v ->
                        ui.post("fake-weather-set-time",obj("value",Integer.parseInt(v)))));
                ui.row("Set rain strength", "0 - 1", () -> ui.edit("Rain strength", "0", v -> {
                    double n = number(v,false).getAsDouble();
                    require(n >= 0 && n <= 1, "Enter a value between 0 and 1");
                    ui.post("fake-weather-set-rain",obj("value",n));
                }));
            }
            case "FreeCam" -> ui.row("Camera path","Manage  >", () -> ui.page("Camera path", () -> {
                String route = "free-cam-path";
                ui.row("Add camera point", "+", () -> ui.edit("Time in seconds","1", v -> {
                    var time = number(v,false);
                    require(time.getAsDouble() >= 0,"Time must be positive");
                    ui.post(route,time);
                }));
                ui.row("Clear path", "Clear",RED, () -> ui.confirm("Clear camera path?", () -> ui.api(route).delete("all")));
                for (var e : ui.get(route).getAsJsonArray()) ui.info(e.toString());
            }));
            case "Schematica" -> {
                ui.info("Drop a schematic file here to preview and place it.");
                ui.row("Loaded schematics","Manage  >", () -> ui.async(
                        () -> ui.get("schematica-summary").getAsJsonArray(),
                        list -> ui.page("Loaded schematics", () -> schemas(list))));
                ui.row("Export selected region","Save  >", () -> export(data.getAsJsonObject("create")));
            }
        }
    }

    private void markers(JsonArray entries, Action apply) {
        ui.row("Add at current position", "+", () -> ui.edit("Marker name", "", name -> {
            require(!name.isBlank(),"Enter a marker name");
            var p = mc.player.blockPosition();
            entries.add(obj("name", name,"x",p.getX(),"y",p.getY(),"z",p.getZ(),"enabled",true,
                    "color",0xff33e6ee,"dimension",mc.level.dimension().identifier().toString(),"minDistance",0.0));
            apply.run();
        }));
        for (int i = 0; i < entries.size(); i++) {
            int index = i;
            var marker = entries.get(i).getAsJsonObject();
            String name = str(marker,"name");
            ui.row(name, str(marker,"dimension"), () -> ui.page(name, () -> {
                ui.fields(marker,apply,Set.of());
                ui.row("Delete marker","Delete",RED, () -> ui.confirm("Remove this marker?", () -> {
                    entries.remove(index); apply.run(); ui.back();
                }));
            }));
        }
    }

    void profiles() {
        var p = Profiles.instance;
        var current = p.getCurrent();
        var names = new ArrayList<>(p.list());
        names.addFirst("");
        ui.row("Active profile",current.isBlank() ? "Default" : current,null);
        for (boolean copy : new boolean[]{false,true}) {
            ui.row(copy ? "Duplicate current profile" : "Create empty profile", "+", () ->
                    ui.edit("Profile name","", name -> {
                        require(!name.isBlank() && name.equals(name.strip()) && p.isValidProfileName(name) &&
                                !name.equals(".") && !name.endsWith(".") && !name.equalsIgnoreCase("Default"), "Invalid profile name");
                        require(names.stream().noneMatch(s -> s.equalsIgnoreCase(name)),"Profile exists");
                        if (copy) p.createCopy(name); else p.createNew(name);
                    }));
        }
        for (String name : names) {
            if (name.equals(current)) continue;
            ui.row(name.isEmpty() ? "Default" : name,"Switch", () -> {p.change(name); ui.refresh();});
        }
        if (!current.isEmpty()) ui.row("Delete current profile","Delete",RED, () ->
                ui.confirm("Permanently remove " + current + " and return to Default?", () -> p.delete(current)));
    }

    void reset() {
        if (Profiles.instance.isInResetState()) {ui.info("Restart Minecraft to finish the reset."); return;}
        ui.info("This permanently removes all Hellenic profiles and settings. Restart Minecraft after resetting.");
        ui.row("Delete all profiles and settings", "Reset", RED, () -> ui.edit("Type RESET to delete all profiles", "", v -> {
            require(v.equals("RESET"),"Type RESET to confirm");
            var errors = Profiles.instance.reset();
            require(errors.length == 0,String.join(" ",errors));
        }));
    }

    void download() throws Throwable {
        if (ui.get("world-download").getAsJsonObject().get("active").getAsBoolean()) {
            ui.row("Stop world download","Stop", () -> {ui.post("world-download",new JsonPrimitive("stop")); ui.refresh();});
            return;
        }
        ui.info("Select a local world to store incoming chunks. Back up the destination first.");
        var saves = mc.gameDirectory.toPath().resolve("saves");
        if (!Files.isDirectory(saves)) return;
        try (var dirs = Files.list(saves)) {
            for (var dir : dirs.sorted().toList()) {
                if (!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS) ||
                        !Files.isRegularFile(dir.resolve("level.dat"),LinkOption.NOFOLLOW_LINKS)) continue;
                String name = dir.getFileName().toString();
                ui.row(name,"Select", () -> {
                    require(!mc.hasSingleplayerServer(),"Choose a destination while connected to a remote world");
                    ui.confirm("Start saving chunks to " + name + "? This can overwrite existing chunks.",
                            () -> ui.post("world-download",new JsonPrimitive("start:" + name)));
                });
            }
        }
    }

    private void schemas(JsonArray list) {
        String route = "schematica-summary";
        if (list.isEmpty()) ui.info("No loaded schematics.");
        else ui.row("Unload all", "Clear", RED, () -> ui.confirm("Unload all schematics?", () -> {
            ui.api(route).delete("all"); list.asList().clear();
        }));
        for (int i = 0; i < list.size(); i++) {
            int index = i;
            var item = list.get(i).getAsJsonObject();
            String name = str(item,"name");
            ui.row(name, str(item,"x") + ", " + str(item,"y") + ", " + str(item,"z"), () -> ui.page(name, () -> {
                ui.fields(item, () -> ui.post(route,obj("action","move","index",index,
                        "x",item.get("x"),"y",item.get("y"),"z",item.get("z"))),Set.of("name"));
                ui.row("Rescan", "Run", () -> ui.post(route,obj("action","rescan","index",index)));
                ui.row("Unload", "Remove", RED, () -> ui.confirm("Unload " + name + "?", () -> {
                    ui.api(route).delete(Integer.toString(index)); list.remove(index); ui.back();
                }));
            }));
        }
    }

    private void export(JsonObject region) {
        ui.page("Export region", () -> {
            for (String format : List.of("schem-v1","litematic")) ui.row("Export " + format, "Save", () -> {
                var request = region.deepCopy();
                request.addProperty("format",format);
                ui.async(() -> {
                    var result = ui.post("schematica-download",request).getAsJsonObject();
                    var dir = Files.createDirectories(mc.gameDirectory.toPath().resolve("schematics"));
                    var path = dir.resolve("region-" + System.currentTimeMillis() + (format.equals("litematic") ? ".litematic" : ".schem"));
                    return Files.write(path,Base64.getDecoder().decode(str(result,"data")),StandardOpenOption.CREATE_NEW);
                }, path -> ui.page("Saved", () -> ui.info(path.toString())));
            });
            ui.info("Region coordinates are set under Create.");
        });
    }

    void load(Path path) {
        String name = path.getFileName().toString();
        ui.async(() -> {
            require(Files.isRegularFile(path) && Files.size(path) <= 64L * 1024 * 1024, "Expected a schematic up to 64 MiB");
            var request = obj("name",name,"file",Base64.getEncoder().encodeToString(Files.readAllBytes(path)));
            request.add("preview",ui.post("schematica-upload",request));
            return request;
        }, request -> {
            var preview = request.remove("preview").getAsJsonObject();
            var pos = mc.player.blockPosition();
            var transforms = new JsonArray();
            var placing = obj("x",pos.getX(),"y",pos.getY(),"z",pos.getZ(),"transforms",transforms);
            request.add("placing",placing);
            var replacements = new JsonArray();
            request.add("palette",replacements);
            ui.page(name, () -> {
                ui.info(str(preview,"width") + " x " + str(preview,"height") + " x " + str(preview,"length"));
                ui.fields(placing, () -> {}, Set.of("transforms"));
                ui.row("Add transform", "+", () -> {
                    var choices = new ArrayList<String>();
                    for (String axis : List.of("X","Y","Z")) {
                        choices.add("Flip " + axis);
                        for (String turn : List.of("-90","+90","180")) choices.add("Rotate " + axis + " " + turn + "deg");
                    }
                    ui.choices("Transform",choices,transforms::add);
                });
                for (int i = 0; i < transforms.size(); i++) {
                    int index = i;
                    ui.row(transforms.get(i).getAsString(),"Remove", () -> {transforms.remove(index);ui.refresh();});
                }
                ui.row("Palette",replacements.size()+" changed", () -> ui.page("Palette", () ->
                        palette(preview.getAsJsonArray("palette"),replacements)));
                ui.row("Place schematic","Place", () -> ui.async(() -> ui.post("schematica-place",request), result -> ui.home()));
            });
        });
    }

    private void palette(JsonArray palette, JsonArray replacements) {
        for (int i = 1; i < palette.size(); i++) {
            int id = i;
            var item = palette.get(i).getAsJsonObject();
            var change = replacements.asList().stream().filter(e -> e.getAsJsonObject().get("id").getAsInt() == id).findFirst();
            ui.row(str(item,"raw"),change.isPresent() ? "Reset" : "Replace", () -> {
                if (change.isPresent()) {replacements.remove(change.get());ui.refresh();return;}
                ui.page("Block state", () -> {
                    for (var b : Registries.BLOCKS.getValues()) {
                        String block = Registries.BLOCKS.getKey(b).toString();
                        ui.row(b.getName().getString(),block, () -> ui.page(block, () -> {
                            for (BlockState state : b.getStateDefinition().getPossibleStates()) {
                                ui.row(state.toString(),"Use", () -> {
                                    replacements.add(obj("id",id,"state",ConfigStore.instance.gson.toJsonTree(state,BlockState.class)));
                                    ui.back(); ui.back();
                                });
                            }
                        }));
                    }
                });
            });
        }
    }
}
