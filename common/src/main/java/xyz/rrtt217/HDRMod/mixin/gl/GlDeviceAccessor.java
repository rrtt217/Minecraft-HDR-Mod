package xyz.rrtt217.HDRMod.mixin.gl;

import com.mojang.renderpearl.backend.opengl.DirectStateAccess;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlDevice")
public interface GlDeviceAccessor {
    @Accessor
    public GlStateManager getStateManager();
    @Accessor
    public DirectStateAccess getDirectStateAccess();
}
