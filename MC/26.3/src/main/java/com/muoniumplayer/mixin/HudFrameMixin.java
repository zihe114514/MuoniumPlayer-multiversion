package com.muoniumplayer.mixin;

import com.muoniumplayer.MuoniumPlayerClient;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A cached HUD element can be skipped, and the HUD implementation itself can be replayed. */
@Mixin(Gui.class)
abstract class HudFrameMixin {
    private static final String EXTRACT = "extractRenderState(Lnet/minecraft/client/DeltaTracker;ZZ)V";
    private static final String HUD = "Lnet/minecraft/client/gui/Hud;extractRenderState("
            + "Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V";

    @Inject(method = EXTRACT, at = @At(value = "INVOKE", target = HUD), require = 1)
    private void muonium$beforeHud(CallbackInfo ci) {
        MuoniumPlayerClient.getInstance().setHudLayersCanceled(false);
    }

    @Inject(method = EXTRACT, at = @At(value = "INVOKE", target = HUD, shift = At.Shift.AFTER), require = 1)
    private void muonium$afterHud(CallbackInfo ci) {
        MuoniumPlayerClient.getInstance().onHudRender();
    }
}
