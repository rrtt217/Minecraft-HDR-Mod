package xyz.rrtt217.HDRMod.mixin.features;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(PipelineCache.class)
public interface PipelineCacheAccessor {
    @Accessor
    Map<PipelineCache.Key, CompiledRenderPipeline> getCache();
}
