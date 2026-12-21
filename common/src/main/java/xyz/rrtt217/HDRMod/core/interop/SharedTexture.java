package xyz.rrtt217.HDRMod.core.interop;

import com.mojang.renderpearl.backend.opengl.GlStateManager;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.WindowsUtil;
import windows.win32.graphics.direct3d11.ID3D11ShaderResourceView;
import windows.win32.graphics.direct3d11.ID3D11Texture2D;

import java.lang.foreign.MemorySegment;
import java.nio.IntBuffer;

import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.WGLNVDXInterop.*;
import static org.lwjgl.system.windows.WinBase.GetLastError;
import static xyz.rrtt217.HDRMod.HDRMod.LOGGER;

public class SharedTexture implements AutoCloseable {
    private final GlStateManager stateManager;
    private final long interopDeviceHandle;
    private int glTexture;
    private long interopObjectHandle;
    private long dxTextureHandle;
    private long dxTextureViewHandle;
    private boolean textureLocked = false;

    public SharedTexture(
            GlStateManager stateManager,
            long interopDeviceHandle,
            int glTexture,
            long dxTextureHandle,
            long dxTextureViewHandle
    ) {
        if (interopDeviceHandle == 0L || glTexture == 0 || dxTextureHandle == 0L || dxTextureViewHandle == 0L) {
            throw new IllegalArgumentException(
                    "Invalid shared texture handles: device=" + interopDeviceHandle
                            + ", glTexture=" + glTexture
                            + ", dxTexture=" + dxTextureHandle
                            + ", dxView=" + dxTextureViewHandle
            );
        }
        this.stateManager = stateManager;
        this.interopDeviceHandle = interopDeviceHandle;
        this.glTexture = glTexture;
        this.dxTextureHandle = dxTextureHandle;
        this.dxTextureViewHandle = dxTextureViewHandle;
        register();
    }

    public void lock() {
        if (textureLocked) {
            return;
        }
        if (interopObjectHandle == 0L) {
            throw new IllegalStateException("Cannot lock an unregistered shared texture");
        }
        try (var memStack = MemoryStack.stackPush()) {
            if (!wglDXLockObjectsNV(interopDeviceHandle, memStack.callocPointer(1).put(0, interopObjectHandle))) {
                IntBuffer pi = memStack.ints(GetLastError());
                WindowsUtil.windowsThrowException("Failed to lock shared texture", pi);
            }
        }
        textureLocked = true;
    }

    public void unlock() {
        if (!textureLocked) {
            return;
        }
        if (interopObjectHandle == 0L) {
            textureLocked = false;
            return;
        }
        try (var memStack = MemoryStack.stackPush()) {
            if (!wglDXUnlockObjectsNV(interopDeviceHandle, memStack.callocPointer(1).put(0, interopObjectHandle))) {
                IntBuffer pi = memStack.ints(GetLastError());
                WindowsUtil.windowsThrowException("Failed to unlock shared texture", pi);
            }
        }
        textureLocked = false;
    }

    private void register() {
        if (interopObjectHandle != 0L) {
            LOGGER.warn("Shared texture already registered");
            return;
        }
        interopObjectHandle = wglDXRegisterObjectNV(
                interopDeviceHandle,
                dxTextureHandle,
                glTexture,
                GL_TEXTURE_2D,
                WGL_ACCESS_READ_WRITE_NV
        );
        if (interopObjectHandle == 0L) {
            try (var memStack = MemoryStack.stackPush()) {
                IntBuffer pi = memStack.ints(GetLastError());
                WindowsUtil.windowsThrowException("Failed to register the shared texture", pi);
            }
        }
    }

    private void unregister() {
        if (interopObjectHandle == 0L) {
            return;
        }
        long handle = interopObjectHandle;
        interopObjectHandle = 0L;
        if (!wglDXUnregisterObjectNV(interopDeviceHandle, handle)) {
            try (var memStack = MemoryStack.stackPush()) {
                IntBuffer pi = memStack.ints(GetLastError());
                WindowsUtil.windowsThrowException("Failed to unregister the shared texture", pi);
            }
        }
    }

    public int getHandle() {
        return glTexture;
    }

    public long getDxTextureViewHandle() {
        return dxTextureViewHandle;
    }

    @Override
    public void close() {
        try {
            unlock();
        } catch (Throwable t) {
            LOGGER.warn("Failed to unlock shared texture during close", t);
            textureLocked = false;
        }

        try {
            unregister();
        } catch (Throwable t) {
            LOGGER.warn("Failed to unregister shared texture during close", t);
        }

        if (dxTextureViewHandle != 0L) {
            ID3D11ShaderResourceView.wrap(MemorySegment.ofAddress(dxTextureViewHandle)).Release();
            dxTextureViewHandle = 0L;
        }
        if (dxTextureHandle != 0L) {
            ID3D11Texture2D.wrap(MemorySegment.ofAddress(dxTextureHandle)).Release();
            dxTextureHandle = 0L;
        }
        if (glTexture != 0) {
            stateManager._deleteTexture(glTexture);
            glTexture = 0;
        }
    }
}
