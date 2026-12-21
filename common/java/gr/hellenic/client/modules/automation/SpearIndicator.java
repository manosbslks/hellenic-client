package gr.hellenic.client.modules.automation;

import gr.hellenic.client.common.events.RenderWorldLastEvent;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.modules.utilities.RenderUtilities;
import gr.hellenic.client.render.LineRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Visual aid only. No changes to the hit test, inventory or attacks. */
final class SpearIndicator {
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
        Minecraft mc = Minecraft.getInstance();
        Player self = mc.player;
        if (self == null || mc.level == null || self.isSpectator() || mc.options.hideGui ||
                !ConfigStore.instance.getConfig().spearRangeConfig.showReachIndicator) return;
        var item = self.getMainHandItem();
        if (!item.is(ItemTags.SPEARS)) return;
        AttackRange reach = item.get(DataComponents.ATTACK_RANGE);
        if (reach == null) return;
        double max = reach.effectiveMaxRange(self) + reach.hitboxMargin();
        double min = Math.max(0, reach.effectiveMinRange(self) - reach.hitboxMargin());
        float delta = event.getTickDelta();
        Vec3 eye = self.getEyePosition(delta);
        Vec3 look = self.getViewVector(delta);
        Player target = null;
        double best = 0.55;
        // Keep one outline even in a crowd, preferring the player closest to the sight line.
        for (Player other : mc.level.players()) {
            if (other == self || !other.isAlive() || other.isSpectator() || other.isInvisibleTo(self)
                    || self.distanceToSqr(other) > (max + 10) * (max + 10)) continue;
            Vec3 offset = other.getBoundingBox().getCenter().subtract(eye);
            double score = offset.dot(look) / Math.max(0.001, offset.length());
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
        var lines = RenderUtilities.instance.getThickLineRenderer();
        lines.begin(event, false);
        try {
            int color = inside ? 0x17FFED : 0xFF485C;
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
