package xyz.rrtt217.HDRMod.fabric.mixin.compat.flashback;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.moulberry.flashback.exporting.SaveableFramebufferQueue;
import me.shedaniel.autoconfig.AutoConfig;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import xyz.rrtt217.HDRMod.HDRMod;
import xyz.rrtt217.HDRMod.api.color.Enums;
import xyz.rrtt217.HDRMod.config.HDRModConfig;
import xyz.rrtt217.HDRMod.core.color.ColorTransformRenderer;

@Mixin(SaveableFramebufferQueue.class)
public class MixinSaveableFrameBufferQueue {

    @Final
    @Shadow
    private GpuTextureView flipBufferView;

    @ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/GpuDevice;createTexture(Ljava/util/function/Supplier;ILcom/mojang/blaze3d/GpuFormat;IIII)Lcom/mojang/blaze3d/textures/GpuTexture;", ordinal = 0), index = 2)
    private GpuFormat hdr_mod$modifyGpuFormat(GpuFormat format) {
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableFlashbackHDRVideoExport){
            return GpuFormat.RGBA16_FLOAT;
        }
        return format;
    }

    @ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/GpuDevice;createTexture(Ljava/util/function/Supplier;ILcom/mojang/blaze3d/GpuFormat;IIII)Lcom/mojang/blaze3d/textures/GpuTexture;", ordinal = 0), index = 1)
    private @GpuTexture.Usage int hdr_mod$modifyGpuFormatUsage(@GpuTexture.Usage int usage) {
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableFlashbackHDRVideoExport){
            return usage | GpuTexture.USAGE_TEXTURE_BINDING;
        }
        return usage;
    }

    @ModifyArg(method = "startDownload", at = @At(value = "INVOKE", target = "Lcom/moulberry/flashback/exporting/SaveableFramebuffer;startDownload(Lcom/mojang/blaze3d/textures/GpuTexture;)V"), index = 0)
    private GpuTexture hdr_mod$modifyGpuTexture(GpuTexture gpuTexture) {
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableFlashbackHDRVideoExport){
            if(HDRMod.FlashbackColorTransformRenderer == null){
                HDRMod.FlashbackColorTransformRenderer = new ColorTransformRenderer(this.flipBufferView, "flashback");
            }
            if(flipBufferView != HDRMod.FlashbackColorTransformRenderer.getSrcTextureView()){
                HDRMod.FlashbackColorTransformRenderer.setSrcTextureView(flipBufferView);
            }
            HDRMod.FlashbackColorTransformRenderer.updateColorTransformUniforms(
                    config.replayUIBrightness,
                    0,
                    Enums.Primaries.BT2020,
                    Enums.TransferFunction.ST2084_PQ
            );
            HDRMod.FlashbackColorTransformRenderer.render();
            return HDRMod.FlashbackColorTransformRenderer.getDstTexture();
        }
        return gpuTexture;
    }

}
