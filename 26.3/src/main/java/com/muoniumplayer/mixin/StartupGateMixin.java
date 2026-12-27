package com.muoniumplayer.mixin;

import com.muoniumplayer.core.screens.StartupScreen;
import com.muoniumplayer.render.skija.StartupRecovery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Defer the initial screen chain including Quick Play until startup is safe. */
@Mixin(net.minecraft.client.gui.Gui.class)
abstract class StartupGateMixin {
    @Inject(method = "buildInitialScreens(Lnet/minecraft/client/GameLoadCookie;)Ljava/lang/Runnable;",
            at = @At("RETURN"), cancellable = true, require = 1)
    private void muonium$gateStartup(net.minecraft.client.GameLoadCookie cookie,
                                     CallbackInfoReturnable<Runnable> callback) {
        Runnable next = callback.getReturnValue();
        if (StartupRecovery.required()) {
            callback.setReturnValue(() -> StartupScreen.open(next));
        } else if (com.muoniumplayer.MuoniumPlayerClient.deferQuickPlay()
                && cookie != null && cookie.quickPlayData().isEnabled()) {
            // Quick Play can draw a loading screen synchronously before Gnetum gathers its
            // debug element at onGameLoadFinished TAIL. schedule always enqueues, even on this thread.
            callback.setReturnValue(() -> net.minecraft.client.Minecraft.getInstance().schedule(next));
        }
    }
}
