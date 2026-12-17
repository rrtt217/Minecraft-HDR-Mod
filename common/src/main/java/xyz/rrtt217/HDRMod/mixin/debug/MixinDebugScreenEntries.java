package xyz.rrtt217.HDRMod.mixin.debug;

import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.core.Registry;
import net.minecraft.core.WritableRegistry;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.rrtt217.HDRMod.HDRMod;
import xyz.rrtt217.HDRMod.debug.HDRModDebugEntry;

@Mixin(DebugScreenEntries.class)
public class MixinDebugScreenEntries {

    @Inject(method = "bootstrap", at = @At(value = "RETURN"))
    private static void onInit(final WritableRegistry<DebugScreenEntry> registry, CallbackInfo ci) {
        Registry.register(registry, HDRMod.HDR_DEBUG, new HDRModDebugEntry());
    }
}
