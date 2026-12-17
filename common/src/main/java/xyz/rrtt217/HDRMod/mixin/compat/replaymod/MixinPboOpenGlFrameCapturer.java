package xyz.rrtt217.HDRMod.mixin.compat.replaymod;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.replaymod.render.capturer.PboOpenGlFrameCapturer;
import me.shedaniel.autoconfig.AutoConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import xyz.rrtt217.HDRMod.config.HDRModConfig;

import static xyz.rrtt217.HDRMod.HDRMod.ReplayColorTransformRenderer;

@Mixin(PboOpenGlFrameCapturer.class)
public class MixinPboOpenGlFrameCapturer {
    @ModifyConstant(method = "<init>", constant = @Constant(intValue = 4, ordinal = 0))
    public int hdr_mod$modifyBppConstant(int bpp){
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableReplayHDRVideoExport) return bpp * 2;
        return bpp;
    }
    @ModifyArg(method = "process", at = @At(value = "INVOKE", target = "Lcom/replaymod/render/capturer/PboOpenGlFrameCapturer;readFromPbo(Ljava/nio/ByteBuffer;IZ)Lcom/replaymod/render/rendering/Frame;", ordinal = 0), index = 1)
    public int hdr_mod$modifyProcessBppArgument(int bpp){
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableReplayHDRVideoExport) return bpp * 2;
        return bpp;
    }
    @ModifyConstant(method = "captureFrame(ILjava/lang/Enum;)Lcom/replaymod/render/frame/OpenGlFrame;", constant = @Constant(intValue = 4, ordinal = 0))
    public int hdr_mod$modifyCaptureFrameBppConstant(int bpp){
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableReplayHDRVideoExport) return bpp * 2;
        return bpp;
    }

    @Redirect(method = "captureFrame(ILjava/lang/Enum;)Lcom/replaymod/render/frame/OpenGlFrame;", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;copyTextureToBuffer(Lcom/mojang/renderpearl/api/textures/GpuTexture;Lcom/mojang/renderpearl/api/buffers/GpuBuffer;JLjava/lang/Runnable;I)V"))
    private void hdr_mod$copyTextureToBufferPbo(CommandEncoder instance, GpuTexture gpuTexture, GpuBuffer gpuBuffer, long l, Runnable runnable, int i){
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        /*
        if(config.enableReplayHDRVideoExport){
            instance.copyTextureToBuffer(ReplayColorTransformRenderer.getDstTexture(), gpuBuffer, l, runnable, i);
        }
        else{
            instance.copyTextureToBuffer(gpuTexture, gpuBuffer, l, runnable, i);
        }
        */
    }
}
