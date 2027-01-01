package com.muoniumplayer.core;

import lombok.Getter;
import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.core.management.AbstractManager;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.module.impl.OpenNCMScreen;
import com.muoniumplayer.core.screens.ncm.NcmPlaybackView;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.reflection.Reflection;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.switching.NeteaseUnblockSettings;
import com.muoniumplayer.core.ncm.music.switching.SwitchSourceSettings;
import com.muoniumplayer.core.ncm.lxsource.LxSourceService;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.core.update.SponsorNotice;
import com.muoniumplayer.core.widget.impl.MusicInfoWidget;
import com.muoniumplayer.core.widget.impl.MusicLyricsWidget;

import java.util.Arrays;
import java.util.List;

/**
 */
public class MuoniumPlayerExtension {

    public static final String NAME = "MuoniumPlayer";
    public static final String AUTHOR = "MuoniumPlayer Contributors";
    public static final String VERSION = "3.2.6";

    @Getter
    private static final MuoniumPlayerExtension instance = new MuoniumPlayerExtension();

    @Getter
    private FontManager fontManager;

    /** 注册到旧版 OpenAPI 桥接上的音乐播放器功能。 */
    public OpenNCMScreen musicPlayerModule = new OpenNCMScreen();
    public MusicInfoWidget musicInfo = new MusicInfoWidget();
    public MusicLyricsWidget musicLyrics = new MusicLyricsWidget();

    public MuoniumPlayerExtension() {

    }

    public void init(OpenAPI api) {
        com.muoniumplayer.render.skija.DxSession.registerWindow(
                com.muoniumplayer.compat.lwjgl2.Display::getHwnd);
        api.registerEvent(MuoniumPlayerEventHandler.getInstance());
        com.muoniumplayer.core.download.DownloadCatalog.beginSession();
        SponsorNotice.beginSession();

        // 在异步账号引导可能创建 AudioPlayer 之前，先恢复所有播放器偏好。
        // 这包括 mod 自有的持久化音量。
        HudConfig.load();
        // Folia 背景的独立配置（config/muonium/folia_lyrics_background.json）。
        com.muoniumplayer.core.screens.ncm.foliabg.FoliaBackgroundConfig.load();
        this.musicInfo.volume.setValue((double) HudConfig.playerVolume);
        this.musicInfo.animatedCover.setValue(HudConfig.animatedCoverEnabled);
        NCMPlayerConfig.load();
        GdStudioSourceSettings.load();
        NeteaseUnblockSettings.load();
        SwitchSourceSettings.load();
        com.muoniumplayer.core.ncm.lxsource.ClosureCompilerDownload.ensureDownload();
        MultiThreadingUtil.runAsync(LxSourceService::init);
        CloudMusic.quality = NCMPlayerConfig.getAudioQuality();
        CloudMusic.bindView(new NcmPlaybackView());
        MultiThreadingUtil.runAsync(CloudMusic::initNCM);
        Reflection.init(api);

        this.fontManager = new FontManager();

        List<AbstractManager> managers = Arrays.asList(this.fontManager);

        for (AbstractManager manager : managers) {
//            logger.debug("calling init() on {}...", manager.getName());
            manager.init();
        }

        api.registerFeature(this.musicPlayerModule);
        api.registerFeature(this.musicInfo);
        api.registerFeature(this.musicInfo.widget);
        api.registerFeature(this.musicLyrics);
        api.registerFeature(this.musicLyrics.widget);

        // 歌曲信息 HUD / 歌词 HUD：显隐随存档走（HudConfig.musicInfoEnabled/musicLyricsEnabled，
        // 编辑器与快捷键切换时落盘）。此前每次启动都硬编码 setEnabled(true)，用户关掉的
        // HUD 组件重启全部回来——这正是「HUD 组件关闭不记忆」的根因。
        this.musicInfo.setEnabled(HudConfig.musicInfoEnabled);
        this.musicLyrics.setEnabled(HudConfig.musicLyricsEnabled);
        NCMTheme.load();
        this.musicLyrics.loadHudEditorSettings();
        com.muoniumplayer.core.download.DownloadCatalog.markStartupReady();
    }

    public void unload() {

    }

    /** Ask the actual host. A synchronous enqueue onto our own UI thread would deadlock. */
    public static boolean isCallingFromMainThread() {
        OpenAPI host = OpenAPI.getInstance();
        return host != null ? host.isClientThread() : "Render thread".equals(Thread.currentThread().getName());
    }

}
