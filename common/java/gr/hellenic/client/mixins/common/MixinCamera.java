package gr.hellenic.client.mixins.common;

import gr.hellenic.client.configs.ConfigStore;
import gr.hellenic.client.modules.automation.AutoCrop;
import gr.hellenic.client.modules.esp.FreeCam;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class MixinCamera {

    @Unique private long cropFrameTime;
    @Unique private float cropViewYaw, cropViewPitch;
    @Unique private boolean cropEasing;

    // First-person display only. Do not write to the player, input or interaction ray.
    @Inject(method = "setup", at = @At("RETURN"))
    private void easeCropView(Level level, Entity entity, boolean detached, boolean mirrored, float partialTicks, CallbackInfo info) {
        Minecraft mc = Minecraft.getInstance();
        Camera camera = (Camera) (Object) this;
        long now = System.nanoTime();
        long elapsed = now - cropFrameTime;
        cropFrameTime = now;
        float yaw = camera.yRot(), pitch = camera.xRot();
        boolean available = !detached && entity == mc.player && mc.screen == null && !FreeCam.instance.isActive()
                && !mc.options.keyAttack.isDown() && !mc.options.keyUse.isDown()
                && ConfigStore.instance.getConfig().autoCropConfig.smoothCamera
                && ConfigStore.instance.getConfig().autoCropConfig.enabled;
        if (available && (AutoCrop.instance.movingCamera() || cropEasing) && elapsed > 0 && elapsed < 250_000_000L) {
            float blend = (float) -Math.expm1(-elapsed / 85_000_000.0);
            cropViewYaw = Mth.rotLerp(blend, cropViewYaw, yaw);
            cropViewPitch += blend * (pitch - cropViewPitch);
            cropEasing = Math.abs(Mth.wrapDegrees(yaw - cropViewYaw)) + Math.abs(pitch - cropViewPitch) > 0.2f;
            if (cropEasing) setRotation(cropViewYaw, cropViewPitch);
        } else {
            cropEasing = false;
            cropViewYaw = yaw;
            cropViewPitch = pitch;
        }
    }

    @Shadow(aliases = "Lnet/minecraft/client/Camera;setRotation(FF)V")
    protected abstract void setRotation(float yRot, float xRot);

    @Shadow(aliases = "Lnet/minecraft/client/Camera;setPosition(DDD)V")
    protected abstract void setPosition(double x, double t, double z);

    @Inject(
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;isPassenger()Z", ordinal = 0),
            method = "setup",
            cancellable = true)
    private void onSetup(Level level, Entity entity, boolean detached, boolean mirrored, float partialTicks, CallbackInfo info) {
        FreeCam controller = FreeCam.instance;
        if (FreeCam.instance.isActive()) {
            setRotation(controller.getYRot(), controller.getXRot());
            setPosition(controller.getX(), controller.getY(), controller.getZ());
            info.cancel();
        }
    }
}
