package com.muoniumplayer.render.skija;

import com.muoniumplayer.api.features.ExtensionModule;
import com.muoniumplayer.api.features.ExtensionWidget;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.core.MuoniumPlayerEventHandler;
import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.MusicCapsuleCard;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.settings.HudConfig;

import java.util.List;

/** Render-thread decisions shared by the immediate and deferred window hosts. */
public final class HudRenderDemand {
    /** Live views of each host's copy-on-write registration lists. */
    public interface Hooks {
        List<ExtensionModule> getModules();
        List<ExtensionWidget> getWidgets();
        List<EventHandler> getEventHandlers();
    }

    private final SkijaHudCache.Activity activity = new SkijaHudCache.Activity();
    private final SkijaHudCache.EmptyHud empty = new SkijaHudCache.EmptyHud();
    private boolean suppressed, screen, glass, deferIsland, idle;

    public void suppress() { suppressed = true; }

    /** Called after the local screen guard. The notice check updates the playback snapshot. */
    public boolean prepare(Hooks registry, boolean noScreen, boolean guide, boolean sampledGlass) {
        boolean notice = DownloadDynamicIsland.needsTrackNoticeOverlay();
        CloudMusic.PlaybackSnapshot playback = MusicCapsuleCard.currentSnapshot();
        boolean live = CloudMusic.hasLiveTrack();
        boolean island = noScreen && DownloadDynamicIsland.needsHudSurface();
        boolean backdrop = noScreen && DownloadDynamicIsland.needsLivePostCompositeBackdrop();
        boolean screenOpen = !noScreen;
        if (suppressed || screen != screenOpen || glass != backdrop) {
            suppressed = false;
            screen = screenOpen;
            glass = backdrop;
            SkijaHudCache.markDirty();
        }
        deferIsland = island && glass;
        activity.observe(playback.sessionId, playback.songId, CloudMusic.lyricsRevision,
                playback.positionMs, playback.playing, island, live);
        boolean download = DownloadDynamicIsland.isDownloadActive();
        boolean quiet = noScreen && !guide && !playback.preparing && !notice && !download && !island;
        if (empty.skip(quiet && emptyWidgets(registry), System.nanoTime())) return false;
        idle = noScreen && !guide && !playback.preparing && (deferIsland || !notice && !download)
                && (!live || !playback.playing && (deferIsland || !island) && !sampledGlass && !moving());
        return true;
    }

    public boolean idle() { return idle; }
    public boolean deferIsland() { return deferIsland; }
    public boolean glass() { return glass; }

    private static boolean moving() {
        var extension = MuoniumPlayerExtension.getInstance();
        return extension.musicInfo.isEnabled() && extension.musicInfo.needsContinuousHudFrames()
                || extension.musicLyrics.isEnabled() && extension.musicLyrics.needsContinuousHudFrames();
    }

    private static boolean emptyWidgets(Hooks registry) {
        var extension = MuoniumPlayerExtension.getInstance();
        if (extension.musicInfo.isEnabled() || extension.musicLyrics.isEnabled()
                || HudConfig.spectrumEnabled && HudConfig.spectrumInHud || GlassBackdrop.debugging()) return false;
        // No registration contract says that third-party callbacks must be idle without playback.
        for (var module : registry.getModules()) {
            if (module != extension.musicPlayerModule && module != extension.musicInfo
                    && module != extension.musicLyrics) return false;
        }
        for (var widget : registry.getWidgets()) {
            if (widget != extension.musicInfo.widget && widget != extension.musicLyrics.widget) return false;
        }
        for (var handler : registry.getEventHandlers()) {
            if (handler != MuoniumPlayerEventHandler.getInstance() && !RenderSystem.tracksResolution(handler))
                return false;
        }
        return true;
    }
}
