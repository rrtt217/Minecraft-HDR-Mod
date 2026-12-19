package xyz.rrtt217.HDRMod.fabric.mixin.compat.flashback;

import com.llamalad7.mixinextras.expression.Definition;
import com.llamalad7.mixinextras.expression.Expression;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.moulberry.flashback.exporting.PixelFormatHelper;
import it.unimi.dsi.fastutil.ints.IntList;
import org.bytedeco.ffmpeg.global.avutil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PixelFormatHelper.class)
public class MixinPixelFormatHelper {
    @Definition(id = "transparent", local = @Local(argsOnly = true, type = boolean.class))
    @Expression("transparent")
    @ModifyExpressionValue(method = "calculateBestPixelFormat", at = @At(value = "MIXINEXTRAS:EXPRESSION", ordinal = 0))
    private static boolean hdr_mod$skipEarlyYuv420p(boolean original, @Local(argsOnly = true) int srcPixelFormat) {
        if (srcPixelFormat == avutil.AV_PIX_FMT_RGBA64LE) {
            return true;
        }
        return original;
    }
    @Inject(method = "calculateBestPixelFormat", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/ints/IntList;toIntArray()[I", ordinal = 1), cancellable = true)
    private static void hdr_mod$skipEarlyYuv420p2(String codecName, int srcPixelFormat, boolean transparent, CallbackInfoReturnable<Integer> cir, @Local IntList supportedFormats) {
        if (transparent || srcPixelFormat != avutil.AV_PIX_FMT_RGBA64LE) {
            return;
        }
        int[] preferred = {
                avutil.AV_PIX_FMT_P010LE,
                avutil.AV_PIX_FMT_YUV420P10LE
        };
        for (int fmt : preferred) {
            if (supportedFormats.contains(fmt)) {
                cir.setReturnValue(fmt);
                return;
            }
        }
    }
}
