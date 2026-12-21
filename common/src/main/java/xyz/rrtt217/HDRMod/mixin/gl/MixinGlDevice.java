package xyz.rrtt217.HDRMod.mixin.gl;

import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.api.GpuSurfaceBackend;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xyz.rrtt217.HDRMod.core.interop.D3D11GlSurface;

import java.util.function.BooleanSupplier;

import static xyz.rrtt217.HDRMod.HDRMod.LOGGER;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlDevice")
public class MixinGlDevice {
    @Inject(method = "createSurface", at = @At("HEAD"), cancellable = true)
    private void hdr_mod$createD3D11Surface(
            long windowHandle,
            BooleanSupplier isIconified,
            boolean dxgi,
            CallbackInfoReturnable<GpuSurfaceBackend> cir
    ) {
        GpuDeviceBackend self = (GpuDeviceBackend) (Object) this;
        if (D3D11GlSurface.shouldUseD3D11Surface(self.getDeviceInfo(), dxgi)) {
            try {
                cir.setReturnValue(new D3D11GlSurface(self, windowHandle, isIconified));
                LOGGER.info("Using D3D11GlSurface (OpenGL-DXGI interop) for window presentation.");
            } catch (Throwable t) {
                LOGGER.error("Failed to create D3D11GlSurface, falling back to default OpenGL surface.", t);
            }
        }
    }
}
