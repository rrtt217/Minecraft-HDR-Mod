package xyz.rrtt217.HDRMod.fabric.mixin.compat.flashback;

import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.moulberry.flashback.exporting.ImageFrame;
import com.moulberry.flashback.exporting.SaveableFramebuffer;
import me.shedaniel.autoconfig.AutoConfig;
import org.bytedeco.ffmpeg.global.avutil;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.rrtt217.HDRMod.config.HDRModConfig;

@Mixin(SaveableFramebuffer.class)
public class MixinSaveableFramebuffer {
    @Shadow
    private ImageFrame downloaded;
    @Shadow
    private GpuBuffer pbo;
    @Shadow
    public static boolean fixDepthDownload;
    @Final
    @Shadow
    private int width;
    @Final
    @Shadow
    private int height;

    @ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuDevice;createBuffer(Ljava/util/function/Supplier;IJ)Lcom/mojang/renderpearl/api/buffers/GpuBuffer;"), index = 2)
    private static long hdr_mod$modifyBufferSize(long size) {
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableFlashbackHDRVideoExport) {
            return size * 2;
        }
        return size;
    }
    @Inject(method = "startDownload", at = @At(value = "INVOKE", target = "Ljava/lang/IllegalStateException;<init>(Ljava/lang/String;)V", ordinal = 1), cancellable = true)
    private void hdr_mod$cancelDownload(GpuTexture gpuTexture, CallbackInfo ci) {
        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        if(config.enableFlashbackHDRVideoExport) {
            CommandEncoder commandEncoder = RenderSystem.getDevice().createCommandEncoder();
            try {
                fixDepthDownload = true;
                commandEncoder.copyTextureToBuffer(gpuTexture, this.pbo, 0L, 0);
                RenderSystem.queueFencedTask(() -> {
                    try (GpuBufferSlice.MappedView mappedView = this.pbo.map(true, false)) {
                        long size = 8L * this.width * this.height;
                        long dst = MemoryUtil.nmemAlloc(size);
                        MemoryUtil.memCopy(MemoryUtil.memAddress(mappedView.data()), dst, size);
                        this.downloaded = new ImageFrame(
                            dst, this.width, this.height, Math.toIntExact(size),
                            avutil.AV_PIX_FMT_RGBA64LE, null
                        );
                    }
                });
            } finally {
                fixDepthDownload = false;
            }
            ci.cancel();
        }
    }

}
