package xyz.rrtt217.HDRMod.fabric.mixin.compat.flashback;

import com.llamalad7.mixinextras.sugar.Local;
import com.moulberry.flashback.exporting.AsyncFFmpegVideoWriter;
import com.moulberry.flashback.exporting.FlashbackFFmpegFrameRecorder;
import me.shedaniel.autoconfig.AutoConfig;
import org.bytedeco.ffmpeg.global.swscale;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.rrtt217.HDRMod.config.HDRModConfig;

@Mixin(AsyncFFmpegVideoWriter.class)
public class MixinAsyncFFmpegVideoWriter {
    @ModifyArg(method = "lambda$createRescaleThread$0", at = @At(value = "INVOKE", target = "Lorg/bytedeco/ffmpeg/global/swscale;sws_getCoefficients(I)Lorg/bytedeco/javacpp/IntPointer;"), index = 0)
    private static int hdr_mod$modifyCoefficientForHdr(int original) {
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableFlashbackHDRVideoExport){
            return swscale.SWS_CS_BT2020;
        }
        else return original;
    }
    @Inject(method = "tryStart", at = @At(value = "INVOKE", target = "Lcom/moulberry/flashback/exporting/FlashbackFFmpegFrameRecorder;setGopSize(I)V", ordinal = 0))
    private static void hdr_mod$insertHdrOptions(int srcPixelFormat, CallbackInfo ci, @Local(name = "recorder") FlashbackFFmpegFrameRecorder recorder) {
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableFlashbackHDRVideoExport){
            recorder.setVideoOption("color_primaries", "bt2020");
            recorder.setVideoOption("color_trc", "smpte2084");
            recorder.setVideoOption("colorspace", "bt2020nc");
            recorder.setVideoOption("color_range", "tv");
        }
    }
}
