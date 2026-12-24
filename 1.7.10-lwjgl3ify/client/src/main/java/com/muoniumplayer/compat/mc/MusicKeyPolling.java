package com.muoniumplayer.compat.mc;

import com.muoniumplayer.MuoniumPlayerClient;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.MusicKeybindDispatch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiCommandBlock;
import net.minecraft.client.gui.GuiControls;
import net.minecraft.client.gui.GuiCreateWorld;
import net.minecraft.client.gui.GuiRenameWorld;
import net.minecraft.client.gui.GuiRepair;
import net.minecraft.client.gui.GuiScreenAddServer;
import net.minecraft.client.gui.GuiScreenBook;
import net.minecraft.client.gui.GuiScreenServerList;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.inventory.GuiEditSign;
import net.minecraft.client.settings.KeyBinding;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 1.7.10 播放快捷键硬件轮询（零 Mixin）：
 * 每 tick 采样键位按下沿并交给共享 {@link MusicKeybindDispatch}，使主菜单、暂停菜单与设置页均可响应快捷键。
 */
public final class MusicKeyPolling {

    private static final Map<String, Boolean> LAST_DOWN = new HashMap<>();
    private static final Map<Class<?>, Field[]> TEXT_FIELD_CACHE = new ConcurrentHashMap<>();

    private MusicKeyPolling() {
    }

    public static String keyNameOf(KeyBinding binding) {
        if (binding == null) {
            return null;
        }
        int code = binding.getKeyCode();
        if (code == 0) {
            return null;
        }
        return code < 0 ? ("mouse." + (code + 100)) : ("key." + code);
    }

    public static void poll(Minecraft mc) {
        if (mc == null) {
            return;
        }
        net.minecraft.client.gui.GuiScreen rawScreen = mc.currentScreen;
        Object dispatchScreen = rawScreen == null ? null : HostGuiScreen.unwrap(rawScreen);
        if (dispatchScreen == null) {
            dispatchScreen = rawScreen;
        }
        boolean suppressed = isSuppressed1710Screen(rawScreen) || hasFocusedTextField(rawScreen);
        boolean inWorld = mc.theWorld != null && mc.thePlayer != null;

        Set<String> seenThisTick = new HashSet<>();
        java.util.List<KeyBinding> watched = MuoniumPlayerClient.playbackKeyBindings();
        KeyBinding chat = MuoniumPlayerClient.getInstance().shortcutChat();
        if (chat != null) watched.add(chat);
        for (KeyBinding binding : watched) {
            if (binding == null) {
                continue;
            }
            int code = binding.getKeyCode();
            if (code == 0) {
                continue;
            }
            String name = keyNameOf(binding);
            if (name == null || !seenThisTick.add(name)) {
                continue;
            }
            boolean down;
            boolean mouseWhileScreenOpen = false;
            try {
                if (code < 0) {
                    int btn = code + 100;
                    down = btn >= 0 && Mouse.isButtonDown(btn);
                    mouseWhileScreenOpen = rawScreen != null;
                } else {
                    down = Keyboard.isKeyDown(code);
                }
            } catch (Throwable ignored) {
                continue;
            }
            Boolean was = LAST_DOWN.put(name, down);
            if (down && !Boolean.TRUE.equals(was) && !suppressed && !mouseWhileScreenOpen) {
                MuoniumPlayerClient.getInstance().onShortcutPress(name);
                if (binding == chat) continue;
                MusicKeybindDispatch.onKeyPressed(name, dispatchScreen, inWorld);
            }
        }
    }

    private static boolean isSuppressed1710Screen(net.minecraft.client.gui.GuiScreen screen) {
        if (screen == null) {
            return false;
        }
        if (screen instanceof GuiChat
                || screen instanceof GuiEditSign
                || screen instanceof GuiScreenBook
                || screen instanceof GuiCommandBlock
                || screen instanceof GuiRepair
                || screen instanceof GuiControls
                || screen instanceof GuiCreateWorld
                || screen instanceof GuiRenameWorld
                || screen instanceof GuiScreenAddServer
                || screen instanceof GuiScreenServerList) {
            return true;
        }
        if (MuoniumPlayerClient.isExternalChatScreen(screen)) {
            return true;
        }
        // 兼容 NEI / AE2 / Controlling 等模组改键或文本界面
        String simple = screen.getClass().getSimpleName();
        return simple.contains("Controls") || simple.contains("KeyBind");
    }

    private static boolean hasFocusedTextField(net.minecraft.client.gui.GuiScreen screen) {
        if (screen == null || screen instanceof HostGuiScreen) {
            return false;
        }
        try {
            Field[] fields = TEXT_FIELD_CACHE.computeIfAbsent(screen.getClass(), MusicKeyPolling::scanTextFields);
            for (Field f : fields) {
                Object val = f.get(screen);
                if (val instanceof GuiTextField && ((GuiTextField) val).isFocused()) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Field[] scanTextFields(Class<?> cls) {
        java.util.List<Field> found = new java.util.ArrayList<>();
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                for (Field f : c.getDeclaredFields()) {
                    if (GuiTextField.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        found.add(f);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return found.toArray(new Field[0]);
    }
}
