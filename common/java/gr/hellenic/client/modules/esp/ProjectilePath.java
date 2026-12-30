package gr.hellenic.client.modules.esp;

import com.google.common.collect.Lists;
import gr.hellenic.client.common.Events;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.configs.ProjectilePathConfig;
import gr.hellenic.client.mixins.common.accessors.CrossbowItemAccessor;
import gr.hellenic.client.modules.utilities.RenderUtilities;
import gr.hellenic.client.render.LineRenderer;
import gr.hellenic.client.common.events.RenderWorldLastEvent;
import gr.hellenic.client.utils.ServerBehavior;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.List;

public class ProjectilePath {

    public static final ProjectilePath instance = new ProjectilePath();

    private final Minecraft mc = Minecraft.getInstance();
    private final List<ThrowableItemEntry> entries = Lists.newArrayList(
            new EnderPearlEntry(),
            new SnowballEntry(),
            new EggEntry(),
            new PotionEntry(),
            new ExpBottleEntry(),
            new BowItemEntry(),
            new CrossbowItemEntry(),
            new TridentItemEntry());
    private final Map<Integer, ArrayDeque<TraceRecord>> traces = new HashMap<>();

    // TODO: highlight block?

    private ProjectilePath() {
        Events.AfterRenderWorld.add(this::render);
        Events.LevelUnload.add(traces::clear);
    }

    private void render(RenderWorldLastEvent event) {
        if (mc.level == null) {
            return;
        }

        if (!EspGlobal.enabled) {
            return;
        }

        ProjectilePathConfig config = getConfig();
        if (config.showTraces) {
            long time = System.nanoTime();
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity instanceof Projectile) {
                    var list = traces.computeIfAbsent(entity.getId(), id -> new ArrayDeque<>());
                    Vec3 position = entity.getPosition(event.getTickDelta());
                    if (list.size() == 0) {
                        list.addFirst(new TraceRecord(position, time));
                    } else {
                        TraceRecord first = list.getFirst();
                        if (first.position.distanceToSqr(position) > 0.01) {
                            list.addFirst(new TraceRecord(position, time));
                        } else {
                            first.position = position;
                            first.time = time;
                        }
                    }
                }
            }

            Iterator<Map.Entry<Integer, ArrayDeque<TraceRecord>>> iterator = traces.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<Integer, ArrayDeque<TraceRecord>> entry = iterator.next();
                ArrayDeque<TraceRecord> list = entry.getValue();
                while (list.size() > 0 && list.getLast().time + config.tracesDuration * 1000000000L < time) {
                    list.removeLast();
                }
                if (list.size() == 0) {
                    iterator.remove();
                }
            }

            // rendering

            LineRenderer renderer = RenderUtilities.instance.getLineRenderer();
            renderer.begin(event, true);

            for (var list : traces.values()) {
                if (list.size() < 2) {
                    continue;
                }

                var points = list.iterator();
                TraceRecord r1 = points.next();
                while (points.hasNext()) {
                    TraceRecord r2 = points.next();
                    long remain1 = r1.time + config.tracesDuration * 1000000000L - time;
                    float alpha1 = Math.min(1f, remain1 / 1e9f / config.fadeDuration);
                    long remain2 = r2.time + config.tracesDuration * 1000000000L - time;
                    float alpha2 = Math.min(1f, remain2 / 1e9f / config.fadeDuration);
                    renderer.line(
                            r1.position.x, r1.position.y, r1.position.z,
                            0.5f, 1f, 0.5f, alpha1,
                            r2.position.x, r2.position.y, r2.position.z,
                            0.5f, 1f, 0.5f, alpha2);
                    r1 = r2;
                }
            }

            renderer.end();
        } else if (!traces.isEmpty()) {
            traces.clear();
        }

        ThrowableItemEntry entry = null;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).shouldDraw()) {
                entry = entries.get(i);
                break;
            }
        }

        if (entry == null) {
            return;
        }

        if (mc.player == null) {
            return;
        }

        Vec3 playerPos = event.getPlayerPos();
        float partialTick = event.getTickDelta();

        double x = playerPos.x;
        double y = playerPos.y + mc.player.getEyeHeight();
        double z = playerPos.z;
        Vec3 from = new Vec3(x, y, z);
        float xRot = mc.player.getViewXRot(partialTick);
        float yRot = mc.player.getViewYRot(partialTick);

        double shiftX = -Mth.sin((yRot + 90) * ((float)Math.PI / 180F));
        double shiftY = -0.5;
        double shiftZ = Mth.cos((yRot + 90) * ((float)Math.PI / 180F));
        Vec3 shift = new Vec3(shiftX, shiftY, shiftZ);

        float speedX = -Mth.sin(yRot * ((float)Math.PI / 180F)) * Mth.cos(xRot * ((float)Math.PI / 180F));
        float speedY = -Mth.sin((xRot + entry.getXRotDelta()) * ((float)Math.PI / 180F));
        float speedZ = Mth.cos(yRot * ((float)Math.PI / 180F)) * Mth.cos(xRot * ((float)Math.PI / 180F));
        Vec3 movement = new Vec3(speedX, speedY, speedZ)
                .normalize()
                .scale(entry.getSpeed())
                .add(ServerBehavior.predictPlayerKnownMovement());

        LineRenderer renderer = RenderUtilities.instance.getLineRenderer();
        renderer.begin(event, true);
        drawPath(entry, from, movement, shift, renderer);
        renderer.end();
    }

    private ProjectilePathConfig getConfig() {
        return ConfigStore.instance.getConfig().projectilePathConfig;
    }

    // Emit the same 100 samples without allocating a list and intermediate vectors per frame.
    private void drawPath(ThrowableItemEntry entry, Vec3 from, Vec3 speed, Vec3 shift, LineRenderer renderer) {
        double x = from.x, y = from.y, z = from.z;
        double vx = speed.x, vy = speed.y, vz = speed.z;
        double drag = entry.getResistance(), gravity = entry.getGravity();
        double px = 0, py = 0, pz = 0;
        for (int i = 0; i < 100; i++) {
            double k = getShiftFactor(i);
            double nx = x + shift.x * k, ny = y + shift.y * k, nz = z + shift.z * k;
            if (i > 0) renderer.line(px, py, pz, nx, ny, nz, 1f, 1f, 1f, 1f);
            px = nx;
            py = ny;
            pz = nz;
            x += vx;
            y += vy;
            z += vz;
            vx *= drag;
            vy = vy * drag - gravity;
            vz *= drag;
        }
    }

    private double getShiftFactor(int step) {
        return 1d / (4 + 1d * step * step / 20);
    }

    private ItemStack getItemStackInHand() {
        LocalPlayer player = mc.player;
        if (player == null) {
            return null;
        }

        return player.getItemInHand(InteractionHand.MAIN_HAND);
    }

    private static abstract class ThrowableItemEntry {
        public abstract boolean shouldDraw();
        public abstract float getXRotDelta();
        public abstract float getSpeed();
        public abstract float getGravity();
        public float getResistance() {
            return 0.99F;
        }
        public abstract float getDeviation();
    }

    private abstract class SimpleThrowableItemEntry extends ThrowableItemEntry {

        private final Item item;
        private final float xRotDelta;
        private final float speed;
        private final float deviation;

        public SimpleThrowableItemEntry(Item item, float xRotDelta, float speed, float deviation) {
            this.item = item;
            this.xRotDelta = xRotDelta;
            this.speed = speed;
            this.deviation = deviation;
        }

        @Override
        public boolean shouldDraw() {
            ItemStack itemStack = getItemStackInHand();
            if (itemStack == null) {
                return false;
            }

            return itemStack.getItem() == item;
        }

        @Override
        public float getXRotDelta() {
            return xRotDelta;
        }

        @Override
        public float getSpeed() {
            return speed;
        }

        @Override
        public float getGravity() {
            return 0.03F;
        }

        @Override
        public float getDeviation() {
            return deviation;
        }
    }

    private class EnderPearlEntry extends SimpleThrowableItemEntry {

        public EnderPearlEntry() {
            super(Items.ENDER_PEARL, 0, 1.5f, 1);
        }

        @Override
        public boolean shouldDraw() {
            return getConfig().enderPearls && super.shouldDraw();
        }
    }

    private class SnowballEntry extends SimpleThrowableItemEntry {

        public SnowballEntry() {
            super(Items.SNOWBALL, 0, 1.5f, 1);
        }

        @Override
        public boolean shouldDraw() {
            return getConfig().snowballs && super.shouldDraw();
        }
    }

    private class EggEntry extends SimpleThrowableItemEntry {

        public EggEntry() {
            super(Items.EGG, 0, 1.5f, 1);
        }

        @Override
        public boolean shouldDraw() {
            return getConfig().eggs && super.shouldDraw();
        }
    }

    private class PotionEntry extends SimpleThrowableItemEntry {
        public PotionEntry() {
            super(Items.SPLASH_POTION, -20, 0.5f, 1);
        }

        @Override
        public boolean shouldDraw() {
            return getConfig().potions && super.shouldDraw();
        }

        @Override
        public float getGravity() {
            return 0.05F;
        }
    }

    private class ExpBottleEntry extends SimpleThrowableItemEntry {
        public ExpBottleEntry() {
            super(Items.EXPERIENCE_BOTTLE, -20, 0.7f, 1);
        }

        @Override
        public boolean shouldDraw() {
            return getConfig().expBottles && super.shouldDraw();
        }

        @Override
        public float getGravity() {
            return 0.07F;
        }
    }

    private class BowItemEntry extends ThrowableItemEntry {

        @Override
        public boolean shouldDraw() {
            if (!getConfig().bows) {
                return false;
            }

            LocalPlayer player = mc.player;
            if (player == null) {
                return false;
            }

            ItemStack itemStack = player.getItemInHand(InteractionHand.MAIN_HAND);
            if (itemStack.getItem() != Items.BOW) {
                return false;
            }

            return player.isUsingItem();
        }

        @Override
        public float getXRotDelta() {
            return 0;
        }

        @Override
        public float getSpeed() {
            LocalPlayer player = mc.player;
            if (player == null) {
                return 0;
            }

            int ticks = player.getTicksUsingItem();
            float power = BowItem.getPowerForTime(ticks);
            return power * 3;
        }

        @Override
        public float getGravity() {
            return 0.05F;
        }

        @Override
        public float getDeviation() {
            return 1;
        }
    }

    private class TridentItemEntry extends BowItemEntry {

        @Override
        public boolean shouldDraw() {
            if (!getConfig().tridents) {
                return false;
            }

            LocalPlayer player = mc.player;
            if (player == null) {
                return false;
            }

            ItemStack itemStack = player.getItemInHand(InteractionHand.MAIN_HAND);
            return itemStack.getItem() == Items.TRIDENT;
        }

        @Override
        public float getXRotDelta() {
            return 0;
        }

        @Override
        public float getSpeed() {
            return 2.5f;
        }

        @Override
        public float getDeviation() {
            return 1;
        }
    }

    private class CrossbowItemEntry extends BowItemEntry {

        @Override
        public boolean shouldDraw() {
            if (!getConfig().crossbows) {
                return false;
            }

            ItemStack itemStack = getItemStackInHand();
            if (itemStack == null) {
                return false;
            }

            if (itemStack.getItem() != Items.CROSSBOW) {
                return false;
            }

            return CrossbowItem.isCharged(itemStack);
        }

        @Override
        public float getSpeed() {
            ItemStack itemStack = getItemStackInHand();
            if (itemStack == null) {
                return 0;
            }

            ChargedProjectiles projectiles = itemStack.get(DataComponents.CHARGED_PROJECTILES);
            if (projectiles == null || projectiles.isEmpty()) {
                return 0;
            }

            return CrossbowItemAccessor.getShootingPower_CU(projectiles);
        }
    }

    private static class TraceRecord {

        public Vec3 position;
        public long time;

        public TraceRecord(Vec3 position, long time) {
            this.position = position;
            this.time = time;
        }
    }
}
