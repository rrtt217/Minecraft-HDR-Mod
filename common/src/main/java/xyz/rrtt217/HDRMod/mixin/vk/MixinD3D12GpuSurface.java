package xyz.rrtt217.HDRMod.mixin.vk;

import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.backend.vulkan.D3D12GpuSurface;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.util.dx.d3d12.D3D12GraphicsCommandList;
import com.mojang.renderpearl.util.dx.d3d12.D3D12Resource;
import com.mojang.renderpearl.util.dx.dxgi.DXGISwapchain3;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkExternalImageFormatProperties;
import org.lwjgl.vulkan.VkImageFormatProperties2;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceExternalImageFormatInfo;
import org.lwjgl.vulkan.VkPhysicalDeviceImageFormatInfo2;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import windows.win32.graphics.dxgi.DXGI_SWAP_CHAIN_COLOR_SPACE_SUPPORT_FLAG;
import windows.win32.graphics.dxgi.IDXGISwapChain3;
import windows.win32.graphics.dxgi.common.DXGI_COLOR_SPACE_TYPE;
import windows.win32.graphics.dxgi.common.DXGI_FORMAT;
import xyz.rrtt217.HDRMod.HDRMod;
import xyz.rrtt217.HDRMod.api.color.Enums;
import xyz.rrtt217.HDRMod.config.HDRModConfig;
import xyz.rrtt217.HDRMod.util.color.VulkanSDLColorManagementInfoProvider;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

import static xyz.rrtt217.HDRMod.HDRMod.LOGGER;

@Mixin(D3D12GpuSurface.class)
public class MixinD3D12GpuSurface {
    @Unique
    private static final int HDR_MOD$WIDTH_ALIGNMENT = 128;

    @Unique
    private static final long HDR_MOD$COPY_TEXTURE_REGION_VTABLE_INDEX = 16L;

    @Unique
    private static final long HDR_MOD$TEXTURE_COPY_LOCATION_SIZE = 40L;

    @Unique
    private static final long HDR_MOD$D3D12_BOX_SIZE = 24L;

    @Unique
    private static final FunctionDescriptor HDR_MOD$COPY_TEXTURE_REGION_DESC = FunctionDescriptor.ofVoid(
            ValueLayout.ADDRESS,  // self (ID3D12GraphicsCommandList*)
            ValueLayout.ADDRESS,  // pDst (const D3D12_TEXTURE_COPY_LOCATION*)
            ValueLayout.JAVA_INT, // DstX
            ValueLayout.JAVA_INT, // DstY
            ValueLayout.JAVA_INT, // DstZ
            ValueLayout.ADDRESS,  // pSrc (const D3D12_TEXTURE_COPY_LOCATION*)
            ValueLayout.ADDRESS   // pSrcBox (const D3D12_BOX*)
    );

    @Shadow
    @Final
    private VulkanDevice vulkanDevice;

    @Shadow
    private @Nullable DXGISwapchain3 swapchain;

    @Shadow
    private int swapchainWidth;

    @Shadow
    private int swapchainHeight;

    @Unique
    private int hdr_mod$alignedWidth;

    @Unique
    private long hdr_mod$cachedCommandListAddr;

    @Unique
    private @Nullable MethodHandle hdr_mod$copyTextureRegion;

    @Unique
    private int hdr_mod$dxgiFormat = DXGI_FORMAT.R8G8B8A8_UNORM;

    @Unique
    private int hdr_mod$vkFormat = VK10.VK_FORMAT_R8G8B8A8_UNORM;

    @Unique
    private int hdr_mod$colorSpace = DXGI_COLOR_SPACE_TYPE.DXGI_COLOR_SPACE_RGB_FULL_G22_NONE_P709;

    @Unique
    private boolean hdr_mod$useSdr = true;

    @Inject(method = "configure", at = @At("HEAD"))
    private void hdr_mod$resolveFormatAndColorSpace(GpuSurface.Configuration config, CallbackInfo ci) {
        this.hdr_mod$alignedWidth = hdr_mod$alignUp(Math.max(1, config.width()), HDR_MOD$WIDTH_ALIGNMENT);

        HDRModConfig hdrConfig = HDRMod.configHolder.getConfig();
        VkPhysicalDevice physicalDevice = this.vulkanDevice.vkDevice().getPhysicalDevice();
        boolean preferUnorm = hdrConfig.useUNORMWindowPixelFormat;

        boolean unormSupported = hdr_mod$canImportD3D12Format(physicalDevice, VK10.VK_FORMAT_A2B10G10R10_UNORM_PACK32);
        boolean sfloatSupported = hdr_mod$canImportD3D12Format(physicalDevice, VK10.VK_FORMAT_R16G16B16A16_SFLOAT);

        if (preferUnorm && unormSupported) {
            hdr_mod$applyHdr10Selection();
        } else if (!preferUnorm && sfloatSupported) {
            hdr_mod$applyScRgbSelection();
        } else if (unormSupported) {
            LOGGER.warn("Preferred D3D12 scRGB format is not importable by Vulkan, falling back to HDR10 (R10G10B10A2_UNORM).");
            hdr_mod$applyHdr10Selection();
        } else if (sfloatSupported) {
            LOGGER.warn("Preferred D3D12 HDR10 format is not importable by Vulkan, falling back to scRGB (R16G16B16A16_FLOAT).");
            hdr_mod$applyScRgbSelection();
        } else {
            LOGGER.warn("No HDR D3D12 format is importable by Vulkan, falling back to SDR (R8G8B8A8_UNORM).");
            hdr_mod$applySdrSelection();
        }
    }

    @ModifyArg(method = "configure", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/util/dx/dxgi/DXGISwapchainDesc1;format(I)V"))
    private int hdr_mod$modifySwapChainFormat(int format) {
        return this.hdr_mod$dxgiFormat;
    }

    @ModifyArg(method = "configure", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/util/dx/d3d12/D3D12ResourceDesc;format(I)V"))
    private int hdr_mod$modifyDxTextureFormat(int format) {
        return this.hdr_mod$dxgiFormat;
    }

    @ModifyArg(method = "configure", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkImageCreateInfo;format(I)Lorg/lwjgl/vulkan/VkImageCreateInfo;"))
    private int hdr_mod$modifyVulkanImageFormat(int format) {
        return this.hdr_mod$vkFormat;
    }

    @ModifyArg(method = "configure", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/util/dx/d3d12/D3D12ResourceDesc;width(J)V"))
    private long hdr_mod$alignDxBlitTargetWidth(long width) {
        return this.hdr_mod$alignedWidth > 0 ? this.hdr_mod$alignedWidth : width;
    }

    @ModifyArg(method = "configure", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkExtent3D;set(III)Lorg/lwjgl/vulkan/VkExtent3D;"), index = 0)
    private int hdr_mod$alignVkBlitTargetWidth(int width) {
        return this.hdr_mod$alignedWidth > 0 ? this.hdr_mod$alignedWidth : width;
    }

    @Redirect(
            method = "blitFromTexture",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/renderpearl/util/dx/d3d12/D3D12GraphicsCommandList;copyResource(Lcom/mojang/renderpearl/util/dx/d3d12/D3D12Resource;Lcom/mojang/renderpearl/util/dx/d3d12/D3D12Resource;)V"
            )
    )
    private void hdr_mod$copyAlignedBlitTarget(D3D12GraphicsCommandList commandList, D3D12Resource dst, D3D12Resource src) {
        if (this.hdr_mod$alignedWidth <= 0 || this.hdr_mod$alignedWidth == this.swapchainWidth) {
            commandList.copyResource(dst, src);
            return;
        }

        MethodHandle copyTextureRegion = hdr_mod$getCopyTextureRegion(commandList);
        try (Arena arena = Arena.ofConfined()) {
            // D3D12_TEXTURE_COPY_LOCATION (Type = 0 = SUBRESOURCE_INDEX, SubresourceIndex = 0)
            MemorySegment dstLocation = arena.allocate(HDR_MOD$TEXTURE_COPY_LOCATION_SIZE, ValueLayout.ADDRESS.byteAlignment());
            dstLocation.set(ValueLayout.ADDRESS, 0L, dst.address());

            MemorySegment srcLocation = arena.allocate(HDR_MOD$TEXTURE_COPY_LOCATION_SIZE, ValueLayout.ADDRESS.byteAlignment());
            srcLocation.set(ValueLayout.ADDRESS, 0L, src.address());

            // D3D12_BOX { left, top, front, right, bottom, back }
            MemorySegment srcBox = arena.allocate(HDR_MOD$D3D12_BOX_SIZE, ValueLayout.JAVA_INT.byteAlignment());
            srcBox.set(ValueLayout.JAVA_INT, 12L, this.swapchainWidth);
            srcBox.set(ValueLayout.JAVA_INT, 16L, this.swapchainHeight);
            srcBox.set(ValueLayout.JAVA_INT, 20L, 1);

            copyTextureRegion.invokeExact(commandList.address(), dstLocation, 0, 0, 0, srcLocation, srcBox);
        } catch (Throwable t) {
            throw new RuntimeException("Failed to call ID3D12GraphicsCommandList::CopyTextureRegion", t);
        }
    }

    @Inject(method = "configure", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/util/dx/dxgi/DXGISwapchain3;setMaximumLatency(I)I", shift = At.Shift.AFTER))
    private void hdr_mod$setColorSpace(GpuSurface.Configuration config, CallbackInfo ci) {
        if (this.swapchain == null) {
            LOGGER.warn("DXGI swapchain is null after creation; skipping color space configuration.");
            hdr_mod$setupSdrProvider();
            return;
        }

        boolean colorSpaceApplied = false;
        try (var arena = Arena.ofConfined()) {
            // wrap() borrows the existing COM pointer owned by this.swapchain; do NOT call Release().
            var swapchain3 = IDXGISwapChain3.wrap(this.swapchain.address());
            var supportPtr = arena.allocate(ValueLayout.JAVA_INT);
            int checkHr = swapchain3.CheckColorSpaceSupport(this.hdr_mod$colorSpace, supportPtr);
            if (checkHr < 0) {
                LOGGER.warn("IDXGISwapChain3::CheckColorSpaceSupport failed for colorspace {} (hr=0x{}).",
                        this.hdr_mod$colorSpace, Integer.toHexString(checkHr));
            } else if ((supportPtr.get(ValueLayout.JAVA_INT, 0) & DXGI_SWAP_CHAIN_COLOR_SPACE_SUPPORT_FLAG.PRESENT) == 0) {
                LOGGER.warn("DXGI swapchain does not report present support for colorspace {}.", this.hdr_mod$colorSpace);
            } else {
                int setHr = swapchain3.SetColorSpace1(this.hdr_mod$colorSpace);
                if (setHr >= 0) {
                    colorSpaceApplied = true;
                } else {
                    LOGGER.warn("IDXGISwapChain3::SetColorSpace1 failed for colorspace {} (hr=0x{}).",
                            this.hdr_mod$colorSpace, Integer.toHexString(setHr));
                }
            }
        } catch (Throwable t) {
            LOGGER.error("Failed to configure DXGI swapchain color space.", t);
        }

        if (this.hdr_mod$useSdr || !colorSpaceApplied) {
            if (!this.hdr_mod$useSdr) {
                LOGGER.warn("Falling back to SDR color management provider because DXGI color space was not applied.");
            }
            hdr_mod$setupSdrProvider();
        } else if (this.hdr_mod$dxgiFormat == DXGI_FORMAT.R10G10B10A2_UNORM) {
            HDRMod.colorManagementInfoProvider = new VulkanSDLColorManagementInfoProvider(
                    10, Enums.Primaries.BT2020, Enums.TransferFunction.ST2084_PQ);
            LOGGER.info("Got HDR10 on Vulkan (DXGI)!");
        } else {
            HDRMod.colorManagementInfoProvider = new VulkanSDLColorManagementInfoProvider(
                    16, Enums.Primaries.SRGB, Enums.TransferFunction.EXT_LINEAR);
            LOGGER.info("Got scRGB on Vulkan (DXGI)!");
        }
    }

    @Unique
    private void hdr_mod$applyHdr10Selection() {
        this.hdr_mod$dxgiFormat = DXGI_FORMAT.R10G10B10A2_UNORM;
        this.hdr_mod$vkFormat = VK10.VK_FORMAT_A2B10G10R10_UNORM_PACK32;
        this.hdr_mod$colorSpace = DXGI_COLOR_SPACE_TYPE.DXGI_COLOR_SPACE_RGB_FULL_G2084_NONE_P2020;
        this.hdr_mod$useSdr = false;
    }

    @Unique
    private void hdr_mod$applyScRgbSelection() {
        this.hdr_mod$dxgiFormat = DXGI_FORMAT.R16G16B16A16_FLOAT;
        this.hdr_mod$vkFormat = VK10.VK_FORMAT_R16G16B16A16_SFLOAT;
        this.hdr_mod$colorSpace = DXGI_COLOR_SPACE_TYPE.DXGI_COLOR_SPACE_RGB_FULL_G10_NONE_P709;
        this.hdr_mod$useSdr = false;
    }

    @Unique
    private void hdr_mod$applySdrSelection() {
        this.hdr_mod$dxgiFormat = DXGI_FORMAT.R8G8B8A8_UNORM;
        this.hdr_mod$vkFormat = VK10.VK_FORMAT_R8G8B8A8_UNORM;
        this.hdr_mod$colorSpace = DXGI_COLOR_SPACE_TYPE.DXGI_COLOR_SPACE_RGB_FULL_G22_NONE_P709;
        this.hdr_mod$useSdr = true;
    }

    @Unique
    private void hdr_mod$setupSdrProvider() {
        HDRMod.colorManagementInfoProvider = new VulkanSDLColorManagementInfoProvider(
                8, Enums.Primaries.SRGB, Enums.TransferFunction.SRGB);
    }

    @Unique
    private static int hdr_mod$alignUp(int value, int alignment) {
        int mask = alignment - 1;
        return (value + mask) & ~mask;
    }

    @Unique
    private MethodHandle hdr_mod$getCopyTextureRegion(D3D12GraphicsCommandList commandList) {
        MemorySegment self = commandList.address();
        long rawAddr = self.address();
        if (this.hdr_mod$copyTextureRegion == null || this.hdr_mod$cachedCommandListAddr != rawAddr) {
            MemorySegment vtablePtr = self.reinterpret(ValueLayout.ADDRESS.byteSize()).get(ValueLayout.ADDRESS, 0L);
            MemorySegment fnPtr = vtablePtr
                    .reinterpret((HDR_MOD$COPY_TEXTURE_REGION_VTABLE_INDEX + 1L) * ValueLayout.ADDRESS.byteSize())
                    .getAtIndex(ValueLayout.ADDRESS, HDR_MOD$COPY_TEXTURE_REGION_VTABLE_INDEX);
            this.hdr_mod$copyTextureRegion = Linker.nativeLinker().downcallHandle(fnPtr, HDR_MOD$COPY_TEXTURE_REGION_DESC);
            this.hdr_mod$cachedCommandListAddr = rawAddr;
        }
        return this.hdr_mod$copyTextureRegion;
    }

    @Unique
    private static boolean hdr_mod$canImportD3D12Format(VkPhysicalDevice physicalDevice, int vkFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceExternalImageFormatInfo externalInfo = VkPhysicalDeviceExternalImageFormatInfo.calloc(stack)
                    .sType$Default()
                    .handleType(VK11.VK_EXTERNAL_MEMORY_HANDLE_TYPE_D3D12_RESOURCE_BIT);

            VkPhysicalDeviceImageFormatInfo2 info = VkPhysicalDeviceImageFormatInfo2.calloc(stack)
                    .sType$Default()
                    .pNext(externalInfo)
                    .format(vkFormat)
                    .type(VK10.VK_IMAGE_TYPE_2D)
                    .tiling(VK10.VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT);

            VkExternalImageFormatProperties externalProperties = VkExternalImageFormatProperties.calloc(stack)
                    .sType$Default();

            VkImageFormatProperties2 properties2 = VkImageFormatProperties2.calloc(stack)
                    .sType$Default()
                    .pNext(externalProperties);

            int result = VK12.vkGetPhysicalDeviceImageFormatProperties2(physicalDevice, info, properties2);
            if (result != VK10.VK_SUCCESS) {
                return false;
            }
            int features = externalProperties.externalMemoryProperties().externalMemoryFeatures();
            return (features & VK11.VK_EXTERNAL_MEMORY_FEATURE_IMPORTABLE_BIT) != 0;
        }
    }
}
