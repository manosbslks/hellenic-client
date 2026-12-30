package gr.hellenic.client.modules.utilities;

import com.mojang.blaze3d.platform.InputConstants;
import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.mixins.common.accessors.KeyMappingAccessor;
import gr.hellenic.client.mixins.common.accessors.MinecraftAccessor;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;

/** Dispatch an explicit Use before vanilla groups all hotbar changes ahead of all uses. */
public final class PearlCatchOptimizer {
    private static int pearlPlayer;
    private static long pearlTick = -100;
    private static long pearlTime;

    private PearlCatchOptimizer() {}

    private static int pending(KeyMapping binding) {
        return ((KeyMappingAccessor) binding).getClickCount_CU();
    }

    public static void onClick(InputConstants.Key key) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !mc.isSameThread() || mc.player == null || mc.gameMode == null ||
                mc.screen != null || mc.getOverlay() != null || mc.isPaused() || !mc.isWindowActive()) return;
        var opts = mc.options;
        if (!key.equals(((KeyMappingAccessor) opts.keyUse).getKey_CU())) return;
        var config = ConfigStore.instance.getConfig();
        if (config == null || !config.pearlCatchOptimizerConfig.enabled) return;
        var player = mc.player;
        if (!player.isAlive() || player.isSpectator() || player.isUsingItem() || player.isHandsBusy() ||
                mc.gameMode.isDestroying() || opts.keyLoadHotbarActivator.isDown() ||
                opts.keySaveHotbarActivator.isDown() || pending(opts.keyUse) != 1 ||
                pending(opts.keySwapOffhand) != 0 || pending(opts.keyDrop) != 0 ||
                pending(opts.keyPickItem) != 0 || pending(opts.keyAttack) != 0) return;

        // Only accept one unambiguous slot press. Never search for or choose an item.
        int slot = -1;
        for (int i = 0; i < opts.keyHotbarSlots.length; i++) {
            KeyMapping binding = opts.keyHotbarSlots[i];
            int clicks = pending(binding);
            if (clicks == 0) continue;
            if (slot != -1 || clicks != 1 || binding.same(opts.keyUse)) return;
            slot = i;
        }
        var inventory = player.getInventory();
        var stack = slot < 0 ? inventory.getSelectedItem() : inventory.getItem(slot);
        var client = (MinecraftAccessor) mc;
        long tick = client.getClientTickCount_CU();
        long now = System.nanoTime();
        boolean pearl = stack.is(Items.ENDER_PEARL);
        if (!pearl && !(stack.is(Items.WIND_CHARGE) && player.getId() == pearlPlayer &&
                tick >= pearlTick && tick - pearlTick <= 10 && now - pearlTime <= 600_000_000L)) return;
        if (player.getCooldowns().isOnCooldown(stack)) return;

        // Consume exactly the inputs being dispatched so the next vanilla tick cannot replay them.
        if (slot >= 0 && opts.keyHotbarSlots[slot].consumeClick()) inventory.setSelectedSlot(slot);
        if (!opts.keyUse.consumeClick()) return;
        client.startUseItem_CU();
        if (pearl) {
            pearlPlayer = player.getId();
            pearlTick = tick;
            pearlTime = now;
        } else {
            if (config.pearlCatchOptimizerConfig.showInputTiming) {
                long ms = (now - pearlTime) / 1_000_000;
                mc.gui.setOverlayMessage(Component.literal("Pearl > Wind   " + ms + " ms   |   " +
                        (tick - pearlTick) + " client ticks"), false);
            }
            pearlTick = -100;
        }
    }
}
