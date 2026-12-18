package com.muoniumplayer.mixin;

import com.mojang.blaze3d.platform.Window;
import com.muoniumplayer.render.skija.DxSession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Window.class)
public class DxWindowMixin {
    @Inject(method = "close()V", at = @At("HEAD"))
    private void muonium$releaseSharedImages(CallbackInfo ci) {
        DxSession.close();
    }
}
