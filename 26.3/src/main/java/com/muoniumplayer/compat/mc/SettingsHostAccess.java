package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.screens.GuiAnnouncements;
import com.muoniumplayer.core.screens.hud.GuiPresetSettings;
import com.muoniumplayer.core.screens.hud.PresetSettingsActions;
import com.muoniumplayer.core.screens.hudstudio.HudStudioScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * 设置模型要用到的三处 Minecraft 触点 —— 各版本一份的垫片。
 *
 * <p>共享的 {@code HudSettingsModel} 只调这里的三个名字；各树按自己的 MC 版本实现。
 * 七份必须是<b>同名同签名</b>，否则共享层编不过。</p>
 *
 * <h2>为什么需要垫片</h2>
 * 取「当前是哪个界面」「打开一个界面」在 26.x 换了名字（{@code client.screen} → {@code client.gui.screen()}，
 * {@code client.setScreen(x)} → {@code client.gui.setScreen(x)}）。这两处写法以前直接写在模型里，
 * 所以模型只能七棵树各留一份；收进这里之后，模型就可以七树共用一份了。</p>
 *
 * <h2>语义要求（七份必须一致）</h2>
 * <ul>
 *   <li>{@link #windowPixelHeight}：窗口的<b>物理像素</b>高；拿不到时返回 0（调用方自己兜底）。</li>
 *   <li>{@link #openPresetSettings}：打开模板预设界面；从它返回时，回到<b>打开它之前</b>的那个界面。</li>
 *   <li>{@link #openAnnouncements}：打开公告中心；返回时同样回到之前的界面。</li>
 * </ul>
 */
public final class SettingsHostAccess {

    private SettingsHostAccess() {
    }

    /** 窗口的物理像素高；客户端或窗口不可用时返回 0。 */
    public static int windowPixelHeight() {
        try {
            return Minecraft.getInstance().getWindow().getHeight();
        } catch (Throwable unavailable) {
            return 0;
        }
    }

    /** 打开模板预设界面；返回键回到打开它之前的那个界面。 */
    public static void openPresetSettings(PresetSettingsActions.Mode mode) {
        Minecraft client = Minecraft.getInstance();
        Screen parent = client.gui.screen();
        client.gui.setScreen(new GuiPresetSettings(() -> client.gui.setScreen(parent), mode));
    }

    /** 打开公告中心；返回时回到打开它之前的那个界面。 */
    public static void openAnnouncements() {
        GuiAnnouncements.open(Minecraft.getInstance().gui.screen());
    }

    /**
     * 打开 SPlayer 的 HUD 工作室（全屏编辑 HUD / 3D 歌词）。
     *
     * <p>工作室关闭时回到打开它之前的那一屏——通常是播放器，它的设置页还停在按「编辑」的那一刻。
     * 「回到哪一屏」只有这里知道（共享层不碰 Minecraft 的界面 API），所以用回调交给工作室。</p>
     */
    public static void openHudStudio() {
        Minecraft client = Minecraft.getInstance();
        Screen parent = client.gui.screen();
        client.gui.setScreen(new HudStudioScreen(() -> client.gui.setScreen(parent)));
    }
}
