package xyz.rrtt217.HDRMod.fabric.mixin.compat.flashback;

import com.mojang.blaze3d.platform.NativeImage;
import com.moulberry.flashback.exporting.ImageFrame;
import org.bytedeco.ffmpeg.global.avutil;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ImageFrame.class)
public abstract class MixinImageFrame {

    @Shadow
    @Final
    public int width;
    @Shadow
    @Final
    public int height;
    @Shadow
    public long pixels;
    @Shadow
    @Final
    public ImageFrame.Format format;
    @Shadow
    public abstract int ffmpegPixelFormat();

    @Unique
    private boolean hdr_mod$isRgba64Le() {
        return this.format == ImageFrame.Format.CUSTOM
                && this.ffmpegPixelFormat() == avutil.AV_PIX_FMT_RGBA64LE;
    }

    @Inject(method = "makeOpaque", at = @At("HEAD"), cancellable = true)
    private void flashback$makeOpaqueCustom(CallbackInfo ci) {
        if (!this.hdr_mod$isRgba64Le()) {
            return;
        }
        long count = (long) this.width * this.height;
        for (long i = 0; i < count; i++) {
            MemoryUtil.memPutShort(this.pixels + i * 8L + 6L, (short) 0xFFFF);
        }
        ci.cancel();
    }

    @Inject(method = "toOpaqueRgbaU8NativeImage", at = @At("HEAD"), cancellable = true)
    private void flashback$toThumbnailCustom(CallbackInfoReturnable<NativeImage> cir) {
        if (!this.hdr_mod$isRgba64Le()) {
            return;
        }
        NativeImage copy = new NativeImage(NativeImage.Format.RGBA, this.width, this.height, true);
        for (int y = 0; y < this.height; y++) {
            for (int x = 0; x < this.width; x++) {
                long offset = (x + y * (long) this.width) * 8L;
                int r = (MemoryUtil.memGetShort(this.pixels + offset) & 0xFFFF) >>> 8;
                int g = (MemoryUtil.memGetShort(this.pixels + offset + 2L) & 0xFFFF) >>> 8;
                int b = (MemoryUtil.memGetShort(this.pixels + offset + 4L) & 0xFFFF) >>> 8;
                int abgr = 0xFF000000 | (b << 16) | (g << 8) | r;
                copy.setPixelABGR(x, y, abgr);
            }
        }
        cir.setReturnValue(copy);
    }

    @Inject(method = "copyRect", at = @At("HEAD"), cancellable = true)
    private void flashback$copyRectCustom(
            ImageFrame target, int fromX, int fromY, int toX, int toY, int sizeX, int sizeY, CallbackInfo ci
    ) {
        if (!this.hdr_mod$isRgba64Le()) {
            return;
        }
        if (target.format != ImageFrame.Format.CUSTOM || target.ffmpegPixelFormat() != this.ffmpegPixelFormat()) {
            throw new IllegalArgumentException("target pixel format mismatch");
        }
        int bpp = 8;
        for (int y = 0; y < sizeY; y++) {
            long fromOffset = (fromX + (fromY + y) * (long) this.width) * bpp;
            long toOffset = (toX + (toY + y) * (long) target.width) * bpp;
            MemoryUtil.memCopy(this.pixels + fromOffset, target.pixels + toOffset, (long) sizeX * bpp);
        }
        ci.cancel();
    }

    @Inject(method = "copyPixel", at = @At("HEAD"), cancellable = true)
    private void flashback$copyPixelCustom(
            ImageFrame target, int fromX, int fromY, int toX, int toY, CallbackInfo ci
    ) {
        if (!this.hdr_mod$isRgba64Le()) {
            return;
        }
        int bpp = 8;
        long fromOffset = (fromX + fromY * (long) this.width) * bpp;
        long toOffset = (toX + toY * (long) target.width) * bpp;
        MemoryUtil.memCopy(this.pixels + fromOffset, target.pixels + toOffset, bpp);
        ci.cancel();
    }
}