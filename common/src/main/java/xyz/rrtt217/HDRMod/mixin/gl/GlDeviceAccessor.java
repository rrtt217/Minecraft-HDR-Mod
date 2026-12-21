package xyz.rrtt217.HDRMod.mixin.gl;

import com.mojang.renderpearl.backend.opengl.DirectStateAccess;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlDevice")
public interface GlDeviceAccessor {
    @Accessor("stateManager")
    GlStateManager getStateManager();

    @Accessor("directStateAccess")
    DirectStateAccess getDirectStateAccess();

    @Invoker("makeCurrent")
    void hdr_mod$makeCurrent(long windowHandle);

    @Invoker("ensureCurrent")
    void hdr_mod$ensureCurrent();
}
