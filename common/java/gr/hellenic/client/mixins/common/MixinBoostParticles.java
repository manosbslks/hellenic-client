package gr.hellenic.client.mixins.common;

import gr.hellenic.client.controllers.FpsBoost;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(net.minecraft.client.particle.ParticleEngine.class)
public abstract class MixinBoostParticles {
    @Inject(method = "createParticle", at = @At("HEAD"), cancellable = true)
    private void hellenicBoostParticles(net.minecraft.core.particles.ParticleOptions options, double x, double y, double z, double dx, double dy, double dz, CallbackInfoReturnable<net.minecraft.client.particle.Particle> ci) {
        if (FpsBoost.skipParticle(options)) ci.setReturnValue(null);
    }
}
