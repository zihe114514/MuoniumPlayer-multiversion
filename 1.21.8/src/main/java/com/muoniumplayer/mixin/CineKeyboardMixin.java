package com.muoniumplayer.mixin;

import com.muoniumplayer.compat.mc.CineProbe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 只记录宿主原始输入，不拦截原版事件。
 *
 * <p>1.21.8 的键盘回调仍是 GLFW 原始形状 {@code keyPress(window, key, scancode, action, mods)}；
 * 1.21.9 起才收成 {@code keyPress(window, action, KeyEvent)}。窗口句柄在 1.21.8 叫
 * {@code Window#getWindow()}（1.21.9 起重命名为 {@code handle()}）。
 */
@Mixin(KeyboardHandler.class)
abstract class CineKeyboardMixin {

    @Inject(method = "keyPress(JIIII)V", at = @At("HEAD"), require = 1)
    private void muonium$cineKey(long window, int key, int scancode, int action, int mods, CallbackInfo ci) {
        if (window != 0L && window == Minecraft.getInstance().getWindow().getWindow()) CineProbe.onKey(key, action);
    }
}
