package gr.hellenic.client.mixins.common;

import gr.hellenic.client.controllers.FpsBoost;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(net.minecraft.client.renderer.entity.EntityRenderDispatcher.class)
public abstract class MixinBoostEntities {
    @Inject(method = "shouldRender", at = @At("RETURN"), cancellable = true)
    private void hellenicBoostEntities(net.minecraft.world.entity.Entity entity, net.minecraft.client.renderer.culling.Frustum frustum, double x, double y, double z, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ() && FpsBoost.active() && FpsBoost.hide(entity, x, y, z)) ci.setReturnValue(false);
    }
}
