package xyz.rrtt217.HDRMod.core.interop;

import com.mojang.blaze3d.platform.Window;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import com.sun.jna.Platform;
import io.homo.superresolution.core.graphics.opengl.GlDevice;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL30;

import org.lwjgl.opengl.GL33C;
import xyz.rrtt217.HDRMod.HDRMod;
import xyz.rrtt217.HDRMod.mixin.features.FrontendGpuDeviceAccessor;
import xyz.rrtt217.HDRMod.mixin.gl.GlDeviceAccessor;

import static org.lwjgl.opengl.GL11.GL_TEXTURE_2D;

public abstract class GLInteropResourceManager {
    public static int currentGlFbo = 0;
    static int currentGlTexture = 0;
    static int currentGlTextureWidth = 0;
    static int currentGlTextureHeight = 0;

    // These functions are shared.
    public int replaceFbo(int originalFbo) {

        Window window = Minecraft.getInstance().getWindow();
        int width = window.getWidth(), height = window.getHeight();

        lazyResourceInit(window);

        resize(width, height);

        int newTexture = getNewTexture(window.handle(), currentGlTexture);
        
        // Check if we need to update the FBO (aka. resize)
        if (currentGlFbo == 0 || newTexture != currentGlTexture) {

            if (newTexture == 0) return originalFbo;


            if (currentGlFbo == 0) currentGlFbo = GL33C.glGenFramebuffers();

            // Rebind Color Texture To FBO
            ((GlDeviceAccessor)((FrontendGpuDeviceAccessor)RenderSystem.getDevice()).getBackend()).getDirectStateAccess().bindFrameBufferTextures(currentGlFbo, newTexture, 0, 0, 0, GL30.GL_FRAMEBUFFER);

            // Validate FBO
            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                HDRMod.LOGGER.error("FBO incomplete after resize: {}", status);
            }
            currentGlTexture = newTexture;
        }
        return currentGlFbo;
    }

    public boolean shouldReplaceFbo(int originalFbo) {
        return originalFbo == 0 && Platform.isWindows();
    }

    int getNewTexture(long handle, int currentTexture) {
        return currentTexture;
    }

    public void resize(int width, int height) {

    }

    void lazyResourceInit(Window window) {}

    public boolean presentSwapchain() {
        return false;
    }
    public boolean setSwapInterval(int swapInterval) {
        return false;
    }
}