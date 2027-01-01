package com.muoniumplayer.loader.forge.startup;

import com.muoniumplayer.core.screens.StartupScreen;
import com.muoniumplayer.render.skija.StartupRecovery;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class StartupGateMixin {
    @Inject(remap = false, method = {
            "setInitialScreen(Lcom/mojang/realmsclient/client/RealmsClient;Lnet/minecraft/server/packs/resources/ReloadInstance;Lnet/minecraft/client/main/GameConfig$QuickPlayData;)V",
            "m_278684_(Lcom/mojang/realmsclient/client/RealmsClient;Lnet/minecraft/server/packs/resources/ReloadInstance;Lnet/minecraft/client/main/GameConfig$QuickPlayData;)V"},
            at = @At("HEAD"), cancellable = true, require = 1)
    private void muonium$gateStartup(CallbackInfo callback) {
        if (!StartupRecovery.required()) return;
        callback.cancel();
        StartupScreen.open(() -> Minecraft.getInstance().setScreen(new TitleScreen()));
    }
}
