package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.settings.HudConfig;

/** 顶栏眼睛、设置开关和舞台命中共用。模块就绪后以它的状态为准，保存时机由调用方决定。 */
public enum HudVisibility {
    INFO, LYRICS;

    private static MuoniumPlayerExtension host() {
        try {
            return MuoniumPlayerExtension.getInstance();
        } catch (LinkageError unavailable) {
            // 离屏或宿主还未完成模块装配时，设置仍能从本地配置读写。
            return null;
        }
    }

    public boolean enabled() {
        var ext = host();
        if (this == INFO)
            return ext == null || ext.musicInfo == null ? HudConfig.musicInfoEnabled : ext.musicInfo.isEnabled();
        return ext == null || ext.musicLyrics == null ? HudConfig.musicLyricsEnabled : ext.musicLyrics.isEnabled();
    }

    public void set(boolean enabled) {
        var ext = host();
        if (this == INFO) {
            if (ext != null && ext.musicInfo != null) ext.musicInfo.setEnabled(enabled);
            HudConfig.musicInfoEnabled = enabled;
        } else {
            if (ext != null && ext.musicLyrics != null) ext.musicLyrics.setEnabled(enabled);
            HudConfig.musicLyricsEnabled = enabled;
        }
    }
}
