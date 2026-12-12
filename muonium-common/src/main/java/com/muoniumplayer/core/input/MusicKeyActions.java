package com.muoniumplayer.core.input;

import com.muoniumplayer.core.MusicHotkeys;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.screens.ncm.IslandSearchOverlay;
import com.muoniumplayer.core.screens.onboarding.OnboardingManager;
import com.muoniumplayer.core.utils.KeyboardUtils;

/**
 * 播放快捷键真正执行的动作（版本中立）。
 *
 * <p>键位与触发时机在树内：六棵树各有一枚 {@code MusicKeybindMixin} 挂
 * {@code KeyboardHandler#keyPress} 的 HEAD，把原始按键事件的键名交给
 * {@link MusicKeybindDispatch}；1.20.1 因 Forge 侧 mixin 不加载（见
 * {@link MusicKeybindDispatch} 的说明），改由 {@code compat/mc/MusicKeyPolling}
 * 每 tick 读硬件键态、取按下沿。这样做的原因是原版只在<b>没有界面打开</b>时
 * 调用 {@code KeyMapping.click}：主菜单、暂停菜单、设置页里 {@code consumeClick()} 永远
 * 拿不到按键，「任意菜单里暂停 / 切歌」必须绕开点击计数。</p>
 *
 * <p>判空、镜像态护栏与灵动岛反馈都收敛在这里，避免各树各写一份后暂停语义各自演化。
 * 所有动作都吞掉异常 —— 它们跑在客户端输入线程上，绝不能把一次按键变成一次崩溃。</p>
 */
public final class MusicKeyActions {

    private MusicKeyActions() {
    }

    /** 打开播放器（首启未完成时进入引导）。已在播放器界面里时由分派表提前跳过，不重复换屏。 */
    public static void openPlayer() {
        // 与原模块路径等价：musicPlayerModule.setEnabled(true) 的 onEnabled() 就是这一句，
        // 随后的 onTick() 再把模块关回去；这里直接调入口，省掉模块状态机的中间态。
        try {
            OnboardingManager.openPlayerEntry();
        } catch (Throwable ignored) {
        }
    }

    /** 上一曲。门禁问 hasPlaybackClock() 而不是 player != null：镜像态下出声的是外部播放器。 */
    public static void previousTrack() {
        try {
            if (CloudMusic.hasPlaybackClock() && CloudMusic.currentlyPlaying != null) {
                CloudMusic.prev();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 下一曲，门禁同 {@link #previousTrack()}。 */
    public static void nextTrack() {
        try {
            if (CloudMusic.hasPlaybackClock() && CloudMusic.currentlyPlaying != null) {
                CloudMusic.next();
            }
        } catch (Throwable ignored) {
        }
    }

    public static void volumeUp() {
        try {
            CloudMusic.adjustVolume(.05f);
        } catch (Throwable ignored) {
        }
    }

    public static void volumeDown() {
        try {
            CloudMusic.adjustVolume(-.05f);
        } catch (Throwable ignored) {
        }
    }

    /** 暂停 / 继续；与播放器界面的空格键共用 {@link MusicHotkeys#togglePlayback()}。 */
    public static void togglePause() {
        MusicHotkeys.togglePlayback();
    }

    /**
     * 灵动岛快捷搜索。
     *
     * <p>绑定仍是出厂键（默认 F）时要求 Ctrl 一起按下 —— 光杆 F 原版没有占用，
     * 但单按太容易误触；玩家改绑其它键后直接触发。</p>
     *
     * @param bindingIsDefault 该按键此刻是否仍是出厂绑定（树内用 {@code KeyMapping#isDefault()} 判定）
     */
    public static void quickSearch(boolean bindingIsDefault) {
        try {
            if (!bindingIsDefault || KeyboardUtils.isCtrlKeyDown()) {
                IslandSearchOverlay.toggle();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 环境选曲手动切换；仅世界内由 mixin 调用。 */
    public static void ambientNow() {
        MusicHotkeys.triggerAmbientNow();
    }

    /** 世界声源放置 / 移除；仅世界内由 mixin 调用，自身也会再判一次玩家与世界。 */
    public static void speakerPlace() {
        try {
            com.muoniumplayer.compat.mc.SpeakerManager.toggle();
        } catch (Throwable ignored) {
        }
    }
}
