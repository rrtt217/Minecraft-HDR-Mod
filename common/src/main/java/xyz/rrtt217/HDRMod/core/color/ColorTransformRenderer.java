package xyz.rrtt217.HDRMod.core.color;

import com.mojang.blaze3d.pipeline.*;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import org.apache.commons.io.IOUtils;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import xyz.rrtt217.HDRMod.HDRMod;
import xyz.rrtt217.HDRMod.api.color.Enums;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static xyz.rrtt217.HDRMod.HDRMod.LOGGER;

public class ColorTransformRenderer implements AutoCloseable {
    public static RenderPipeline COLOR_TRANSFORM;
    public static RenderPipeline COLOR_TRANSFORM_PQ;
    static{
        BindGroupLayout COLOR_TRANSFORM_LAYOUT = BindGroupLayout.builder().build();
        RenderPipeline.Builder builder = RenderPipeline.builder(RenderPipeline.builder().buildSnippet()).withLocation("pipeline/color_transform").withFragmentShader(Identifier.fromNamespaceAndPath("hdr_mod", "color_transform")).withVertexShader("core/screentriangle").withBindGroupLayout(BindGroupLayouts.IN_SAMPLER).withBindGroupLayout(COLOR_TRANSFORM_LAYOUT)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withPushConstantSize(16);
        for(Enums.Primaries p : Enums.Primaries.values()) {
            builder = builder.withShaderDefine("PRIMARIES_"+p.toString(), p.getId());
        }
        for(Enums.TransferFunction tf : Enums.TransferFunction.values()) {
            builder = builder.withShaderDefine("TRANSFER_FUNCTION_"+tf.toString(), tf.getId());
        }
        COLOR_TRANSFORM = builder.withColorTargetState(new ColorTargetState(Optional.empty(), 15)).build();
        COLOR_TRANSFORM_PQ = builder.withColorTargetState(new ColorTargetState(Optional.empty(), 15)).build();
    }

    // Self-owned pipeline cache.
    private static final PipelineCache cache;
    static {
        final Map<Identifier, ShaderSource.CachedIncludeSource> includes = ShaderManager.listAllIncludes(Minecraft.getInstance().getVanillaPackResources().asResourceManager());
        ShaderSource shaderSource = new ShaderSource() {
            public @Nullable String getShader(final Identifier id, final ShaderType type) {
                Identifier location = (new FileToIdConverter("shaders", type.getExtension())).idToFile(id);
                try {
                    return Minecraft.getInstance().getVanillaPackResources().asResourceManager().getResourceOrThrow(location).readAllAsString();
                } catch (Exception exception) {
                    // small hack
                    if(id.equals(Identifier.fromNamespaceAndPath("hdr_mod","color_transform")) && type.equals(ShaderType.FRAGMENT)) {
                        ClassLoader loader = HDRMod.class.getClassLoader();
                        try(InputStream is = loader.getResourceAsStream("assets/hdr_mod/shaders/color_transform.fsh")){
                            if (is != null) {
                                return new String(IOUtils.toByteArray(is), StandardCharsets.UTF_8);
                            }
                        }
                        catch (IOException ignored) {
                        }
                    }
                    LOGGER.error("Couldn't preload shader {}", location, exception);
                    return null;

                }

            }
            @Override
            public ShaderSource.@org.jspecify.annotations.Nullable CachedIncludeSource getInclude(final Identifier id) {
                return includes.get(id);
            }

            @Override
            public void close() {
            }
        };
        cache = new PipelineCache(new PipelineBuilder(RenderSystem.getDevice()), shaderSource);
    }

    private GpuTextureView srcTextureView;
    private GpuTexture dstTexture;
    private GpuTextureView dstTextureView;
    private GpuFormat dstTextureFormat;

    public float currentUIBrightness = -1.0f;
    public float currentEotfEmulate =  -1.0f;
    public int currentPrimaries = -1;
    public int currentTransferFunction = -1;

    public ColorTransformRenderer(GpuTextureView srcTextureView, String string) {
        this.srcTextureView = srcTextureView;
        // Set a group of default Uniform/PushConstants values. You may call updateColorTransformUniforms manually to update later.
        updateColorTransformUniforms(203.0F, 0.0F, Enums.Primaries.SRGB, Enums.TransferFunction.SRGB);
        this.dstTextureFormat = GpuFormat.RGBA16_FLOAT;
        this.dstTexture = RenderSystem.getDevice().createTexture(() -> "Color Transform Destination Texture",GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT, dstTextureFormat, srcTextureView.getWidth(0), srcTextureView.getHeight(0), 1, 1);
        this.dstTextureView = RenderSystem.getDevice().createTextureView(this.dstTexture);
    }

    public ColorTransformRenderer(RenderTarget srcTarget, String string) {
        this(srcTarget.getColorTextureView(), string);
    }
    public void updateColorTransformUniforms(float UIBrightness, float EotfEmulate, Enums.Primaries Primaries, Enums.TransferFunction TransferFunction){
        updateColorTransformUniforms(UIBrightness, EotfEmulate, Primaries.getId(), TransferFunction.getId());
    }
    public void updateColorTransformUniforms(float UIBrightness, float EotfEmulate, int Primaries, int TransferFunction) {
        if(TransferFunction == Enums.TransferFunction.ST2084_PQ.getId() && this.dstTextureFormat != GpuFormat.RGBA16_UNORM) {
            this.dstTextureFormat = GpuFormat.RGBA16_UNORM;
            this.recreateTexture();
        }
        else if(TransferFunction != Enums.TransferFunction.ST2084_PQ.getId() && this.dstTextureFormat != GpuFormat.RGBA16_FLOAT) {
            this.dstTextureFormat = GpuFormat.RGBA16_FLOAT;
            this.recreateTexture();
        }
        currentUIBrightness = UIBrightness;
        currentEotfEmulate = EotfEmulate;
        currentPrimaries = Primaries;
        currentTransferFunction = TransferFunction;
    }
    public void resize(){
        if(this.dstTexture.getHeight(0) != this.srcTextureView.getHeight(0) || this.dstTexture.getWidth(0) != this.srcTextureView.getWidth(0)) {
            this.recreateTexture();
        }
    }
    public void recreateTexture(){
        if(this.dstTextureView != null) this.dstTextureView.close();
        if(this.dstTexture != null) this.dstTexture.close();
        this.dstTexture = RenderSystem.getDevice().createTexture(() -> "Color Transform Destination Texture",GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT, this.dstTextureFormat, srcTextureView.getWidth(0), srcTextureView.getHeight(0), 1, 1);
        this.dstTextureView = RenderSystem.getDevice().createTextureView(this.dstTexture);
    }
    public void render(){
        this.resize();
        // The actual renderer.
        if (srcTextureView != null) {
            try (RenderPass renderPass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Color Transform", RenderPassLayout.simple("Color Only", this.dstTextureFormat, new GpuFormat[0]), this.dstTextureView, Optional.empty())) {
                RenderSystem.bindDefaultUniforms(renderPass);

                if(this.dstTextureFormat == GpuFormat.RGBA16_UNORM) {
                    renderPass.setPipeline(Objects.requireNonNull(cache.get(new PipelineCache.Key(COLOR_TRANSFORM_PQ, renderPass.activeSubpass()))));
                }
                else {
                    renderPass.setPipeline(Objects.requireNonNull(cache.get(new PipelineCache.Key(COLOR_TRANSFORM, renderPass.activeSubpass()))));
                }
                renderPass.setUniform("InSampler", srcTextureView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));

                try (MemoryStack stack = MemoryStack.stackPush()) {
                    ByteBuffer memory = stack.malloc(16);
                    memory.putFloat(this.currentUIBrightness);
                    memory.putFloat(this.currentEotfEmulate);
                    memory.putInt(this.currentPrimaries);
                    memory.putInt(this.currentTransferFunction);
                    memory.rewind();
                    renderPass.pushConstants(memory);
                }

                renderPass.draw(3, 1, 0, 0);
            }
        } else {
            throw new IllegalStateException("colorTexture is null");
        }
    }

    public GpuTextureView getSrcTextureView(){
        return this.srcTextureView;
    }
    public void setSrcTextureView(GpuTextureView srcTextureView){
        this.srcTextureView = srcTextureView;
        this.recreateTexture();
    }
    public GpuTexture getDstTexture(){
        return this.dstTexture;
    }
    public GpuTextureView getDstTextureView(){
        return this.dstTextureView;
    }
    public void close(){
        srcTextureView = null;
        dstTextureView.close();
        dstTexture.close();
    }
}
