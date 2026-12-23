package com.muoniumplayer.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.muoniumplayer.core.input.MusicKeybindDispatch;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 把原始按键事件交给播放快捷键分派表，使主菜单 / 暂停菜单 / 设置页里也能暂停、切歌、调音量。
 *
 * <p>为什么必须挂在 {@code KeyboardHandler#keyPress}：原版只在<b>没有任何界面打开</b>时
 * 才调用 {@code KeyMapping.click}，tick 里轮询 {@code consumeClick()} 在菜单里永远拿不到按键。
 * 这里注入 HEAD 且不取消，原版照常处理自己的按键。</p>
 *
 * <p>只认 action == 1（首次按下）：长按不会连续切歌，与旧实现的「边沿触发」语义一致。
 * 窗口句柄必须与主窗口一致，否则会把别的窗口的事件算进来。</p>
 *
 * <p>打字与改键不响应：本代没有 {@code Screen#isInputCaptured()}，用聚焦控件是不是
 * 可接收输入的 {@link EditBox} 判断（与原版 {@code keyPress} 自己的规则一致）；
 * 其余文字界面（聊天、告示牌、书、命令方块）与改键界面由共享层按类名挡住。</p>
 */
@Mixin(KeyboardHandler.class)
abstract class MusicKeybindMixin {

    @Inject(method = "keyPress(JILnet/minecraft/client/input/KeyEvent;)V", at = @At("HEAD"), require = 1)
    private void muonium$musicHotkey(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (action != 1) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null || window != mc.getWindow().handle()) {
            return;
        }
        Screen screen = mc.gui.screen();
        if (screen != null) {
            GuiEventListener focused = screen.getFocused();
            if (focused instanceof EditBox && ((EditBox) focused).canConsumeInput()) {
                return;
            }
        }
        String name = InputConstants.getKey(event).getName();
        boolean inWorld = mc.level != null && mc.player != null;
        if (inWorld && screen == null && mc.isWindowActive()) {
            com.muoniumplayer.MuoniumPlayerClient.getInstance().onShortcutPress(name);
        }
        MusicKeybindDispatch.onKeyPressed(name, screen, inWorld);
    }
}
