package gr.hellenic.client.controllers;

import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.configs.PerformanceConfig;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;

public final class FpsBoost {
    private FpsBoost() {}

    public enum Profile {
        QUALITY("Quality", 80, 48, 48, 25),
        BALANCED("Balanced", 64, 32, 32, 50),
        PERFORMANCE("Performance", 48, 24, 24, 65),
        POTATO("Potato PC", 32, 16, 16, 80);

        public final String label;
        public final int mobs, items, stands, reduction;
        Profile(String label, int mobs, int items, int stands, int reduction) {
            this.label = label;
            this.mobs = mobs;
            this.items = items;
            this.stands = stands;
            this.reduction = reduction;
        }
    }

    private static final Long2IntOpenHashMap piles = new Long2IntOpenHashMap();
    private static int particles;
    private static Profile current;

    public static boolean active() { return current != null; }

    public static void beginFrame() {
        if (!piles.isEmpty()) piles.clear();
        var config = ConfigStore.instance.getConfig();
        current = config != null && config.performanceConfig.boost && Minecraft.getInstance().level != null
                ? config.performanceConfig.profile : null;
    }

    // Only thin decorative effects. Keep crits, totems, wind charges and potion cues.
    public static boolean skipParticle(ParticleOptions options) {
        if (current == null) return false;
        var type = options.getType();
        if (type != ParticleTypes.SMOKE && type != ParticleTypes.LARGE_SMOKE &&
                type != ParticleTypes.POOF && type != ParticleTypes.CLOUD &&
                type != ParticleTypes.FLAME && type != ParticleTypes.ASH &&
                type != ParticleTypes.EXPLOSION && type != ParticleTypes.PORTAL) return false;
        particles += current.reduction;
        if (particles < 100) return false;
        particles -= 100;
        return true;
    }

    public static boolean hide(Entity entity, double x, double y, double z) {
        Profile p = current;
        if (p == null || !(entity instanceof Mob || entity instanceof ArmorStand || entity instanceof ItemEntity)) return false;
        if (entity.isCurrentlyGlowing() || entity.isVehicle() || entity.hasCustomName()) return false;
        double d = entity.distanceToSqr(x, y, z);
        if (entity instanceof ArmorStand) return d > p.stands * p.stands;
        if (entity instanceof Mob) return d > p.mobs * p.mobs;
        if (!(entity instanceof ItemEntity item)) return false;
        if (d > p.items * p.items) return true;
        if (d < 36 || item.getItem().has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)) return false;
        // Only group visible drops of the same type in the same block. Never touch the world.
        long key = ((long)Item.getId(item.getItem().getItem()) << 24)
                | ((entity.getBlockX() & 255L) << 16) | ((entity.getBlockY() & 255L) << 8)
                | (entity.getBlockZ() & 255L);
        if (!piles.containsKey(key)) piles.put(key, entity.getId());
        return piles.get(key) != entity.getId();
    }

    // Compare the same open menu in both phases. Never mix in time spent unfocused.
    private enum Phase { IDLE, BEFORE, SETTLE, AFTER }
    private static Phase phase = Phase.IDLE;
    private static long start;
    private static int frames;
    private static double baseline;
    public static String before = "--", after = "--", change = "--";
    public static String status = "Keep the camera still during the 8 second comparison.";
    public static boolean measuring() { return phase != Phase.IDLE; }

    private static PerformanceConfig settings() { return ConfigStore.instance.getConfig().performanceConfig; }

    public static void select(Profile profile) {
        if (measuring() || settings().profile == profile) return;
        settings().profile = profile;
        ConfigStore.instance.requestWrite();
        reset();
    }

    private static void reset() {
        before = after = change = "--";
        status = "Keep the camera still during the 8 second comparison.";
    }

    private static void enable(boolean value) {
        settings().boost = value;
        ConfigStore.instance.requestWrite();
    }

    public static void toggle() {
        if (measuring() || settings().boost) {
            phase = Phase.IDLE;
            enable(false);
            reset();
        } else {
            reset();
            if (Minecraft.getInstance().level == null) {
                enable(true);
                status = "Boost enabled. Join a world to compare FPS.";
                return;
            }
            phase = Phase.BEFORE;
            frames = 0;
            start = 0;
            status = "Measuring before...  3 seconds";
        }
    }

    public static void leave() {
        if (!measuring()) return;
        if (phase == Phase.BEFORE) enable(true);
        phase = Phase.IDLE;
        reset();
        status = "Boost enabled. Comparison interrupted. Switch off and on to retry.";
    }

    public static void sample(long now) {
        if (!measuring()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !mc.isWindowActive() || mc.getOverlay() != null) {
            leave();
            return;
        }
        if (start == 0) {
            start = now;
            return;
        }
        long elapsed = now - start;
        if (phase == Phase.SETTLE) {
            if (elapsed < 2_000_000_000L) return;
            phase = Phase.AFTER;
            status = "Measuring after...  3 seconds";
        } else {
            frames++;
            if (elapsed < 3_000_000_000L) return;
            double fps = frames * 1e9 / elapsed;
            if (phase == Phase.BEFORE) {
                baseline = fps;
                before = format(fps) + " FPS";
                enable(true);
                phase = Phase.SETTLE;
                status = "Boost enabled. Waiting for FPS to settle...";
            } else {
                after = format(fps) + " FPS";
                change = String.format(java.util.Locale.ROOT, "%+.1f%%", (fps / baseline - 1) * 100);
                phase = Phase.IDLE;
                status = "Last comparison in this menu. Scene changes and FPS caps affect results.";
            }
        }
        start = now;
        frames = 0;
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }
}
