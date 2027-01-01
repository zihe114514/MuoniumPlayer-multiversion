package com.muoniumplayer.app;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.render.assets.FontManager;
import com.muoniumplayer.source.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.source.lxsource.LxSourceService;
import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.player.switching.NeteaseUnblockSettings;
import com.muoniumplayer.player.switching.SwitchSourceSettings;
import com.muoniumplayer.ui.player.PlayerTheme;
import com.muoniumplayer.ui.player.PlayerView;
import com.muoniumplayer.settings.PlayerConfig;
import com.muoniumplayer.settings.PlayerPreferences;
import com.muoniumplayer.util.other.multithreading.MultiThreadingUtil;

/** Called once on the SDL owner thread, before the first screen is opened. */
public final class PlayerServices {
    private PlayerServices() {}

    public static void start() {
        com.muoniumplayer.download.DownloadCatalog.beginSession();

        // 在异步账号引导可能创建 AudioPlayer 之前，先恢复所有播放器偏好。
        PlayerConfig.load();
        // Folia 背景的独立配置（config/muonium/folia_lyrics_background.json）。
        com.muoniumplayer.ui.player.foliabg.FoliaBackgroundConfig.load();
        PlayerPreferences.load();
        GdStudioSourceSettings.load();
        NeteaseUnblockSettings.load();
        SwitchSourceSettings.load();
        com.muoniumplayer.source.lxsource.ClosureCompilerDownload.ensureDownload();
        MultiThreadingUtil.runAsync(LxSourceService::init);
        // Stage the packaged codec on a worker, without opening an output device at launch.
        MultiThreadingUtil.runAsync(() -> {
            try { com.muoniumplayer.audio.ffmpeg.FfmpegRuntime.ensureLoaded(); }
            catch (java.io.IOException | LinkageError unavailable) {
                System.err.println("[Desktop] Decoder warmup failed: " + unavailable.getClass().getSimpleName());
            }
        });
        CloudMusic.quality = PlayerPreferences.getAudioQuality();
        CloudMusic.bindView(new PlayerView());
        MultiThreadingUtil.runAsync(CloudMusic::initNCM);
        new FontManager().init();
        PlayerTheme.load();
        com.muoniumplayer.download.DownloadCatalog.markStartupReady();
    }

    public static boolean isCallingFromMainThread() {
        OpenAPI host = OpenAPI.getInstance();
        return host != null && host.isClientThread();
    }
}
