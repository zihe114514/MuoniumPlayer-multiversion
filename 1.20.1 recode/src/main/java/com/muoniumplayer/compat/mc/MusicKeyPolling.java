package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.platform.InputConstants;
import com.muoniumplayer.MuoniumPlayerClient;
import com.muoniumplayer.core.input.MusicKeybindDispatch;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 1.20.1 的播放快捷键触发：每 tick 读一次硬件键态，按下沿交给共享 {@link MusicKeybindDispatch}。
 *
 * <p><b>为什么这棵树不用 {@code MusicKeybindMixin}（其余六棵树都用）。</b>
 * 1.20.1 Forge 47 的 fmlloader 不读 {@code mods.toml} 的 {@code [[mixins]]} 段
 * （那是 NeoForge 语法），发布 jar 也没有 {@code MixinConfigs} 清单属性，所以本树全部
 * mixin 在 Forge 生产环境根本不加载 —— 用户实测主菜单按键无反应，Forge {@code debug.log}
 * 里本 mod 的容器只走到 {@code MixinPlatformAgentDefault}，没有任何 mixin 配置注册行；
 * 而 Embeddium 的配置能注册，靠的正是清单里的 {@code MixinConfigs}。叠加 Forge 生产环境
 * 是 SRG 方法名、本仓库不为 Forge 生成 refmap，注入目标名也对不上。与其给一侧特供一条
 * 永远不走的路，不如用两个加载器都成立的轮询（Fabric 侧对应的 mixin 也一并撤掉，
 * 避免两条路径同时命中造成每 tick 双触发）。</p>
 *
 * <p>{@link InputConstants#isKeyDown(long, int)} 直接问 GLFW 当前键态，与是否打开界面无关，
 * 主菜单 / 暂停菜单 / 设置页都拿得到；原版 {@code Screen#hasControlDown()} 等判断走的正是
 * 这条路。语义与旧 tick 轮询 {@code consumeClick()} 一致：只在按下沿触发一次，长按不连发。</p>
 *
 * <p>抑制规则与其余树保持一致：文字输入界面与改键界面由共享分派表按类名挡住；聚焦且可接收
 * 输入的原版 {@link EditBox} 在这里挡；本 mod 自绘输入框由
 * {@link com.muoniumplayer.core.input.TextInputFocus} 上报，判断同样在共享分派表里。
 * 抑制期间仍然更新键态，避免关掉界面的第一下把「一直按住」当成新按下、或松手后再次按下被吞。</p>
 *
 * <p>本类只服务 1.20.1 这棵树（{@code SharedLayoutStaticTest} 的留守清单登记为可选文件）；
 * 其余树继续用各自的 {@code MusicKeybindMixin}。</p>
 */
public final class MusicKeyPolling {

    /**
     * 上一 tick 各键是否按下。按<b>键名</b>记而不是按 {@code KeyMapping}：
     * 两个动作被玩家绑到同一个键时，共享分派表一次命中就会把两条都执行，
     * 若再按键位对象各派发一遍就会双触发。
     */
    private static final Map<String, Boolean> LAST_DOWN = new HashMap<String, Boolean>();

    private MusicKeyPolling() {
    }

    /** 客户端每 tick 调一次；{@code MusicKeybindDispatch.drain()} 紧随其后。 */
    public static void poll(Minecraft mc) {
        if (mc == null || mc.getWindow() == null) {
            return;
        }
        long handle = mc.getWindow().getWindow();
        if (handle == 0L) {
            return;
        }
        Screen screen = mc.screen;
        // 文字/改键界面的整段抑制在共享分派表里按类名完成（那里已有七树共用的名单）；
        // 这里只补共享层看不到的宿主类型：聚焦且可接收输入的原版 EditBox。
        boolean typingInEditBox = false;
        if (screen != null) {
            GuiEventListener focused = screen.getFocused();
            typingInEditBox = focused instanceof EditBox && ((EditBox) focused).canConsumeInput();
        }
        Set<String> seenThisTick = new HashSet<String>();
        java.util.List<KeyMapping> watched = MuoniumPlayerClient.playbackKeyMappings();
        KeyMapping chat = MuoniumPlayerClient.getInstance().shortcutChat();
        if (chat != null) watched.add(chat);
        for (KeyMapping mapping : watched) {
            InputConstants.Key key;
            try {
                key = InputConstants.getKey(mapping.saveString());
            } catch (Throwable ignored) {
                // 单个绑定读不出来不能连累其它键；按键处理跑在客户端 tick 上，绝不抛回宿主。
                continue;
            }
            if (key == null || key.getValue() == -1) {
                // key.keyboard.unknown：玩家没给这个动作绑键，轮询没有意义。
                continue;
            }
            String name = key.getName();
            if (name == null || !seenThisTick.add(name)) {
                continue;
            }
            boolean down;
            boolean mouseWhileScreenOpen = false;
            if (key.getType() == InputConstants.Type.KEYSYM) {
                down = InputConstants.isKeyDown(handle, key.getValue());
            } else if (key.getType() == InputConstants.Type.MOUSE) {
                // 玩家可以把快捷键改绑到鼠标键；旧 tick 轮询在无界面时同样吃这一类绑定。
                // 但界面里每一次点击同时也是一次按钮点击：轮询鼠标会让「把打开播放器绑到
                // 左键」的人在菜单里点一下按钮就换屏，因此界面打开时不派发鼠标键。
                // 键态照常记录，否则关屏那一刻会把「按住」误判成新的按下。
                down = GLFW.glfwGetMouseButton(handle, key.getValue()) == GLFW.GLFW_PRESS;
                mouseWhileScreenOpen = screen != null;
            } else {
                // SCANCODE：只有少数没有 KEYSYM 名称的键会被原版存成扫描码，本实现不轮询它。
                continue;
            }
            Boolean was = LAST_DOWN.put(name, down);
            if (down && !Boolean.TRUE.equals(was) && !typingInEditBox && !mouseWhileScreenOpen) {
                MuoniumPlayerClient.getInstance().onShortcutPress(name);
                if (mapping == chat) continue;
                MusicKeybindDispatch.onKeyPressed(name, screen,
                        mc.level != null && mc.player != null);
            }
        }
    }
}
