package gr.hellenic.client.modules.automation;

import gr.hellenic.client.common.Events;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.modules.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.item.ItemEntity;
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
    private final CropStorage storage = new CropStorage();
    private final FarmBook farms = new FarmBook();
    private BlockPos checkpoint, resume;
    private boolean running, serverPickup, smoothCamera;
    private int saveTicks;
    private Direction rowDirection;
    private boolean depositing, blocked;
    private long emptySectors = -1;
    private int cameraTick = -100;

    public boolean movingCamera() {
        return mc.player != null && mc.player.tickCount == cameraTick;
    }
    private final ArrayDeque<BlockPos> frontier = new ArrayDeque<>();
    private final Map<BlockPos, BlockPos> parents = new HashMap<>();
    private final ArrayDeque<BlockPos> path = new ArrayDeque<>();
    private final Map<Integer, Integer> pickupAttempts = new HashMap<>();
    // Bound the search window, not the selected field. Only loaded blocks are inspected.
    private static final int WINDOW = 24;
    private static final ItemStack CANE = new ItemStack(Items.SUGAR_CANE);
    private BlockPos a, b, origin, waypoint, closest;
    private long sector;
    private boolean walking, sprintKey, full;
    private int waitTicks, stepTicks;
    private String message = "";

    private AutoCrop() {
        Events.BeforePlayerAiStep.add(this::tick);
        Events.AfterPlayerAiStep.add(this::release);
        Events.LevelUnload.add(this::leave);
        Events.ClientPlayerLoggingOut.add(this::leave);
    }

    private void leave() {
        saveProgress();
        farms.leave();
        clear();
    }

    private void bindProfile() {
        if (farms.bind()) {
            clear();
            ConfigStore.instance.getConfig().autoCropConfig.enabled = false;
        }
    }

    public java.util.List<String> savedFarms() {
        bindProfile();
        return farms.names();
    }

    public String activeFarm() { return farms.active() == null ? "Unsaved" : farms.active(); }

    public void saveFarm(String name) {
        bindProfile();
        if (b == null) throw new IllegalStateException("Set both corners first.");
        farms.create(name);
        saveProgress();
    }

    public void deleteFarm(String name) {
        bindProfile();
        boolean selected = name.equals(farms.active());
        farms.delete(name);
        if (selected) clear();
    }

    public void loadFarm(String name) {
        bindProfile();
        saveProgress();
        var saved = farms.select(name);
        reset();
        pickupAttempts.clear();
        a = BlockPos.of(saved.a());
        b = BlockPos.of(saved.b());
        storage.restore(saved.chest());
        if (storage.stand() != null && !inside(storage.stand())) storage.clear();
        sector = saved.sector();
        emptySectors = -1;
        waypoint = saved.waypoint() == null ? null : BlockPos.of(saved.waypoint());
        checkpoint = saved.resume() == null ? null : BlockPos.of(saved.resume());
        resume = checkpoint != null && inside(checkpoint) ? checkpoint : null;
        running = false;
        var cfg = ConfigStore.instance.getConfig().autoCropConfig;
        cfg.enabled = false;
        cfg.smoothCamera = smoothCamera = saved.smoothCamera();
        cfg.serverAutoPickup = serverPickup = saved.serverAutoPickup();
        ConfigStore.instance.requestWrite();
    }

    private void saveProgress() {
        saveTicks = 0;
        if (b != null && farms.active() != null) {
            farms.save(a.asLong(), b.asLong(), storage.snapshot(),
                    checkpoint == null ? null : checkpoint.asLong(), sector, waypoint == null ? null : waypoint.asLong());
        }
    }

    public String corner(boolean first) {
        BlockPos pos = first ? a : b;
        return pos == null ? "Not set" : pos.toShortString();
    }

    public String chestLabel() { return storage.label(); }

    public void selectChest() {
        if (b == null || mc.player == null || !mc.player.onGround() || !walkable(mc.player.blockPosition())) {
            throw new IllegalArgumentException("Stand inside the selected farm facing the chest.");
        }
        storage.select(mc.player.blockPosition());
        reset();
        saveProgress();
    }

    public void clearChest() {
        storage.clear();
        reset();
        saveProgress();
    }

    public void select(boolean first) {
        bindProfile();
        if (mc.player == null || !mc.player.onGround()) {
            throw new IllegalArgumentException("Stand on the farm floor first.");
        }
        BlockPos here = mc.player.blockPosition();
        if (first) {
            saveProgress();
            clear();
            a = here;
        } else {
            if (a == null) throw new IllegalArgumentException("Set A first.");
            if (here.getY() != a.getY()) throw new IllegalArgumentException("Both corners must be at the same height.");
            storage.clear();
            reset();
            checkpoint = resume = null;
            b = here;
            emptySectors = -1;
            sector = 0;
            waypoint = null;
            saveProgress();
        }
    }

    public void clear() {
        emptySectors = -1;
        farms.detach();
        checkpoint = resume = null;
        running = false;
        storage.clear();
        pickupAttempts.clear();
        a = b = waypoint = null;
        sector = 0;
        reset();
    }

    private void release() {
        if (walking) mc.options.keyUp.setDown(false);
        if (sprintKey) mc.options.keySprint.setDown(false);
        walking = sprintKey = false;
    }

    private void reset() {
        rowDirection = null;
        cameraTick = -100;
        storage.cancel();
        depositing = blocked = false;
        release();
        frontier.clear();
        parents.clear();
        path.clear();
        origin = closest = null;
        full = false;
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

    // Zigzag over the field in overlapping windows without allocating a field-sized grid.
    private BlockPos nextWaypoint() {
        int width = Math.abs(b.getX() - a.getX());
        int depth = Math.abs(b.getZ() - a.getZ());
        long columns = 1L + (width + WINDOW - 1) / WINDOW;
        long rows = 1L + (depth + WINDOW - 1) / WINDOW;
        long row = sector / columns;
        long column = sector % columns;
        if ((row & 1) != 0) column = columns - 1 - column;
        sector = (sector + 1) % (rows * columns);
        return a.offset(Integer.compare(b.getX(), a.getX()) * (int) Math.min(width, column * WINDOW),
                0, Integer.compare(b.getZ(), a.getZ()) * (int) Math.min(depth, row * WINDOW));
    }

    private void route(BlockPos end) {
        rowDirection = null;
        while (!end.equals(origin)) {
            path.addFirst(end);
            end = parents.get(end);
        }
        frontier.clear();
        parents.clear();
        origin = closest = null;
        stepTicks = 0;
    }

    // Prefer a continuous row over turning towards the next nearest individual plant.
    private void row(BlockPos first) {
        BlockPos previous = parents.get(first);
        route(first);
        if (path.isEmpty()) path.add(first);
        int longest = 0;
        Direction direction = null;
        for (Direction dir : STEPS) {
            if (first.relative(dir).equals(previous)) continue;
            int last = 0;
            for (int i = 1; i <= WINDOW && i - last <= 3; i++) {
                BlockPos next = first.relative(dir, i);
                if (!walkable(next)) break;
                if (mature(next)) last = i;
            }
            if (last > longest || (last == longest && first.relative(dir.getOpposite()).equals(previous))) {
                direction = dir;
                longest = last;
            }
        }
        for (int i = 1; i <= longest; i++) path.addLast(first.relative(direction, i));
        rowDirection = longest > 0 ? direction : null;
        message = "";
    }

    // Keep a short lookahead so a long straight row doesn't require a new path search.
    private void extendRow() {
        BlockPos tail = path.getLast();
        int last = 0;
        for (int i = 1; i <= WINDOW && i - last <= 3; i++) {
            BlockPos p = tail.relative(rowDirection, i);
            if (!walkable(p)) break;
            if (mature(p)) last = i;
        }
        for (int i = 1; i <= last; i++) path.addLast(tail.relative(rowDirection, i));
    }

    private void search(BlockPos start) {
        if (!start.equals(origin)) {
            frontier.clear();
            parents.clear();
            origin = closest = start;
            if (!depositing && resume == null && waypoint == null) waypoint = nextWaypoint();
            parents.put(start, start);
            frontier.add(start);
        }
        boolean travelling = depositing || resume != null;
        BlockPos goal = depositing ? storage.stand() : resume != null ? resume : waypoint;
        for (int budget = 192; budget > 0 && !frontier.isEmpty(); budget--) {
            BlockPos p = frontier.remove();
            if (travelling && p.equals(goal)) {
                route(p);
                return;
            }
            if (!travelling && mature(p)) {
                row(p);
                return;
            }
            if (p.distSqr(goal) < closest.distSqr(goal)) closest = p;
            for (Direction dir : STEPS) {
                BlockPos next = p.relative(dir);
                if (Math.abs(next.getX() - start.getX()) > WINDOW || Math.abs(next.getZ() - start.getZ()) > WINDOW) continue;
                if (!parents.containsKey(next) && walkable(next)) {
                    parents.put(next, p);
                    frontier.add(next);
                }
            }
        }
        if (!frontier.isEmpty()) return;
        if (depositing) {
            if (closest.equals(start)) pauseStorage("No path to chest");
            else route(closest);
            return;
        }
        if (resume != null) {
            if (closest.equals(start)) {
                resume = null;
                status("Auto Crop: saved spot blocked, searching nearby");
            }
            route(closest);
            return;
        }
        if (!serverPickup && collectRemaining()) return;
        boolean scannedAll = Math.max(Math.abs(start.getX() - a.getX()), Math.abs(start.getX() - b.getX())) <= WINDOW
                && Math.max(Math.abs(start.getZ() - a.getZ()), Math.abs(start.getZ() - b.getZ())) <= WINDOW;
        if (scannedAll) {
            finishHarvest();
            route(start);
            status("Auto Crop: waiting for reachable 3-high sugar cane");
            waitTicks = 20;
        } else {
            if (closest.equals(waypoint) || closest.equals(start)) {
                waypoint = nextWaypoint();
                if (emptySectors >= 0) {
                    long columns = 1L + (Math.abs(b.getX() - a.getX()) + WINDOW - 1) / WINDOW;
                    long rows = 1L + (Math.abs(b.getZ() - a.getZ()) + WINDOW - 1) / WINDOW;
                    if (++emptySectors >= columns * rows) finishHarvest();
                }
            }
            route(closest);
        }
    }

    // At the end of a run reuse the reachable cells already found by the search.
    // A drop in a water channel can often be picked up from the bank.
    private boolean collectRemaining() {
        int now = mc.player.tickCount;
        pickupAttempts.values().removeIf(until -> until <= now);
        BlockPos best = null;
        int id = 0;
        double distance = Double.MAX_VALUE;
        var area = mc.player.getBoundingBox().inflate(WINDOW, 2, WINDOW);
        for (var item : mc.level.getEntitiesOfClass(ItemEntity.class, area)) {
            if (!item.getItem().is(Items.SUGAR_CANE) || pickupAttempts.containsKey(item.getId())) continue;
            BlockPos cell = new BlockPos(item.getBlockX(), a.getY(), item.getBlockZ());
            if (!inside(cell) || Math.abs(item.getY() - a.getY()) > 1.5) continue;
            BlockPos stand = cell;
            if (!parents.containsKey(cell)) {
                stand = null;
                for (Direction dir : STEPS) {
                    BlockPos bank = cell.relative(dir);
                    if (parents.containsKey(bank) && Vec3.atBottomCenterOf(bank).subtract(item.position()).horizontalDistanceSqr() < 1.8) {
                        stand = bank;
                        break;
                    }
                }
            }
            if (stand != null && stand.distSqr(origin) < distance) {
                distance = stand.distSqr(origin);
                best = stand;
                id = item.getId();
            }
        }
        if (best == null) return false;
        pickupAttempts.put(id, now + 200);
        route(best);
        if (path.isEmpty()) waitTicks = 5;
        return true;
    }

    private boolean hasSpace() {
        int free = 0;
        for (ItemStack stack : mc.player.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) return true;
            if (stack.is(Items.SUGAR_CANE) && ItemStack.isSameItemSameComponents(stack, CANE)) {
                free += stack.getMaxStackSize() - stack.getCount();
                if (free >= 2) return true;
            }
        }
        return false;
    }

    private void alert(SoundEvent sound) {
        if (ConfigStore.instance.getConfig().autoCropConfig.soundNotifications) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, 1f, 0.55f));
        }
    }

    private void finishHarvest() {
        if (emptySectors < 0) return;
        emptySectors = -1;
        alert(SoundEvents.PLAYER_LEVELUP);
    }

    private void pauseStorage(String reason) {
        reset();
        blocked = true;
        alert(SoundEvents.VILLAGER_NO);
        status("Auto Crop: " + reason + ". Toggle to retry.");
    }

    private void openChest() {
        cameraTick = mc.player.tickCount;
        var player = mc.player;
        Vec3 offset = storage.center().subtract(player.getEyePosition());
        player.setYRot((float) Math.toDegrees(Math.atan2(-offset.x, offset.z)));
        player.setXRot((float) -Math.toDegrees(Math.atan2(offset.y, offset.horizontalDistance())));
        if (!storage.open()) pauseStorage("Selected chest unavailable");
    }

    private void tick() {
        var player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null) return;
        bindProfile();
        var cfg = ConfigStore.instance.getConfig().autoCropConfig;
        if (serverPickup != cfg.serverAutoPickup || smoothCamera != cfg.smoothCamera) {
            if (serverPickup != cfg.serverAutoPickup && !depositing) reset();
            serverPickup = cfg.serverAutoPickup;
            smoothCamera = cfg.smoothCamera;
            saveProgress();
        }
        if (!cfg.enabled) {
            emptySectors = -1;
            if (running) {
                saveProgress();
                running = false;
                resume = checkpoint;
            }
            if (blocked || depositing || !path.isEmpty() || !frontier.isEmpty() || !message.isEmpty() || waitTicks > 0) reset();
            return;
        }
        if (blocked) return;
        if (storage.pending()) {
            switch (storage.transfer()) {
                case WAITING -> {}
                case ABORTED -> pauseStorage("Chest interaction interrupted");
                case NO_SPACE -> pauseStorage("Chest full");
                case COMPLETE -> {
                    reset();
                    status("Sugar cane deposited - Auto Crop resumed");
                    waitTicks = 5;
                }
            }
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
        running = true;
        if (!depositing && !hasSpace()) {
            if (storage.stand() == null || !storage.hasCane()) {
                if (!full) {
                    reset();
                    alert(SoundEvents.ANVIL_LAND);
                }
                full = true;
                status("Inventory Full — Auto Crop Paused");
                return;
            }
            reset();
            if (resume == null && inside(player.blockPosition())) checkpoint = resume = player.blockPosition();
            saveProgress();
            depositing = true;
            status("Auto Crop: returning to chest");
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
            if (!path.isEmpty() || !frontier.isEmpty()) reset();
            status("Auto Crop: stand on a clear path inside the selected area");
            return;
        }
        Vec3 at = player.position();
        if (!depositing && here.equals(resume)) {
            resume = null;
            reset();
        }
        if (!depositing && resume == null) {
            checkpoint = here;
            if (++saveTicks >= 500) saveProgress();
        }
        while (!path.isEmpty() && (depositing || resume != null || !mature(path.peek())) && at.distanceToSqr(Vec3.atBottomCenterOf(path.peek())) < 0.095) {
            path.remove();
            stepTicks = 0;
        }
        if (depositing && here.equals(storage.stand())) {
            if (at.distanceToSqr(Vec3.atBottomCenterOf(here)) < 0.095) {
                openChest();
                return;
            }
            if (path.isEmpty()) path.add(here);
        }
        if (serverPickup && rowDirection != null && !path.isEmpty() && path.size() <= 6) {
            extendRow();
        }
        if (serverPickup && rowDirection != null && path.size() <= 4) {
            boolean harvested = true;
            for (BlockPos p : path) if (mature(p)) { harvested = false; break; }
            if (harvested) {
                path.clear();
                rowDirection = null;
            }
        }
        if (path.isEmpty()) search(here);
        if (path.isEmpty()) return;
        BlockPos next = path.peek();
        if (!walkable(next) || here.distManhattan(next) > 1 || ++stepTicks > 35) {
            if (depositing) {
                pauseStorage("Path to chest blocked");
                return;
            }
            reset();
            waitTicks = 5;
            return;
        }

        Vec3 delta = Vec3.atBottomCenterOf(next).subtract(at);
        cameraTick = player.tickCount;
        if (delta.horizontalDistanceSqr() > 0.01) {
            player.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        }
        player.setXRot(0);
        // Keep the crosshair at middle-block height and harvest along the path while moving.
        // An immature cane, a wall or a plant outside the route must never be broken.
        if (!depositing && resume == null && !mc.gameMode.isDestroying() && player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().getY() == a.getY() + 1) {
            BlockPos base = hit.getBlockPos().below();
            if (path.contains(base) && walkable(base) && mature(base)
                    && mc.gameMode.startDestroyBlock(hit.getBlockPos(), hit.getDirection())) {
                emptySectors = 0;
                player.swing(InteractionHand.MAIN_HAND);
            }
        }
        if (delta.horizontalDistanceSqr() < 0.095) return;
        if (path.size() >= 3 && !keys.keySprint.isDown()) {
            var steps = path.iterator();
            steps.next();
            BlockPos second = steps.next();
            BlockPos third = steps.next();
            if (next.distSqr(third) == 4 && walkable(second) && walkable(third)) {
                keys.keySprint.setDown(true);
                sprintKey = true;
            }
        }
        keys.keyUp.setDown(true);
        walking = true;
    }
}
