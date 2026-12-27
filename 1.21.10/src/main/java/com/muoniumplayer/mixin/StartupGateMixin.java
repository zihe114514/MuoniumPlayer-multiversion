package com.muoniumplayer.mixin;

import com.muoniumplayer.core.screens.StartupScreen;
import com.muoniumplayer.render.skija.StartupRecovery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Defer the initial screen chain including Quick Play until startup is safe. */
@Mixin(net.minecraft.client.Minecraft.class)
abstract class StartupGateMixin {
    @Inject(method = "buildInitialScreens(Lnet/minecraft/client/Minecraft$GameLoadCookie;)Ljava/lang/Runnable;",
            at = @At("RETURN"), cancellable = true, require = 1)
    private void muonium$gateStartup(CallbackInfoReturnable<Runnable> callback) {
        if (!StartupRecovery.required()) return;
        Runnable next = callback.getReturnValue();
        callback.setReturnValue(() -> StartupScreen.open(next));
    }
}
