package gr.hellenic.client.modules.automation;

import gr.hellenic.client.common.Events;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.modules.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

public final class AutoCrop implements Module {
    public static final AutoCrop instance = new AutoCrop();
    private static final Direction[] STEPS = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
    private final Minecraft mc = Minecraft.getInstance();
    private final ArrayDeque<BlockPos> frontier = new ArrayDeque<>();
    private final Map<BlockPos, BlockPos> parents = new HashMap<>();
    private final ArrayDeque<BlockPos> path = new ArrayDeque<>();
    private BlockPos a, b, target;
    private boolean walking, collecting, full;
    private int waitTicks, stepTicks;
    private String message = "";

    private AutoCrop() {
        Events.BeforePlayerAiStep.add(this::tick);
        Events.AfterPlayerAiStep.add(this::release);
        Events.LevelUnload.add(this::clear);
        Events.DimensionChange.add(this::clear);
        Events.ClientPlayerLoggingOut.add(this::clear);
    }

    public String corner(boolean first) {
        BlockPos pos = first ? a : b;
        return pos == null ? "Not set" : pos.toShortString();
    }

    public void select(boolean first) {
        if (mc.player == null || !mc.player.onGround()) {
            throw new IllegalArgumentException("Stand on the farm floor first.");
        }
        BlockPos here = mc.player.blockPosition();
        if (first) {
            clear();
            a = here;
        } else {
            if (a == null) throw new IllegalArgumentException("Set A first.");
            if (here.getY() != a.getY()) throw new IllegalArgumentException("Both corners must be at the same height.");
            if (Math.abs(here.getX() - a.getX()) >= 64 || Math.abs(here.getZ() - a.getZ()) >= 64) {
                throw new IllegalArgumentException("Maximum area is 64 x 64.");
            }
            reset();
            b = here;
        }
    }

    public void clear() {
        a = b = null;
        reset();
    }

    private void release() {
        if (walking) mc.options.keyUp.setDown(false);
        walking = false;
    }

    private void reset() {
        release();
        frontier.clear();
        parents.clear();
        path.clear();
        target = null;
        collecting = full = false;
        stepTicks = waitTicks = 0;
        message = "";
    }

    private void status(String text) {
        if (!message.equals(text)) {
            mc.player.displayClientMessage(Component.literal(text), true);
            message = text;
        }
    }

    private boolean inside(BlockPos p) {
        return p.getY() == a.getY()
                && p.getX() >= Math.min(a.getX(), b.getX()) && p.getX() <= Math.max(a.getX(), b.getX())
                && p.getZ() >= Math.min(a.getZ(), b.getZ()) && p.getZ() <= Math.max(a.getZ(), b.getZ());
    }

    private boolean walkable(BlockPos p) {
        if (!inside(p) || !mc.level.hasChunkAt(p) || !mc.level.getWorldBorder().isWithinBounds(p)) return false;
        var floor = mc.level.getBlockState(p.below());
        if (!floor.isFaceSturdy(mc.level, p.below(), Direction.UP) || floor.is(Blocks.MAGMA_BLOCK)
                || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE) || floor.is(Blocks.CACTUS)
                || floor.is(Blocks.ICE) || floor.is(Blocks.BLUE_ICE) || floor.is(Blocks.PACKED_ICE)) return false;
        for (int i = 0; i < 2; i++) {
            var state = mc.level.getBlockState(p.above(i));
            if (!state.isAir() && !state.is(Blocks.SUGAR_CANE)) return false;
        }
        return true;
    }

    private boolean mature(BlockPos p) {
        return mc.level.getBlockState(p).is(Blocks.SUGAR_CANE)
                && mc.level.getBlockState(p.above()).is(Blocks.SUGAR_CANE)
                && mc.level.getBlockState(p.above(2)).is(Blocks.SUGAR_CANE)
                && !mc.level.getBlockState(p.above(3)).is(Blocks.SUGAR_CANE)
                && !mc.level.getBlockState(p.below()).is(Blocks.SUGAR_CANE);
    }

    // Search only reachable cells. Spread large or empty farms across several ticks.
    private void search(BlockPos start) {
        if (frontier.isEmpty()) {
            parents.put(start, start);
            frontier.add(start);
        }
        for (int budget = 128; budget > 0 && !frontier.isEmpty(); budget--) {
            BlockPos p = frontier.remove();
            if (mature(p)) {
                target = p;
                while (!p.equals(parents.get(p))) {
                    path.addFirst(p);
                    p = parents.get(p);
                }
                frontier.clear();
                parents.clear();
                message = "";
                return;
            }
            for (Direction dir : STEPS) {
                BlockPos next = p.relative(dir);
                if (!parents.containsKey(next) && walkable(next)) {
                    parents.put(next, p);
                    frontier.add(next);
                }
            }
        }
        if (frontier.isEmpty()) {
            parents.clear();
            status("Auto Crop: waiting for reachable 3-high sugar cane");
            waitTicks = 40;
        }
    }

    private boolean hasSpace() {
        ItemStack cane = new ItemStack(Items.SUGAR_CANE);
        for (ItemStack stack : mc.player.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty() || (stack.getCount() < stack.getMaxStackSize()
                    && ItemStack.isSameItemSameComponents(stack, cane))) return true;
        }
        return false;
    }

    private void tick() {
        var player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null
                || !ConfigStore.instance.getConfig().autoCropConfig.enabled) {
            if (target != null || !frontier.isEmpty() || !message.isEmpty() || waitTicks > 0) reset();
            return;
        }
        if (mc.screen != null || !player.isAlive() || player.isPassenger() || player.isSpectator()
                || player.getAbilities().flying || !player.onGround() || player.isUsingItem()) return;
        var keys = mc.options;
        if (keys.keyUp.isDown() || keys.keyDown.isDown() || keys.keyLeft.isDown() || keys.keyRight.isDown()
                || keys.keyJump.isDown() || keys.keyShift.isDown() || keys.keyAttack.isDown() || keys.keyUse.isDown()) {
            reset();
            return;
        }
        if (b == null) {
            status("Auto Crop: set corners A and B in All settings");
            return;
        }
        if (!hasSpace()) {
            full = true;
            status("Inventory Full — Auto Crop Paused");
            return;
        }
        if (full) {
            reset();
            status("Auto Crop resumed");
        }
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }
        BlockPos here = player.blockPosition();
        if (!walkable(here)) {
            if (target != null || !frontier.isEmpty()) reset();
            status("Auto Crop: stand on a clear path inside the selected area");
            return;
        }
        if (target == null) {
            search(here);
            return;
        }
        if (!walkable(target) || (!collecting && !mature(target))) {
            reset();
            return;
        }
        Vec3 at = player.position();
        while (!path.isEmpty() && at.distanceToSqr(Vec3.atBottomCenterOf(path.peek())) < 0.065) {
            path.remove();
            stepTicks = 0;
        }
        if (path.size() <= 1 && !collecting) {
            BlockPos middle = target.above();
            Vec3 delta = Vec3.atCenterOf(middle).subtract(player.getEyePosition());
            player.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
            player.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
            // Only hit the actual middle block under the crosshair, never the base.
            if (player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit
                    && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(middle)
                    && !mc.gameMode.isDestroying() && mc.gameMode.startDestroyBlock(middle, hit.getDirection())) {
                player.swing(InteractionHand.MAIN_HAND);
                collecting = true;
                waitTicks = 2;
            } else {
                reset();
                waitTicks = 20;
            }
            return;
        }
        if (path.isEmpty()) {
            reset();
            waitTicks = 16; // allow the drops to fall and the pickup delay to expire
            return;
        }
        BlockPos next = path.peek();
        if (!walkable(next) || here.distManhattan(next) > 1 || ++stepTicks > 35) {
            reset();
            waitTicks = 10;
            return;
        }
        Vec3 delta = Vec3.atBottomCenterOf(next).subtract(at);
        player.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        player.setXRot(0);
        keys.keyUp.setDown(true);
        walking = true;
    }
}
