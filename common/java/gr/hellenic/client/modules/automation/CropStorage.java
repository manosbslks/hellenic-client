package gr.hellenic.client.modules.automation;

import gr.hellenic.client.configs.SavedFarm;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One session's deposit point. Never operate on a container opened manually. */
final class CropStorage {
    private final Minecraft mc = Minecraft.getInstance();
    private BlockPos chest, stand;
    private ChestMenu opened;
    private int rows, timeout, settle;
    private boolean sent;

    BlockPos stand() { return stand; }
    String label() { return chest == null ? "Not set" : chest.toShortString(); }
    boolean pending() { return timeout > 0; }

    SavedFarm.Chest snapshot() {
        return chest == null ? null : new SavedFarm.Chest(chest.asLong(), stand.asLong(), rows);
    }

    void restore(SavedFarm.Chest saved) {
        clear();
        if (saved != null && (saved.rows() == 3 || saved.rows() == 6)) {
            chest = BlockPos.of(saved.block());
            stand = BlockPos.of(saved.stand());
            rows = saved.rows();
        }
    }

    void select(BlockPos position) {
        var p = mc.player;
        if (!(p.pick(p.blockInteractionRange(), 1, false) instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK || !mc.level.getBlockState(hit.getBlockPos()).is(Blocks.CHEST)) {
            throw new IllegalArgumentException("Look directly at a normal chest within reach.");
        }
        chest = hit.getBlockPos().immutable();
        stand = position;
        rows = chestRows();
    }

    void clear() {
        cancel();
        chest = stand = null;
    }

    void cancel() {
        timeout = settle = 0;
        opened = null;
        sent = false;
    }

    private int chestRows() {
        var state = mc.level.getBlockState(chest);
        if (!state.is(Blocks.CHEST)) return 0;
        return state.getValue(ChestBlock.TYPE) == ChestType.SINGLE ? 3 : 6;
    }

    boolean hasCane() {
        for (var item : mc.player.getInventory().getNonEquipmentItems()) {
            if (item.is(Items.SUGAR_CANE)) return true;
        }
        return false;
    }

    Vec3 center() { return Vec3.atCenterOf(chest); }

    boolean open() {
        var player = mc.player;
        if (mc.screen != null || player.containerMenu != player.inventoryMenu || chestRows() != rows
                || !(mc.level.getBlockEntity(chest) instanceof ChestBlockEntity tile) || tile.getOpenNess(1) > 0
                || !(player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(chest)) return false;
        timeout = 80;
        mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        return true;
    }

    enum Result { WAITING, COMPLETE, NO_SPACE, ABORTED }

    Result transfer() {
        var p = mc.player;
        if (--timeout <= 0 || !p.isAlive() || p.isSpectator() || chestRows() != rows
                || !p.blockPosition().equals(stand)) return Result.ABORTED;
        if (mc.screen == null && opened == null && p.containerMenu == p.inventoryMenu) return Result.WAITING;
        if (!(mc.screen instanceof ContainerScreen screen) || screen.getMenu() != p.containerMenu
                || screen.getMenu().getRowCount() != rows || !p.containerMenu.getCarried().isEmpty()
                || (opened != null && opened != p.containerMenu)) return Result.ABORTED;
        opened = screen.getMenu();
        if (!(mc.level.getBlockEntity(chest) instanceof ChestBlockEntity tile)) return Result.ABORTED;
        // Wait for both the selected lid and the initial inventory sync.
        if (tile.getOpenNess(1) <= 0 || opened.getStateId() == 0) return Result.WAITING;
        if (!sent) {
            for (var slot : opened.slots) {
                if (slot.container == p.getInventory() && slot.getItem().is(Items.SUGAR_CANE)) {
                    mc.gameMode.handleInventoryMouseClick(opened.containerId, slot.index, 0, ClickType.QUICK_MOVE, p);
                }
            }
            sent = true;
            settle = 8;
            return Result.WAITING;
        }
        if (--settle > 0) return Result.WAITING;
        boolean remaining = hasCane();
        p.closeContainer();
        return remaining ? Result.NO_SPACE : Result.COMPLETE;
    }
}
