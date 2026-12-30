package gr.hellenic.client.modules.automation;

import gr.hellenic.client.common.events.RenderGuiEvent;
import gr.hellenic.client.common.events.RenderWorldLastEvent;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.modules.utilities.RenderUtilities;
import gr.hellenic.client.render.LineRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Visual aid only. No changes to the hit test, inventory or attacks. */
final class SpearIndicator {
    private enum Status {
        SEARCH("Spear", 0xFFD4DCE4), NEAR("Too close", 0xFFFFB338),
        READY("In range", 0xFF17FFED), FAR("Out of range", 0xFFFF485C),
        UNKNOWN("Spear: range unavailable", 0xFFFFB338);

        final String text;
        final int color;

        Status(String text, int color) {
            this.text = text;
            this.color = color;
        }
    }

    private static Status status;

    private static boolean isSpear(ItemStack item) {
        // Server-supplied tags may omit vanilla items on translated connections.
        return item.is(ItemTags.SPEARS) || item.is(Items.WOODEN_SPEAR) || item.is(Items.STONE_SPEAR)
                || item.is(Items.COPPER_SPEAR) || item.is(Items.IRON_SPEAR) || item.is(Items.GOLDEN_SPEAR)
                || item.is(Items.DIAMOND_SPEAR) || item.is(Items.NETHERITE_SPEAR);
    }

    static void renderHud(RenderGuiEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (status == null || mc.screen != null || mc.options.hideGui || mc.player == null) return;
        var g = event.graphics();
        g.drawCenteredString(mc.font, status.text, g.guiWidth() / 2, g.guiHeight() / 2 + 17, status.color);
    }

    private static final int STEPS = 16;
    private static final double[] SIN = new double[STEPS * 4 + 1];
    private static final double[] COS = new double[STEPS * 4 + 1];
    static {
        for (int i = 0; i < SIN.length; i++) {
            double angle = i * Math.PI / (2 * STEPS);
            SIN[i] = Math.sin(angle);
            COS[i] = Math.cos(angle);
        }
    }

    static void render(RenderWorldLastEvent event) {
        status = null;
        Minecraft mc = Minecraft.getInstance();
        Player self = mc.player;
        if (self == null || mc.level == null || self.isSpectator() || mc.options.hideGui ||
                !ConfigStore.instance.getConfig().spearRangeConfig.showReachIndicator) return;
        var item = self.getMainHandItem();
        if (!isSpear(item)) return;
        AttackRange reach = item.get(DataComponents.ATTACK_RANGE);
        status = reach == null ? Status.UNKNOWN : Status.SEARCH;
        if (reach == null) return;
        double max = reach.effectiveMaxRange(self) + reach.hitboxMargin();
        double min = Math.max(0, reach.effectiveMinRange(self) - reach.hitboxMargin());
        float delta = event.getTickDelta();
        Vec3 eye = self.getEyePosition(delta);
        Vec3 look = self.getViewVector(delta);
        Vec3 end = eye.add(look.scale(max + 10));
        Player target = null;
        double best = 0.55;
        // Keep one outline even in a crowd, preferring the player closest to the sight line.
        for (Player other : mc.level.players()) {
            if (other == self || !other.isAlive() || other.isSpectator() || other.isInvisibleTo(self)
                    || self.distanceToSqr(other) > (max + 10) * (max + 10)) continue;
            AABB bounds = other.getBoundingBox().move(other.getPosition(delta).subtract(other.position()));
            Vec3 offset = bounds.getCenter().subtract(eye);
            double score = offset.dot(look) / Math.max(0.001, offset.length());
            // At point-blank range a player looking at the head may miss the center cone.
            if (bounds.contains(eye) || bounds.clip(eye, end).isPresent()) {
                score = 2 + 1 / (1 + bounds.distanceToSqr(eye));
            }
            if (score > best && self.hasLineOfSight(other)) {
                best = score;
                target = other;
            }
        }
        if (target == null) return;
        AABB box = target.getBoundingBox().move(target.getPosition(delta).subtract(target.position()));
        double dy = eye.y - Math.clamp(eye.y, box.minY, box.maxY);
        double distance2 = box.distanceToSqr(eye);
        boolean inside = distance2 >= min * min && distance2 <= max * max;
        status = inside ? Status.READY : distance2 < min * min ? Status.NEAR : Status.FAR;
        var lines = RenderUtilities.instance.getThickLineRenderer();
        lines.begin(event, false);
        try {
            int color = status.color & 0xFFFFFF;
            lines.setWidth(2.5f);
            outline(lines, box, 0, 0xFFFFFF);
            if (reach.hitboxMargin() > 0) {
                outline(lines, box.inflate(reach.hitboxMargin(), 0, reach.hitboxMargin()), 0, color);
            }
            if (max > Math.abs(dy)) outline(lines, box, Math.sqrt(max * max - dy * dy), color);
            lines.setWidth(1.5f);
            if (min > Math.abs(dy)) outline(lines, box, Math.sqrt(min * min - dy * dy), 0xFFB338);
        } finally {
            lines.end();
        }
    }

    // Horizontal section of the reach volume. Straight edges and quarter circles
    // follow the distance to the nearest point of the target's bounding box.
    private static void outline(LineRenderer lines, AABB box, double radius, int rgb) {
        float r = (rgb >> 16) / 255f, g = (rgb >> 8 & 255) / 255f, b = (rgb & 255) / 255f;
        double y = box.minY + 0.035;
        double x = box.maxX + radius, z = box.minZ;
        for (int i = 0; i < 4; i++) {
            double cx = i == 0 || i == 3 ? box.maxX : box.minX;
            double cz = i < 2 ? box.maxZ : box.minZ;
            for (int j = i * STEPS; j <= (i + 1) * STEPS; j++) {
                double nx = cx + radius * COS[j], nz = cz + radius * SIN[j];
                lines.line(x, y, z, nx, y, nz, r, g, b, 1f);
                x = nx;
                z = nz;
                if (radius == 0) break;
            }
        }
    }
}
