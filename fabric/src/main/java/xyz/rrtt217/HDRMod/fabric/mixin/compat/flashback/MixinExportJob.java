package xyz.rrtt217.HDRMod.fabric.mixin.compat.flashback;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.moulberry.flashback.exporting.ExportJob;
import com.moulberry.flashback.exporting.ImageFrame;
import org.bytedeco.ffmpeg.global.avutil;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ExportJob.class)
public abstract class MixinExportJob {

    @WrapOperation(
            method = "submitDownloadedFrames",
            at = @At(
                    value = "NEW",
                    target = "(IILcom/moulberry/flashback/exporting/ImageFrame$Format;Z)Lcom/moulberry/flashback/exporting/ImageFrame;"
            )
    )
    private ImageFrame flashback$allocCustomTarget(
            int width, int height, ImageFrame.Format format, boolean zero, Operation<ImageFrame> original, @Local(name = "frames") ImageFrame[] frames
    ) {
        if (format != ImageFrame.Format.CUSTOM) {
            return original.call(width, height, format, zero);
        }
        int fmt = frames[0].ffmpegPixelFormat();
        int bpp = (fmt == avutil.AV_PIX_FMT_RGBA64LE) ? 8 : 4;
        long size = (long) width * height * bpp;
        long pixels = zero ? MemoryUtil.nmemCalloc(size, 1) : MemoryUtil.nmemAlloc(size);
        return new ImageFrame(pixels, width, height, Math.toIntExact(size), fmt, null);
    }
}
