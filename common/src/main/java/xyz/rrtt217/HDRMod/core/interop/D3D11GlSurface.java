package xyz.rrtt217.HDRMod.core.interop;

import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.api.device.SurfaceException;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.api.GpuSurfaceBackend;
import com.mojang.renderpearl.backend.opengl.DirectStateAccess;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import com.sun.jna.Platform;
import me.shedaniel.autoconfig.AutoConfig;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.WGLCapabilities;
import org.lwjgl.sdl.SDLVideo;
import windows.win32.graphics.direct3d11.D3D11_BIND_FLAG;
import windows.win32.graphics.dxgi.common.DXGI_FORMAT;
import xyz.rrtt217.HDRMod.HDRMod;
import xyz.rrtt217.HDRMod.api.color.Enums;
import xyz.rrtt217.HDRMod.config.HDRModConfig;
import xyz.rrtt217.HDRMod.mixin.gl.GlDeviceAccessor;
import xyz.rrtt217.HDRMod.mixin.gl.GlTextureAccessor;
import xyz.rrtt217.HDRMod.util.color.VulkanSDLColorManagementInfoProvider;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.lwjgl.opengl.WGLNVDXInterop.wglDXCloseDeviceNV;
import static org.lwjgl.opengl.WGLNVDXInterop.wglDXOpenDeviceNV;
import static org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty;
import static org.lwjgl.sdl.SDLVideo.SDL_GetWindowProperties;
import static org.lwjgl.sdl.SDLVideo.SDL_PROP_WINDOW_WIN32_HWND_POINTER;
import static xyz.rrtt217.HDRMod.HDRMod.LOGGER;
import static xyz.rrtt217.HDRMod.core.interop.InteropDXDevice.asRaw;

public class D3D11GlSurface implements GpuSurfaceBackend {
    private static final int DXGI_STATUS_OCCLUDED = 0x087A0001;

    private final GlDeviceAccessor deviceAccessor;
    private final GlStateManager stateManager;
    private final DirectStateAccess directStateAccess;
    private final long windowHandle;
    private final BooleanSupplier isIconified;

    private final InteropDXDevice dxDevice;
    private final Set<GpuSurface.PresentMode> supportedPresentModes;
    private long interopDeviceHandle;
    private int readFbo;
    private int drawFbo;

    private @Nullable SharedTexture sharedTexture;
    private int swapchainWidth;
    private int swapchainHeight;
    private GpuSurface.PresentMode presentMode = GpuSurface.PresentMode.FIFO;
    private boolean suboptimal = false;
    private boolean closed = false;

    public static boolean isWglDxInteropAvailable() {
        if (!Platform.isWindows()) {
            return false;
        }
        try {
            WGLCapabilities wglCaps = GL.getCapabilitiesWGL();
            return (wglCaps.WGL_NV_DX_interop2 || wglCaps.WGL_NV_DX_interop)
                    && wglCaps.wglDXOpenDeviceNV != 0L
                    && wglCaps.wglDXCloseDeviceNV != 0L
                    && wglCaps.wglDXRegisterObjectNV != 0L
                    && wglCaps.wglDXUnregisterObjectNV != 0L
                    && wglCaps.wglDXLockObjectsNV != 0L
                    && wglCaps.wglDXUnlockObjectsNV != 0L;
        } catch (Throwable t) {
            LOGGER.warn("Failed to query WGL_NV_DX_interop capabilities.", t);
            return false;
        }
    }

    public static boolean shouldUseD3D11Surface(DeviceInfo deviceInfo, boolean dxgiRequested) {
        if (!Platform.isWindows()) {
            return false;
        }
        HDRModConfig config = HDRMod.configHolder != null
                ? HDRMod.configHolder.getConfig()
                : AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        boolean isIntelGl = deviceInfo.vendorName().toLowerCase(Locale.ROOT).contains("intel");
        boolean applyWindowsWorkaround = isIntelGl && !config.forceDisableGlfwWorkaround;
        return dxgiRequested || config.forceActivateGlDxInterop || applyWindowsWorkaround;
    }

    public D3D11GlSurface(GpuDeviceBackend deviceBackend, long windowHandle, BooleanSupplier isIconified) {
        this.deviceAccessor = (GlDeviceAccessor) deviceBackend;
        this.stateManager = this.deviceAccessor.getStateManager();
        this.directStateAccess = this.deviceAccessor.getDirectStateAccess();
        this.windowHandle = windowHandle;
        this.isIconified = isIconified;

        this.deviceAccessor.hdr_mod$makeCurrent(this.windowHandle);

        if (!isWglDxInteropAvailable()) {
            throw new IllegalStateException("WGL_NV_DX_interop is not supported by the current OpenGL driver");
        }

        long hwnd = SDL_GetPointerProperty(SDL_GetWindowProperties(windowHandle), SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0L);
        if (hwnd == 0L) {
            throw new IllegalStateException("Failed to retrieve Win32 HWND from SDL window");
        }

        HDRModConfig config = AutoConfig.getConfigHolder(HDRModConfig.class).getConfig();
        int dxgiFormat = config.useUNORMWindowPixelFormat ? DXGI_FORMAT.R10G10B10A2_UNORM : DXGI_FORMAT.R16G16B16A16_FLOAT;

        DeviceInfo deviceInfo = deviceBackend.getDeviceInfo();

        InteropDXDevice createdDxDevice = null;
        long createdInteropDevice = 0L;
        int createdReadFbo = 0;
        int createdDrawFbo = 0;

        try {
            createdDxDevice = new InteropDXDevice(hwnd, dxgiFormat, deviceInfo.vendorName(), deviceInfo.name());
            createdInteropDevice = wglDXOpenDeviceNV(asRaw(createdDxDevice.device).address());
            if (createdInteropDevice == 0L) {
                throw new IllegalStateException("wglDXOpenDeviceNV returned null handle");
            }

            createdReadFbo = this.directStateAccess.createFrameBufferObject();
            createdDrawFbo = this.directStateAccess.createFrameBufferObject();

            this.dxDevice = createdDxDevice;
            this.interopDeviceHandle = createdInteropDevice;
            this.readFbo = createdReadFbo;
            this.drawFbo = createdDrawFbo;

            Set<GpuSurface.PresentMode> modes = createdDxDevice.isAllowTearing()
                    ? EnumSet.of(GpuSurface.PresentMode.IMMEDIATE, GpuSurface.PresentMode.MAILBOX, GpuSurface.PresentMode.FIFO)
                    : EnumSet.of(GpuSurface.PresentMode.MAILBOX, GpuSurface.PresentMode.FIFO);
            this.supportedPresentModes = Collections.unmodifiableSet(modes);
        } catch (Throwable t) {
            if (createdDrawFbo != 0) {
                this.stateManager._glDeleteFramebuffers(createdDrawFbo);
            }
            if (createdReadFbo != 0) {
                this.stateManager._glDeleteFramebuffers(createdReadFbo);
            }
            if (createdInteropDevice != 0L) {
                wglDXCloseDeviceNV(createdInteropDevice);
            }
            if (createdDxDevice != null) {
                createdDxDevice.close();
            }
            throw t;
        }
    }

    @Override
    public boolean isDXGI() {
        return true;
    }

    @Override
    public void configure(GpuSurface.Configuration config) throws SurfaceException {
        if (this.closed) {
            throw new IllegalStateException("Cannot configure a closed D3D11GlSurface");
        }
        int width = config.width();
        int height = config.height();
        if (width <= 0 || height <= 0) {
            throw new SurfaceException("Invalid surface dimensions: " + width + "x" + height);
        }

        this.deviceAccessor.hdr_mod$makeCurrent(this.windowHandle);
        this.presentMode = config.presentMode();

        if (!this.dxDevice.hasSwapChain() || this.swapchainWidth != width || this.swapchainHeight != height || this.suboptimal) {
            releaseSharedTexture();
            try {
                boolean colorSpaceApplied = this.dxDevice.configureSwapChain(width, height);
                updateColorManagementProvider(colorSpaceApplied);

                SharedTexture created = this.dxDevice.createSharedTexture(
                        this.stateManager,
                        "d3d11_gl_surface_shared",
                        D3D11_BIND_FLAG.D3D11_BIND_RENDER_TARGET | D3D11_BIND_FLAG.D3D11_BIND_SHADER_RESOURCE,
                        width,
                        height,
                        this.interopDeviceHandle
                );
                try {
                    created.lock();
                    try {
                        this.directStateAccess.bindFrameBufferTextures(this.drawFbo, created.getHandle(), 0, 0, 0, 0);
                        int prevDrawFbo = this.stateManager.getFrameBuffer(GL33C.GL_DRAW_FRAMEBUFFER);
                        this.stateManager._glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, this.drawFbo);
                        int status = GL33C.glCheckFramebufferStatus(GL33C.GL_DRAW_FRAMEBUFFER);
                        this.stateManager._glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                        if (status != GL33C.GL_FRAMEBUFFER_COMPLETE) {
                            throw new SurfaceException("D3D11 interop framebuffer incomplete: 0x" + Integer.toHexString(status));
                        }
                    } finally {
                        created.unlock();
                    }
                } catch (Throwable t) {
                    this.directStateAccess.bindFrameBufferTextures(this.drawFbo, 0, 0, 0, 0, 0);
                    created.close();
                    throw t;
                }

                this.sharedTexture = created;
                this.swapchainWidth = width;
                this.swapchainHeight = height;
                this.suboptimal = false;
            } catch (SurfaceException e) {
                throw e;
            } catch (Throwable t) {
                throw new SurfaceException("Failed to configure D3D11GlSurface (" + width + "x" + height + "): " + t.getMessage());
            }
        }
    }

    private void updateColorManagementProvider(boolean colorSpaceApplied) {
        if (!colorSpaceApplied) {
            LOGGER.warn("Falling back to SDR color management provider because DXGI color space was not applied.");
            HDRMod.colorManagementInfoProvider = new VulkanSDLColorManagementInfoProvider(
                    8, Enums.Primaries.SRGB, Enums.TransferFunction.SRGB);
        } else if (this.dxDevice.getSwapchainFormat() == DXGI_FORMAT.R10G10B10A2_UNORM) {
            HDRMod.colorManagementInfoProvider = new VulkanSDLColorManagementInfoProvider(
                    10, Enums.Primaries.BT2020, Enums.TransferFunction.ST2084_PQ);
            LOGGER.info("Got HDR10 on OpenGL (D3D11/DXGI)!");
        } else {
            HDRMod.colorManagementInfoProvider = new VulkanSDLColorManagementInfoProvider(
                    16, Enums.Primaries.SRGB, Enums.TransferFunction.EXT_LINEAR);
            LOGGER.info("Got scRGB on OpenGL (D3D11/DXGI)!");
        }
    }

    private void releaseSharedTexture() {
        if (this.sharedTexture != null) {
            if (this.drawFbo != 0) {
                this.directStateAccess.bindFrameBufferTextures(this.drawFbo, 0, 0, 0, 0, 0);
            }
            this.sharedTexture.close();
            this.sharedTexture = null;
        }
    }

    @Override
    public boolean isSuboptimal() {
        return this.suboptimal;
    }

    @Override
    public void acquireNextTexture() throws SurfaceException {
        if (this.isIconified.getAsBoolean()) {
            throw new SurfaceException("Cannot acquire minimized window");
        }
        if (!this.dxDevice.hasSwapChain() || this.sharedTexture == null) {
            throw new SurfaceException("D3D11GlSurface is not configured");
        }
        this.dxDevice.waitForSwapChainSignal();
    }

    @Override
    public void blitFromTexture(CommandEncoderBackend commandEncoder, GpuTextureView textureView) {
        if (this.sharedTexture == null || !this.dxDevice.hasSwapChain()) {
            throw new IllegalStateException("Cannot blit to an unconfigured D3D11GlSurface");
        }

        this.deviceAccessor.hdr_mod$makeCurrent(this.windowHandle);

        int srcWidth = textureView.getWidth(0);
        int srcHeight = textureView.getHeight(0);
        int destY = Math.max(0, this.swapchainHeight - srcHeight);
        int copyWidth = Math.min(this.swapchainWidth, srcWidth);
        int copyHeight = Math.min(this.swapchainHeight, srcHeight);

        this.stateManager._disableScissorTest();
        GL33C.glViewport(0, 0, srcWidth, srcHeight);
        this.stateManager._depthMask(true);
        this.stateManager._colorMask(15);

        int srcTextureId = ((GlTextureAccessor) textureView.texture()).hdr_mod$glId();

        this.sharedTexture.lock();
        try {
            this.directStateAccess.bindFrameBufferTextures(this.readFbo, srcTextureId, 0, 0, textureView.baseMipLevel(), 0);
            this.directStateAccess.blitFrameBuffers(
                    this.readFbo,
                    this.drawFbo,
                    0,
                    0,
                    copyWidth,
                    copyHeight,
                    0,
                    destY,
                    copyWidth,
                    copyHeight + destY,
                    GL33C.GL_COLOR_BUFFER_BIT,
                    GL33C.GL_NEAREST
            );
            this.directStateAccess.bindFrameBufferTextures(this.readFbo, 0, 0, 0, 0, 0);
        } finally {
            this.sharedTexture.unlock();
        }

        this.dxDevice.blitSharedTextureToSwapChain(this.sharedTexture);
    }

    @Override
    public void present() {
        if (!this.dxDevice.hasSwapChain()) {
            throw new IllegalStateException("Cannot present an unconfigured D3D11GlSurface");
        }
        int hr = this.dxDevice.present(this.presentMode);
        if (hr < 0) {
            LOGGER.warn("IDXGISwapChain::Present failed (hr=0x{}), marking surface suboptimal.", Integer.toHexString(hr));
            this.suboptimal = true;
        } else if (hr == DXGI_STATUS_OCCLUDED) {
            LOGGER.debug("DXGI swapchain present occluded.");
        }
    }

    @Override
    public Collection<GpuSurface.PresentMode> supportedPresentModes() {
        return this.supportedPresentModes;
    }

    @Override
    public void close() {
        if (this.closed) {
            return;
        }
        this.closed = true;

        try {
            this.deviceAccessor.hdr_mod$makeCurrent(this.windowHandle);
            releaseSharedTexture();

            if (this.readFbo != 0) {
                this.stateManager._glDeleteFramebuffers(this.readFbo);
                this.readFbo = 0;
            }
            if (this.drawFbo != 0) {
                this.stateManager._glDeleteFramebuffers(this.drawFbo);
                this.drawFbo = 0;
            }
            if (this.interopDeviceHandle != 0L) {
                if (!wglDXCloseDeviceNV(this.interopDeviceHandle)) {
                    LOGGER.warn("wglDXCloseDeviceNV returned false during D3D11GlSurface close");
                }
                this.interopDeviceHandle = 0L;
            }
        } finally {
            this.dxDevice.close();
            if (SDLVideo.SDL_GL_GetCurrentWindow() == this.windowHandle) {
                this.deviceAccessor.hdr_mod$makeCurrent(0L);
            }
        }
    }
}
