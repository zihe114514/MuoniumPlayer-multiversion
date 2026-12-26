package com.muoniumplayer.mixin;

import com.muoniumplayer.MuoniumPlayerClient;
import net.neoforged.neoforge.client.gui.GuiLayerManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pre cancellation returns before renderInner. A catch-up replay replaces the first decision. */
@Mixin(GuiLayerManager.class)
abstract class HudLayerGateMixin {
    private static final String ARGS = "(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V";

    @Inject(method = "render" + ARGS, at = @At("HEAD"), require = 1)
    private void muonium$beforePre(CallbackInfo ci) {
        MuoniumPlayerClient.getInstance().setHudLayersCanceled(true);
    }

    @Inject(method = "render" + ARGS, at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/client/gui/GuiLayerManager;renderInner" + ARGS), require = 1)
    private void muonium$accepted(CallbackInfo ci) {
        MuoniumPlayerClient.getInstance().setHudLayersCanceled(false);
    }
}
