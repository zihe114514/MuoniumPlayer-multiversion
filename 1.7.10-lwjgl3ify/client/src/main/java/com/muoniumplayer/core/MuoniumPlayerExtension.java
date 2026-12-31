package com.muoniumplayer.core;

import lombok.Getter;
import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.core.management.AbstractManager;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.module.impl.OpenNCMScreen;
import com.muoniumplayer.core.screens.ncm.NcmPlaybackView;
import com.muoniumplayer.core.ncm.lxsource.LxSourceService;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.qishui.QishuiBackendLifecycle;
import com.muoniumplayer.core.reflection.Reflection;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.switching.NeteaseUnblockSettings;
import com.muoniumplayer.core.ncm.music.switching.SwitchSourceSettings;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.core.update.SponsorNotice;
import com.muoniumplayer.core.widget.impl.MusicInfoWidget;
import com.muoniumplayer.core.widget.impl.MusicLyricsWidget;

import java.util.Arrays;
import java.util.List;

/**
 * 1.7.10 GTNH 版 MuoniumPlayerExtension（仅 {@link #isCallingFromMainThread()} 适配 1.7.10）。
 */
public class MuoniumPlayerExtension {

    public static final String NAME = "MuoniumPlayer";
    public static final String AUTHOR = "MuoniumPlayer Contributors";
    public static final String VERSION = "3.2.3";

    @Getter
    private static final MuoniumPlayerExtension instance = new MuoniumPlayerExtension();

    @Getter
    private FontManager fontManager;

    public OpenNCMScreen musicPlayerModule = new OpenNCMScreen();
    public MusicInfoWidget musicInfo = new MusicInfoWidget();
    public MusicLyricsWidget musicLyrics = new MusicLyricsWidget();

    public MuoniumPlayerExtension() {
    }

    public void init(OpenAPI api) {
        com.muoniumplayer.render.d3d12.RenderMode.requireIndependentOutput();
        com.muoniumplayer.render.skija.DxSession.registerWindow(
                com.muoniumplayer.compat.lwjgl2.Display::getHwnd);
        api.registerEvent(MuoniumPlayerEventHandler.getInstance());
        com.muoniumplayer.core.download.DownloadCatalog.beginSession();
        SponsorNotice.beginSession();

        HudConfig.load();
        com.muoniumplayer.core.screens.ncm.foliabg.FoliaBackgroundConfig.load();
        this.musicInfo.volume.setValue((double) HudConfig.playerVolume);
        this.musicInfo.animatedCover.setValue(HudConfig.animatedCoverEnabled);
        NCMPlayerConfig.load();
        GdStudioSourceSettings.load();
        NeteaseUnblockSettings.load();
        SwitchSourceSettings.load();
        MultiThreadingUtil.runAsync(LxSourceService::init);
        com.muoniumplayer.core.ncm.lxsource.ClosureCompilerDownload.ensureDownload();
        CloudMusic.quality = NCMPlayerConfig.getAudioQuality();
        CloudMusic.bindView(new NcmPlaybackView());
        MultiThreadingUtil.runAsync(CloudMusic::initNCM);
        QishuiBackendLifecycle.ensureStartedForGame();
        Reflection.init(api);

        this.fontManager = new FontManager();

        List<AbstractManager> managers = Arrays.asList(this.fontManager);
        for (AbstractManager manager : managers) {
            manager.init();
        }

        api.registerFeature(this.musicPlayerModule);
        api.registerFeature(this.musicInfo);
        api.registerFeature(this.musicInfo.widget);
        api.registerFeature(this.musicLyrics);
        api.registerFeature(this.musicLyrics.widget);

        this.musicInfo.setEnabled(HudConfig.musicInfoEnabled);
        this.musicLyrics.setEnabled(HudConfig.musicLyricsEnabled);
        NCMTheme.load();
        this.musicLyrics.loadHudEditorSettings();
        com.muoniumplayer.core.download.DownloadCatalog.markStartupReady();
    }

    public void unload() {
    }

    public static boolean isCallingFromMainThread() {
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getMinecraft();
        return client != null
                ? client.func_152345_ab()
                : "Client thread".equals(Thread.currentThread().getName());
    }
}
