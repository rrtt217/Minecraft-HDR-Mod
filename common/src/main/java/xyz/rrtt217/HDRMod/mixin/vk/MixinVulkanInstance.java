package xyz.rrtt217.HDRMod.mixin.vk;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.device.BackendCreationException;
import com.mojang.renderpearl.backend.vulkan.VulkanInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashSet;
import java.util.Set;

import static org.lwjgl.vulkan.EXTSwapchainColorspace.VK_EXT_SWAPCHAIN_COLOR_SPACE_EXTENSION_NAME;
import static xyz.rrtt217.HDRMod.HDRMod.LOGGER;

@Mixin(VulkanInstance.class)
public class MixinVulkanInstance {
    @Shadow @Final private final Set<String> enabledExtensions = new HashSet<>();
    @Inject(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/sdl/SDLVulkan;SDL_Vulkan_GetInstanceExtensions()Lorg/lwjgl/PointerBuffer;"))
    private void hdr_mod$addSwapchainColorspaceExtension(CallbackInfo ci, @Local(name = "availableExtensions") Set<String> availableExtensions) throws BackendCreationException {
        if(availableExtensions.contains(VK_EXT_SWAPCHAIN_COLOR_SPACE_EXTENSION_NAME)){
            this.enabledExtensions.add(VK_EXT_SWAPCHAIN_COLOR_SPACE_EXTENSION_NAME);
        }
        else{
            LOGGER.warn("VulkanInstance does not support swapchain colorspace extensions, HDR may not work!");
        }
    }
}
