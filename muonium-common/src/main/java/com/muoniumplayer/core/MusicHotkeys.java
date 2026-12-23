package com.muoniumplayer.core;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ambient.AmbientMusicController;
import com.muoniumplayer.core.ncm.music.ambient.AmbientSettings;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;

/**
 * 播放控制快捷键真正执行的那一段动作。
 *
 * <p>键位本身不在这里：暂停 / 继续等九个键注册成各加载器的 {@code KeyMapping}（见
 * 各树 {@code MuoniumPlayerClient.createKeyMappings()}），出现在原版「选项 → 控制 →
 * MuoniumPlayer」分组里，和模组已有的上一曲 / 下一曲 / 音量键并列，由玩家自己改键，
 * 也由原版处理冲突提示。</p>
 *
 * <p>触发不靠 tick 轮询 {@code consumeClick()}：原版只在<b>没有界面打开</b>时喂给这些计数，
 * 主菜单 / 暂停菜单 / 设置页里永远拿不到。六棵树由 {@code MusicKeybindMixin} 直接消费
 * {@code KeyboardHandler#keyPress} 的原始按键，经共享 {@code MusicKeybindDispatch}
 * 命中后调这里的动作；1.20.1 因为 Forge 侧 mixin 不加载，改由 {@code compat/mc/MusicKeyPolling}
 * 每 tick 读硬件键态取按下沿（语义相同）。打字界面与改键界面在共享层挡住。</p>
 *
 * <p>动作单独留在这里而不是写在 mod 主类里：播放器界面的空格键、控制栏按钮和这枚快捷键必须共用
 * 同一条暂停语义与同一套灵动岛反馈，否则三处的判空与提示迟早各自演化。</p>
 */
public final class MusicHotkeys {

    private MusicHotkeys() {
    }

    /**
     * 切换暂停 / 继续，并给出对应的灵动岛提示。
     *
     * <p>任何异常都被吞掉：快捷键处理跑在客户端 tick 上，绝不能拖垮主循环。</p>
     */
    public static void togglePlayback() {
        try {
            CloudMusic.PlayPauseResult result = CloudMusic.togglePlayPause();
            String name = trackName();
            switch (result) {
                case PAUSED:
                    DownloadDynamicIsland.showPlaybackPaused(name);
                    break;
                case RESUMED:
                    DownloadDynamicIsland.showPlaybackResumed(name);
                    break;
                default:
                    // 没有可操作的播放时也要给一句，否则用户会以为按键没生效。
                    DownloadDynamicIsland.showPlaybackToggleUnavailable();
                    break;
            }
        } catch (Throwable ignored) {
        }
    }

    private static String trackName() {
        try {
            return CloudMusic.currentlyPlaying == null ? null : CloudMusic.currentlyPlaying.getName();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 立即按当前环境切一首（环境选曲的手动入口）。
     *
     * <p>与自动路径共用 {@link AmbientMusicController} 的同一套防抖与护栏；功能没开时
     * 给一句提示而不是静默——用户会以为按键没生效。</p>
     */
    public static void triggerAmbientNow() {
        try {
            if (!AmbientSettings.isEnabled()) {
                DownloadDynamicIsland.showAmbientScene("环境选曲未开启", "在设置里打开后可用");
                return;
            }
            AmbientMusicController.triggerNow();
        } catch (Throwable ignored) {
        }
    }
}
