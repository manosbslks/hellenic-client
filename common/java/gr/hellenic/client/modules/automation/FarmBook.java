package gr.hellenic.client.modules.automation;

import gr.hellenic.client.configs.Config;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.configs.SavedFarm;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class FarmBook {
    private final Minecraft mc = Minecraft.getInstance();
    private Config profile;
    private String world;
    private String active;

    boolean bind() {
        Config next = ConfigStore.instance.getConfig();
        if (next == profile && world != null) return false;
        profile = next;
        active = null;
        world = null;
        if (mc.level == null) return true;
        String id;
        var local = mc.getSingleplayerServer();
        var remote = mc.getCurrentServer();
        if (local != null) {
            id = "save:" + local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        } else if (remote != null && !remote.ip.isBlank()) {
            id = "server:" + remote.ip.strip().toLowerCase(Locale.ROOT);
        } else {
            return false;
        }
        world = UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)) + "/" + mc.level.dimension().identifier();
        return true;
    }

    void leave() {
        active = world = null;
        profile = null;
    }

    void detach() { active = null; }
    String active() { return active; }

    List<String> names() {
        if (world == null) return List.of();
        return profile.savedFarms.stream().filter(f -> f != null && world.equals(f.world()) && f.name() != null)
                .map(SavedFarm::name).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private int index(String name) {
        if (world == null) throw new IllegalStateException("Join a world first.");
        for (int i = 0; i < profile.savedFarms.size(); i++) {
            SavedFarm farm = profile.savedFarms.get(i);
            if (farm != null && world.equals(farm.world()) && name.equalsIgnoreCase(farm.name())) return i;
        }
        return -1;
    }

    SavedFarm select(String name) {
        int i = index(name);
        if (i < 0) throw new IllegalArgumentException("Farm not found in this world.");
        SavedFarm saved = profile.savedFarms.get(i);
        active = saved.name();
        return saved;
    }

    void create(String input) {
        String name = input.strip();
        if (name.isBlank() || name.length() > 40) throw new IllegalArgumentException("Enter a name of 1 to 40 characters.");
        if (index(name) >= 0) throw new IllegalArgumentException("This farm name is already in use.");
        active = name;
    }

    void delete(String name) {
        int i = index(name);
        if (i < 0) return;
        profile.savedFarms.remove(i);
        if (name.equalsIgnoreCase(active)) detach();
        ConfigStore.instance.requestWrite();
    }

    void save(long a, long b, SavedFarm.Chest chest, Long resume, long sector, Long waypoint) {
        if (active == null || profile != ConfigStore.instance.getConfig()) return;
        var options = profile.autoCropConfig;
        SavedFarm farm = new SavedFarm(world, active, a, b, chest, options.serverAutoPickup,
                options.smoothCamera, resume, sector, waypoint);
        int i = index(active);
        if (i < 0) profile.savedFarms.add(farm);
        else if (!profile.savedFarms.get(i).equals(farm)) profile.savedFarms.set(i, farm);
        else return;
        ConfigStore.instance.requestWrite();
    }
}
