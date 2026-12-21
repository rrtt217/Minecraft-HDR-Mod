package xyz.rrtt217.HDRMod.core.interop;

// With a lot of reference from https://github.com/sidit77/perfect_presentation.
/*
    The MIT License (MIT)

    Copyright (c) 2025 sidit77

    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
            in the Software without restriction, including without limitation the rights
    to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
    copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in
    all copies or substantial portions of the Software.

            THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
    THE SOFTWARE.
*/

import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import com.mojang.renderpearl.util.dx.IID;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTMemoryObject;
import org.lwjgl.opengl.EXTMemoryObjectWin32;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;
import windows.win32.foundation.WAIT_EVENT;
import windows.win32.graphics.direct3d.D3D_DRIVER_TYPE;
import windows.win32.graphics.direct3d.D3D_PRIMITIVE_TOPOLOGY;
import windows.win32.graphics.direct3d.ID3DBlob;
import windows.win32.graphics.direct3d11.*;
import windows.win32.graphics.dxgi.*;
import windows.win32.graphics.dxgi.common.DXGI_ALPHA_MODE;
import windows.win32.graphics.dxgi.common.DXGI_COLOR_SPACE_TYPE;
import windows.win32.graphics.dxgi.common.DXGI_FORMAT;
import windows.win32.graphics.dxgi.common.DXGI_SAMPLE_DESC;
import windows.win32.system.com.IUnknown;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.nio.charset.StandardCharsets.UTF_16LE;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL12.*;
import static windows.win32.foundation.Apis.CloseHandle;
import static windows.win32.graphics.direct3d.fxc.Apis.D3DCompile;
import static windows.win32.graphics.direct3d11.Apis.D3D11CreateDevice;
import static windows.win32.graphics.direct3d11.Constants.D3D11_SDK_VERSION;
import static windows.win32.graphics.direct3d11.D3D11_CREATE_DEVICE_FLAG.D3D11_CREATE_DEVICE_BGRA_SUPPORT;
import static windows.win32.graphics.dxgi.Apis.CreateDXGIFactory1;
import static windows.win32.system.threading.Apis.WaitForSingleObject;
import static xyz.rrtt217.HDRMod.HDRMod.LOGGER;
import static xyz.rrtt217.HDRMod.core.interop.WinError.checkSuccessful;

public class InteropDXDevice implements AutoCloseable {
    private static final int DXGI_ADAPTER_FLAG_SOFTWARE = 2;
    private static final int DXGI_FEATURE_PRESENT_ALLOW_TEARING = 0;
    private static final long IDXGIFACTORY5_CHECK_FEATURE_SUPPORT_VTABLE_INDEX = 28L;
    private static final FunctionDescriptor CHECK_FEATURE_SUPPORT_DESC = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT
    );

    private static final int SWAP_CHAIN_BUFFER_COUNT = 3;
    private static final int SWAP_CHAIN_MAX_FRAME_LATENCY = 2;

    private final long hwnd;
    private final int swapchainFormat;
    private final boolean allowTearing;
    private final int swapChainFlags;

    private final IDXGIFactory2 factory;
    final ID3D11Device device;
    private final ID3D11DeviceContext context;

    private @Nullable IDXGISwapChain2 swapChain = null;
    private @Nullable WaitHandle waitHandle = null;
    private @Nullable ID3D11RenderTargetView renderTargetView = null;

    public InteropDXDevice(long hwnd, int dxgiFormat, @Nullable String glVendor, @Nullable String glRenderer) {
        if (hwnd == 0L) {
            throw new IllegalArgumentException("Invalid Win32 HWND (0)");
        }
        this.hwnd = hwnd;
        this.swapchainFormat = dxgiFormat;

        IDXGIFactory2 createdFactory = null;
        ID3D11Device createdDevice = null;
        ID3D11DeviceContext createdContext = null;

        try (var arena = Arena.ofConfined()) {
            createdFactory = makeResource(arena, ptr -> CreateDXGIFactory1(IDXGIFactory2.iid(), ptr), IDXGIFactory2::wrap);
            this.allowTearing = queryTearingSupport(arena, createdFactory);
            this.swapChainFlags = DXGI_SWAP_CHAIN_FLAG.FRAME_LATENCY_WAITABLE_OBJECT
                    | (this.allowTearing ? DXGI_SWAP_CHAIN_FLAG.ALLOW_TEARING : 0);

            var devicePtr = arena.allocate(ADDRESS);
            var contextPtr = arena.allocate(ADDRESS);

            IDXGIAdapter1 matchedAdapter = findMatchingAdapter(arena, createdFactory, glVendor, glRenderer);
            int hr;
            try {
                if (matchedAdapter != null) {
                    hr = D3D11CreateDevice(
                            asRaw(matchedAdapter),
                            D3D_DRIVER_TYPE.UNKNOWN,
                            NULL,
                            D3D11_CREATE_DEVICE_BGRA_SUPPORT,
                            NULL,
                            0,
                            D3D11_SDK_VERSION,
                            devicePtr,
                            NULL,
                            contextPtr
                    );
                    if (hr < 0) {
                        LOGGER.warn("Failed to create D3D11 device on matched DXGI adapter (hr=0x{}), retrying default hardware adapter.", Integer.toHexString(hr));
                        hr = createDefaultHardwareDevice(devicePtr, contextPtr);
                    }
                } else {
                    hr = createDefaultHardwareDevice(devicePtr, contextPtr);
                }
            } finally {
                if (matchedAdapter != null) {
                    matchedAdapter.Release();
                }
            }
            checkSuccessful(hr);

            createdDevice = ID3D11Device.wrap(devicePtr.get(ADDRESS, 0));
            createdContext = ID3D11DeviceContext.wrap(contextPtr.get(ADDRESS, 0));

            // Compile shaders.

            var shaderSource = arena.allocateFrom(BLIT_SHADER_SOURCE, UTF_8);

            var vertexShaderBlob = compileShaderSource(arena, shaderSource, "VsMain", "vs_5_0");
            ID3D11VertexShader vertexShader;
            try {
                final ID3D11Device dev = createdDevice;
                vertexShader = makeResource(arena, ptr -> dev.CreateVertexShader(vertexShaderBlob.GetBufferPointer(), vertexShaderBlob.GetBufferSize(), NULL, ptr), ID3D11VertexShader::wrap);
            } finally {
                vertexShaderBlob.Release();
            }

            var pixelShaderBlob = compileShaderSource(arena, shaderSource, "PsMain", "ps_5_0");
            ID3D11PixelShader pixelShader;
            try {
                final ID3D11Device dev = createdDevice;
                pixelShader = makeResource(arena, ptr -> dev.CreatePixelShader(pixelShaderBlob.GetBufferPointer(), pixelShaderBlob.GetBufferSize(), NULL, ptr), ID3D11PixelShader::wrap);
            } finally {
                pixelShaderBlob.Release();
            }

            var rasterizerStateDesc = D3D11_RASTERIZER_DESC.allocate(arena);
            D3D11_RASTERIZER_DESC.FillMode(rasterizerStateDesc, D3D11_FILL_MODE.D3D11_FILL_SOLID);
            D3D11_RASTERIZER_DESC.CullMode(rasterizerStateDesc, D3D11_CULL_MODE.D3D11_CULL_NONE);
            final ID3D11Device dev = createdDevice;
            var rasterizerState = makeResource(arena, ptr -> dev.CreateRasterizerState(rasterizerStateDesc, ptr), ID3D11RasterizerState::wrap);

            var samplerStateDesc = D3D11_SAMPLER_DESC.allocate(arena);
            D3D11_SAMPLER_DESC.Filter(samplerStateDesc, D3D11_FILTER.MIN_MAG_MIP_POINT);
            D3D11_SAMPLER_DESC.AddressU(samplerStateDesc, D3D11_TEXTURE_ADDRESS_MODE.D3D11_TEXTURE_ADDRESS_CLAMP);
            D3D11_SAMPLER_DESC.AddressV(samplerStateDesc, D3D11_TEXTURE_ADDRESS_MODE.D3D11_TEXTURE_ADDRESS_CLAMP);
            D3D11_SAMPLER_DESC.AddressW(samplerStateDesc, D3D11_TEXTURE_ADDRESS_MODE.D3D11_TEXTURE_ADDRESS_CLAMP);
            var samplerState = makeResource(arena, ptr -> dev.CreateSamplerState(samplerStateDesc, ptr), ID3D11SamplerState::wrap);

            try {
                createdContext.IASetPrimitiveTopology(D3D_PRIMITIVE_TOPOLOGY.D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
                createdContext.VSSetShader(asRaw(vertexShader), NULL, 0);
                createdContext.RSSetState(asRaw(rasterizerState));
                createdContext.PSSetShader(asRaw(pixelShader), NULL, 0);
                createdContext.PSSetSamplers(0, 1, arena.allocateFrom(ADDRESS, asRaw(samplerState)));
            } finally {
                vertexShader.Release();
                pixelShader.Release();
                rasterizerState.Release();
                samplerState.Release();
            }

            this.factory = createdFactory;
            this.device = createdDevice;
            this.context = createdContext;
        } catch (Throwable t) {
            if (createdContext != null) createdContext.Release();
            if (createdDevice != null) createdDevice.Release();
            if (createdFactory != null) createdFactory.Release();
            throw t;
        }
    }

    private static int createDefaultHardwareDevice(MemorySegment devicePtr, MemorySegment contextPtr) {
        return D3D11CreateDevice(
                NULL,
                D3D_DRIVER_TYPE.HARDWARE,
                NULL,
                D3D11_CREATE_DEVICE_BGRA_SUPPORT,
                NULL,
                0,
                D3D11_SDK_VERSION,
                devicePtr,
                NULL,
                contextPtr
        );
    }

    private static @Nullable IDXGIAdapter1 findMatchingAdapter(
            Arena arena,
            IDXGIFactory2 factory,
            @Nullable String glVendor,
            @Nullable String glRenderer
    ) {
        byte[] glLuid = queryGlDeviceLuid();
        String normRenderer = normalizeGpuName(glRenderer);
        String normVendor = normalizeGpuName(glVendor);

        IDXGIAdapter1 bestAdapter = null;
        int bestScore = 0;

        var adapterPtr = arena.allocate(ADDRESS);
        var desc = DXGI_ADAPTER_DESC1.allocate(arena);
        for (int index = 0; ; index++) {
            int hr = factory.EnumAdapters1(index, adapterPtr);
            if (hr < 0) {
                break;
            }

            IDXGIAdapter1 adapter = IDXGIAdapter1.wrap(adapterPtr.get(ADDRESS, 0));
            if (adapter.GetDesc1(desc) < 0) {
                adapter.Release();
                continue;
            }

            int flags = DXGI_ADAPTER_DESC1.Flags(desc);
            if ((flags & DXGI_ADAPTER_FLAG_SOFTWARE) != 0) {
                adapter.Release();
                continue;
            }

            // Tier 1: Exact LUID match via GL_EXT_memory_object_win32 (vendor-agnostic, handles multi-GPU of same vendor)
            if (glLuid != null) {
                byte[] adapterLuid = DXGI_ADAPTER_DESC1.AdapterLuid(desc).toArray(ValueLayout.JAVA_BYTE);
                if (Arrays.equals(glLuid, adapterLuid)) {
                    if (bestAdapter != null) {
                        bestAdapter.Release();
                    }
                    return adapter;
                }
            }

            // Tier 2: Vendor-agnostic DXGI adapter Description vs GL_RENDERER / GL_VENDOR matching
            String adapterDesc = DXGI_ADAPTER_DESC1.Description(desc).getString(0L, UTF_16LE);
            int score = scoreAdapterName(normalizeGpuName(adapterDesc), normRenderer, normVendor);
            if (score > bestScore) {
                if (bestAdapter != null) {
                    bestAdapter.Release();
                }
                bestAdapter = adapter;
                bestScore = score;
            } else {
                adapter.Release();
            }
        }

        return bestAdapter;
    }

    private static byte @Nullable [] queryGlDeviceLuid() {
        try {
            GLCapabilities caps = GL.getCapabilities();
            if (!caps.GL_EXT_memory_object || !caps.GL_EXT_memory_object_win32) {
                return null;
            }
            GlStateManager.clearGlErrors();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer luidBuf = stack.calloc(EXTMemoryObjectWin32.GL_LUID_SIZE_EXT);
                EXTMemoryObject.glGetUnsignedBytevEXT(EXTMemoryObjectWin32.GL_DEVICE_LUID_EXT, luidBuf);
                if (GL33C.glGetError() != GL33C.GL_NO_ERROR) {
                    return null;
                }
                byte[] luid = new byte[EXTMemoryObjectWin32.GL_LUID_SIZE_EXT];
                boolean nonZero = false;
                for (int i = 0; i < luid.length; i++) {
                    luid[i] = luidBuf.get(i);
                    if (luid[i] != 0) {
                        nonZero = true;
                    }
                }
                return nonZero ? luid : null;
            }
        } catch (Throwable t) {
            LOGGER.debug("Unable to query GL_DEVICE_LUID_EXT, falling back to adapter description matching.", t);
            return null;
        }
    }

    private static String normalizeGpuName(@Nullable String name) {
        if (name == null || name.isBlank()) {
            return "";
        }
        String s = name.toLowerCase(Locale.ROOT);
        s = s.replace("(r)", " ")
                .replace("(tm)", " ")
                .replace("(c)", " ")
                .replace("/pcie/sse2", " ")
                .replace("/sse2", " ")
                .replace("opengl engine", " ");
        return s.replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static int scoreAdapterName(String normAdapterDesc, String normRenderer, String normVendor) {
        if (normAdapterDesc.isEmpty()) {
            return 0;
        }
        if (!normRenderer.isEmpty()) {
            if (normAdapterDesc.equals(normRenderer)) {
                return 10_000;
            }
            if (normRenderer.contains(normAdapterDesc) || normAdapterDesc.contains(normRenderer)) {
                return 5_000 + Math.min(normAdapterDesc.length(), normRenderer.length());
            }
        }

        Set<String> adapterTokens = new HashSet<>(Arrays.asList(normAdapterDesc.split(" ")));
        int score = 0;
        if (!normRenderer.isEmpty()) {
            for (String token : normRenderer.split(" ")) {
                if (token.length() >= 2 && adapterTokens.contains(token)) {
                    score += 20;
                }
            }
        }
        if (!normVendor.isEmpty()) {
            for (String token : normVendor.split(" ")) {
                if (token.length() >= 2 && adapterTokens.contains(token)) {
                    score += 5;
                }
            }
        }
        return score;
    }

    private static boolean queryTearingSupport(Arena arena, IDXGIFactory2 factory) {
        MemorySegment factory5Ptr = arena.allocate(ADDRESS);
        MemorySegment iidFactory5 = IID.IDXGIFactory5.allocate(arena);
        int qiHr = factory.QueryInterface(iidFactory5, factory5Ptr);
        if (qiHr < 0) {
            return false;
        }

        MemorySegment factory5Raw = factory5Ptr.get(ADDRESS, 0);
        IUnknown factory5 = IUnknown.wrap(factory5Raw);
        try {
            MemorySegment vtablePtr = factory5Raw.reinterpret(ADDRESS.byteSize()).get(ADDRESS, 0);
            MemorySegment fnPtr = vtablePtr
                    .reinterpret((IDXGIFACTORY5_CHECK_FEATURE_SUPPORT_VTABLE_INDEX + 1L) * ADDRESS.byteSize())
                    .getAtIndex(ADDRESS, IDXGIFACTORY5_CHECK_FEATURE_SUPPORT_VTABLE_INDEX);
            MethodHandle checkFeatureSupport = Linker.nativeLinker().downcallHandle(fnPtr, CHECK_FEATURE_SUPPORT_DESC);
            MemorySegment allowTearingPtr = arena.allocate(ValueLayout.JAVA_INT);
            int hr = (int) checkFeatureSupport.invokeExact(
                    factory5Raw,
                    DXGI_FEATURE_PRESENT_ALLOW_TEARING,
                    allowTearingPtr,
                    (int) ValueLayout.JAVA_INT.byteSize()
            );
            return hr >= 0 && allowTearingPtr.get(ValueLayout.JAVA_INT, 0) != 0;
        } catch (Throwable t) {
            LOGGER.warn("Failed to query DXGI tearing support, assuming unsupported.", t);
            return false;
        } finally {
            factory5.Release();
        }
    }

    static MemorySegment asRaw(IUnknown obj) {
        if (obj instanceof IUnknown.$DOWNCALL downcall) {
            return downcall.comObject;
        }
        throw new IllegalArgumentException("Not a native IUnknown object");
    }

    private static ID3DBlob compileShaderSource(Arena arena, MemorySegment source, String entryPoint, String target) {
        var shaderBlobPtr = arena.allocate(ADDRESS);
        var errorBlobPtr = arena.allocateFrom(ADDRESS, NULL);
        var hr = D3DCompile(
                source,
                source.byteSize(),
                NULL, NULL, NULL,
                arena.allocateFrom(entryPoint, UTF_8),
                arena.allocateFrom(target, UTF_8),
                0, 0,
                shaderBlobPtr, errorBlobPtr);
        if (hr != 0) {
            MemorySegment errorBlobRaw = errorBlobPtr.get(ADDRESS, 0);
            if (!errorBlobRaw.equals(NULL)) {
                var buffer = ID3DBlob.wrap(errorBlobRaw);
                try {
                    var content = buffer.GetBufferPointer().reinterpret(buffer.GetBufferSize()).toArray(ValueLayout.JAVA_BYTE);
                    throw new RuntimeException("Failed to compile shader: " + new String(content, UTF_8));
                } finally {
                    buffer.Release();
                }
            }
            checkSuccessful(hr);
        }
        return ID3DBlob.wrap(shaderBlobPtr.get(ADDRESS, 0));
    }

    private static <T extends IUnknown> T makeResource(Arena arena, Function<MemorySegment, Integer> factory, Function<MemorySegment, T> wrapper) {
        var ptr = arena.allocate(ADDRESS);
        var hr = factory.apply(ptr);
        checkSuccessful(hr);
        return wrapper.apply(ptr.get(ADDRESS, 0));
    }

    public <T extends IUnknown> T comCast(Arena arena, IUnknown resource, Class<T> clazz) {
        try {
            Method iidMethod = clazz.getMethod("iid");
            MemorySegment iid = (MemorySegment) iidMethod.invoke(null);

            Method wrapMethod = clazz.getMethod("wrap", MemorySegment.class);

            var ptr = arena.allocate(ADDRESS);
            checkSuccessful(resource.QueryInterface(iid, ptr));
            return clazz.cast(wrapMethod.invoke(null, ptr.get(ADDRESS, 0)));
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new RuntimeException(e);
        }
    }

    public boolean isAllowTearing() {
        return allowTearing;
    }

    public int getSwapchainFormat() {
        return swapchainFormat;
    }

    public boolean hasSwapChain() {
        return swapChain != null;
    }

    public void waitForSwapChainSignal() {
        if (waitHandle != null) {
            waitHandle.waitForSignal();
        }
    }

    public int present(GpuSurface.PresentMode presentMode) {
        if (swapChain == null) {
            throw new IllegalStateException("Swapchain not configured");
        }
        return switch (presentMode) {
            case IMMEDIATE -> swapChain.Present(0, allowTearing ? DXGI_PRESENT.ALLOW_TEARING : 0);
            case MAILBOX -> swapChain.Present(0, 0);
            case FIFO, FIFO_RELAXED -> swapChain.Present(1, 0);
        };
    }

    public boolean configureSwapChain(int width, int height) {
        unbindPipelineViews();
        if (renderTargetView != null) {
            renderTargetView.Release();
            renderTargetView = null;
        }
        context.Flush();

        if (swapChain == null) {
            try (var arena = Arena.ofConfined()) {
                var swapChainDesc = DXGI_SWAP_CHAIN_DESC1.allocate(arena);
                DXGI_SWAP_CHAIN_DESC1.Width(swapChainDesc, width);
                DXGI_SWAP_CHAIN_DESC1.Height(swapChainDesc, height);
                DXGI_SWAP_CHAIN_DESC1.Format(swapChainDesc, swapchainFormat);
                DXGI_SAMPLE_DESC.Count(DXGI_SWAP_CHAIN_DESC1.SampleDesc(swapChainDesc), 1);
                DXGI_SAMPLE_DESC.Quality(DXGI_SWAP_CHAIN_DESC1.SampleDesc(swapChainDesc), 0);
                DXGI_SWAP_CHAIN_DESC1.BufferUsage(swapChainDesc, DXGI_USAGE.RENDER_TARGET_OUTPUT);
                DXGI_SWAP_CHAIN_DESC1.BufferCount(swapChainDesc, SWAP_CHAIN_BUFFER_COUNT);
                DXGI_SWAP_CHAIN_DESC1.Scaling(swapChainDesc, DXGI_SCALING.NONE);
                DXGI_SWAP_CHAIN_DESC1.SwapEffect(swapChainDesc, DXGI_SWAP_EFFECT.FLIP_DISCARD);
                DXGI_SWAP_CHAIN_DESC1.AlphaMode(swapChainDesc, DXGI_ALPHA_MODE.UNSPECIFIED);
                DXGI_SWAP_CHAIN_DESC1.Flags(swapChainDesc, swapChainFlags);

                var swapChain1 = makeResource(arena,
                        ptr -> factory.CreateSwapChainForHwnd(
                                asRaw(device),
                                MemorySegment.ofAddress(hwnd),
                                swapChainDesc,
                                NULL,
                                NULL,
                                ptr),
                        IDXGISwapChain1::wrap);

                try {
                    swapChain = comCast(arena, swapChain1, IDXGISwapChain2.class);
                } finally {
                    swapChain1.Release();
                }

                checkSuccessful(factory.MakeWindowAssociation(
                        MemorySegment.ofAddress(hwnd),
                        DXGI_MWA_FLAGS.DXGI_MWA_NO_ALT_ENTER | DXGI_MWA_FLAGS.DXGI_MWA_NO_WINDOW_CHANGES));

                checkSuccessful(swapChain.SetMaximumFrameLatency(SWAP_CHAIN_MAX_FRAME_LATENCY));
                waitHandle = new WaitHandle(swapChain.GetFrameLatencyWaitableObject());
            }
        } else {
            checkSuccessful(swapChain.ResizeBuffers(0, width, height, DXGI_FORMAT.UNKNOWN, swapChainFlags));
        }

        return configureSwapchainColorSpace();
    }

    private void unbindPipelineViews() {
        try (var arena = Arena.ofConfined()) {
            MemorySegment nullArray = arena.allocateFrom(ADDRESS, NULL);
            context.OMSetRenderTargets(0, NULL, NULL);
            context.PSSetShaderResources(0, 1, nullArray);
        }
    }

    private boolean configureSwapchainColorSpace() {
        if (swapChain == null) {
            return false;
        }
        int colorSpace;
        if (swapchainFormat == DXGI_FORMAT.R16G16B16A16_FLOAT) {
            colorSpace = DXGI_COLOR_SPACE_TYPE.DXGI_COLOR_SPACE_RGB_FULL_G10_NONE_P709;
        } else if (swapchainFormat == DXGI_FORMAT.R10G10B10A2_UNORM) {
            colorSpace = DXGI_COLOR_SPACE_TYPE.DXGI_COLOR_SPACE_RGB_FULL_G2084_NONE_P2020;
        } else {
            colorSpace = DXGI_COLOR_SPACE_TYPE.DXGI_COLOR_SPACE_RGB_FULL_G22_NONE_P709;
        }

        try (var arena = Arena.ofConfined()) {
            var swapchain3 = comCast(arena, swapChain, IDXGISwapChain3.class);
            try {
                var supportPtr = arena.allocate(ValueLayout.JAVA_INT);
                var hr = swapchain3.CheckColorSpaceSupport(colorSpace, supportPtr);
                if (hr < 0) {
                    LOGGER.warn("IDXGISwapChain3::CheckColorSpaceSupport failed for colorspace {} (hr=0x{}).",
                            colorSpace, Integer.toHexString(hr));
                    return false;
                }
                if ((supportPtr.get(ValueLayout.JAVA_INT, 0) & DXGI_SWAP_CHAIN_COLOR_SPACE_SUPPORT_FLAG.PRESENT) == 0) {
                    LOGGER.warn("DXGI swapchain does not report present support for colorspace {}.", colorSpace);
                    return false;
                }
                int setHr = swapchain3.SetColorSpace1(colorSpace);
                if (setHr < 0) {
                    LOGGER.warn("IDXGISwapChain3::SetColorSpace1 failed for colorspace {} (hr=0x{}).",
                            colorSpace, Integer.toHexString(setHr));
                    return false;
                }
                return true;
            } finally {
                swapchain3.Release();
            }
        } catch (Throwable t) {
            LOGGER.error("Failed to configure DXGI swapchain color space.", t);
            return false;
        }
    }

    public void blitSharedTextureToSwapChain(SharedTexture texture) {
        if (swapChain == null) {
            throw new IllegalStateException("Swapchain not configured");
        }
        try (var arena = Arena.ofConfined()) {
            if (renderTargetView == null) {
                var backBuffer = makeResource(arena, ptr -> swapChain.GetBuffer(0, ID3D11Texture2D.iid(), ptr), ID3D11Texture2D::wrap);
                try {
                    renderTargetView = makeResource(arena, ptr -> device.CreateRenderTargetView(asRaw(backBuffer), NULL, ptr), ID3D11RenderTargetView::wrap);

                    var backBufferDesc = D3D11_TEXTURE2D_DESC.allocate(arena);
                    backBuffer.GetDesc(backBufferDesc);

                    var viewPort = D3D11_VIEWPORT.allocate(arena);
                    D3D11_VIEWPORT.Width(viewPort, D3D11_TEXTURE2D_DESC.Width(backBufferDesc));
                    D3D11_VIEWPORT.Height(viewPort, D3D11_TEXTURE2D_DESC.Height(backBufferDesc));
                    D3D11_VIEWPORT.MaxDepth(viewPort, 1.0f);

                    context.RSSetViewports(1, viewPort);
                } finally {
                    backBuffer.Release();
                }
            }

            MemorySegment srvArray = arena.allocateFrom(ADDRESS, MemorySegment.ofAddress(texture.getDxTextureViewHandle()));
            MemorySegment rtvArray = arena.allocateFrom(ADDRESS, asRaw(renderTargetView));
            MemorySegment nullArray = arena.allocateFrom(ADDRESS, NULL);

            context.PSSetShaderResources(0, 1, srvArray);
            context.OMSetRenderTargets(1, rtvArray, NULL);
            context.Draw(3, 0);
            context.PSSetShaderResources(0, 1, nullArray);
        }
    }

    public SharedTexture createSharedTexture(
            GlStateManager stateManager,
            @Nullable String debugName,
            int dxUsage,
            int width,
            int height,
            long interopDeviceHandle
    ) {
        ID3D11Texture2D texture = null;
        ID3D11ShaderResourceView textureView = null;
        int texId = 0;

        try (var arena = Arena.ofConfined()) {
            var textureDesc = D3D11_TEXTURE2D_DESC.allocate(arena);
            D3D11_TEXTURE2D_DESC.Width(textureDesc, width);
            D3D11_TEXTURE2D_DESC.Height(textureDesc, height);
            D3D11_TEXTURE2D_DESC.MipLevels(textureDesc, 1);
            D3D11_TEXTURE2D_DESC.ArraySize(textureDesc, 1);
            D3D11_TEXTURE2D_DESC.Format(textureDesc, this.swapchainFormat);
            DXGI_SAMPLE_DESC.Count(D3D11_TEXTURE2D_DESC.SampleDesc(textureDesc), 1);
            DXGI_SAMPLE_DESC.Quality(D3D11_TEXTURE2D_DESC.SampleDesc(textureDesc), 0);
            D3D11_TEXTURE2D_DESC.Usage(textureDesc, D3D11_USAGE.DEFAULT);
            D3D11_TEXTURE2D_DESC.BindFlags(textureDesc, dxUsage);
            D3D11_TEXTURE2D_DESC.CPUAccessFlags(textureDesc, 0);
            D3D11_TEXTURE2D_DESC.MiscFlags(textureDesc, 0);

            texture = makeResource(arena, ptr -> device.CreateTexture2D(textureDesc, NULL, ptr), ID3D11Texture2D::wrap);
            final ID3D11Texture2D createdTex = texture;
            textureView = makeResource(arena, ptr -> device.CreateShaderResourceView(asRaw(createdTex), NULL, ptr), ID3D11ShaderResourceView::wrap);

            GlStateManager.clearGlErrors();
            texId = stateManager._genTexture();
            stateManager._bindTexture(texId);
            GL33C.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 0);
            GL33C.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_LOD, 0);
            GL33C.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LOD, 0);

            int err = GL33C.glGetError();
            if (err != 0) {
                throw new IllegalStateException("OpenGL error while creating shared texture (" + debugName + "): " + err);
            }

            SharedTexture shared = new SharedTexture(
                    stateManager,
                    interopDeviceHandle,
                    texId,
                    asRaw(texture).address(),
                    asRaw(textureView).address()
            );
            // Ownership of texture, textureView, and texId has transferred to SharedTexture.
            texture = null;
            textureView = null;
            texId = 0;
            return shared;
        } finally {
            if (textureView != null) {
                textureView.Release();
            }
            if (texture != null) {
                texture.Release();
            }
            if (texId != 0) {
                stateManager._deleteTexture(texId);
            }
        }
    }

    @Override
    public void close() {
        unbindPipelineViews();
        context.ClearState();
        context.Flush();

        if (renderTargetView != null) {
            renderTargetView.Release();
            renderTargetView = null;
        }

        if (waitHandle != null) {
            waitHandle.close();
            waitHandle = null;
        }

        if (swapChain != null) {
            swapChain.Release();
            swapChain = null;
        }

        context.Release();
        device.Release();
        factory.Release();
    }

    private record WaitHandle(MemorySegment handle) implements AutoCloseable {

        public void waitForSignal() {
            try (var arena = Arena.ofConfined()) {
                var errorState = arena.allocate(Linker.Option.captureStateLayout());
                var result = WaitForSingleObject(errorState, handle, 1000);

                switch (result) {
                    case WAIT_EVENT.WAIT_OBJECT_0 -> {}
                    case WAIT_EVENT.WAIT_ABANDONED -> LOGGER.warn("Swap chain wait abandoned unexpectedly");
                    case WAIT_EVENT.WAIT_TIMEOUT -> LOGGER.warn("Swap chain wait timed out");
                    case WAIT_EVENT.WAIT_FAILED -> checkSuccessful(errorState);
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to wait for swap chain signal", e);
            }
        }

        @Override
        public void close() {
            try (var arena = Arena.ofConfined()) {
                var errorState = arena.allocate(Linker.Option.captureStateLayout());
                var result = CloseHandle(errorState, handle);
                if (result == 0) {
                    checkSuccessful(errorState);
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to close wait handle", e);
            }
        }
    }

    private static final String BLIT_SHADER_SOURCE = """
            struct VSOut
            {
                float4 pos : SV_Position;
                float2 uv  : TEXCOORD0;
            };

            VSOut VsMain(uint id : SV_VertexID)
            {
                VSOut o;
                o.pos = float4(id >> 1, id & 1, 0, 0.5) * 4 - 1;
                o.uv  = float2(id >> 1, id & 1) * 2;

                return o;
            }

            Texture2D srcTex : register(t0);
            SamplerState samp : register(s0);

            float4 PsMain(VSOut i) : SV_Target
            {
                return srcTex.Sample(samp, i.uv);
            }
            """;
}
