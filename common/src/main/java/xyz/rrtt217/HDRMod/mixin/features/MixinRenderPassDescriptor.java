package xyz.rrtt217.HDRMod.mixin.features;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(RenderPassDescriptor.Builder.class)
public class MixinRenderPassDescriptor {
    @Mutable
    @Final
    @Shadow
    private final RenderPassLayout layout;

    @Shadow
    private final List<RenderPassDescriptor.Attachment> attachments = new ReferenceArrayList<>();

    public MixinRenderPassDescriptor(RenderPassLayout layout) {
        this.layout = layout;
    }

    @Inject(method = "withAttachment(Lcom/mojang/renderpearl/api/commands/RenderPassDescriptor$Attachment;)V", at = @At(value = "INVOKE", target = "Ljava/lang/IllegalArgumentException;<init>(Ljava/lang/String;)V", ordinal = 0, shift = At.Shift.BEFORE), cancellable = true)
    private void redirectAttachment(RenderPassDescriptor.Attachment attachment, CallbackInfo ci, @Local(name = "attachmentIndex") int attachmentIndex) {
        if(!(this.layout.attachmentFormats() instanceof ArrayList<GpuFormat>)) {
            List<GpuFormat> formats = new ArrayList<>(this.layout.attachmentFormats());
            formats.set(attachmentIndex, attachment.textureView().texture().getFormat());
            ((RenderPassLayoutAccessor) (Object) this.layout).setAttachmentFormats(List.copyOf(formats));
        }
        else{
            this.layout.attachmentFormats().set(attachmentIndex, attachment.textureView().texture().getFormat());
        }
        this.attachments.add(attachment);
        ci.cancel();
    }
}
