package xyz.rrtt217.HDRMod.fabric.mixin.compat.flashback;

import com.llamalad7.mixinextras.expression.Definition;
import com.llamalad7.mixinextras.expression.Expression;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.moulberry.flashback.exporting.PixelFormatHelper;
import org.bytedeco.ffmpeg.global.avutil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PixelFormatHelper.class)
public class MixinPixelFormatHelper {
    @Definition(id = "transparent", local = @Local(argsOnly = true, type = boolean.class))
    @Expression("transparent")
    @ModifyExpressionValue(method = "calculateBestPixelFormat", at = @At(value = "MIXINEXTRAS:EXPRESSION"))
    private static boolean flashback$skipEarlyYuv420p(boolean original, @Local(argsOnly = true) int srcPixelFormat) {
        if (srcPixelFormat == avutil.AV_PIX_FMT_RGBA64LE) {
            return true;
        }
        return original;
    }
}
