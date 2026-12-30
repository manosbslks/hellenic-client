package gr.hellenic.client.mixins.common;

import gr.hellenic.client.controllers.FpsBoost;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(net.minecraft.client.renderer.GameRenderer.class)
public abstract class MixinBoostFrame {
    @Inject(method = "render", at = @At("HEAD"))
    private void hellenicBoostFrame(net.minecraft.client.DeltaTracker delta, boolean tick, CallbackInfo ci) {
        FpsBoost.beginFrame();
    }
}
