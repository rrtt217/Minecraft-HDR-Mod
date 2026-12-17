package xyz.rrtt217.HDRMod.mixin.init;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static xyz.rrtt217.HDRMod.HDRMod.*;

@Mixin(Minecraft.class)
public class MixinMinecraft {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void hdr_mod$setupMinecraft(CallbackInfo ci) {
        minecraft = Minecraft.getInstance();
    }
}
