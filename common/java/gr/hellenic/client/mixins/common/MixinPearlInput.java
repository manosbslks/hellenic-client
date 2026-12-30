package gr.hellenic.client.mixins.common;

import com.mojang.blaze3d.platform.InputConstants;
import gr.hellenic.client.modules.utilities.PearlCatchOptimizer;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
public abstract class MixinPearlInput {
    @Inject(method = "click", at = @At("TAIL"), require = 1)
    private static void afterClick_CU(InputConstants.Key key, CallbackInfo ci) {
        PearlCatchOptimizer.onClick(key);
    }
}
