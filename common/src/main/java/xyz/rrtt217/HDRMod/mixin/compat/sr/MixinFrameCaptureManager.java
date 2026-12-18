package xyz.rrtt217.HDRMod.mixin.compat.sr;

import io.homo.superresolution.common.presentation.capture.FrameCaptureManager;
import io.homo.superresolution.common.presentation.vulkan.FramePacingTiming;
import io.homo.superresolution.core.graphics.vulkan.VulkanDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FrameCaptureManager.class)
public class MixinFrameCaptureManager {
    @Shadow
    public static void setPresentedColorHandoff(boolean enabled) {}
    @Inject(method = "initialize", at = @At("RETURN"))
    private static void hdr_mod$setPresentedColorHandoff(VulkanDevice device, FramePacingTiming framePacingTiming, CallbackInfo ci){
        setPresentedColorHandoff(true);
    }
}
