package gr.hellenic.client.mixins.common;

import gr.hellenic.client.controllers.SplashController;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelLoadingScreen.class)
public abstract class MixinLevelLoadingScreen {
    @Shadow private LevelLoadTracker loadTracker;

    // Preserve vanilla loading, narration and closing logic.
    @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V", at = @At("TAIL"))
    private void hellenic$drawLoading(GuiGraphics graphics, int x, int y, float delta, CallbackInfo ci) {
        SplashController.draw(graphics, loadTracker, 1f);
    }
}
