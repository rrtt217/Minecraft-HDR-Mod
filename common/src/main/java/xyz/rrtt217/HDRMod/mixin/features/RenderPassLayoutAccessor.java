package xyz.rrtt217.HDRMod.mixin.features;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(RenderPassLayout.class) // 替换为实际的 layout 类型
public interface RenderPassLayoutAccessor {
    @Accessor("attachmentFormats")
    @Mutable
    void setAttachmentFormats(List<GpuFormat> gpuFormats);
}