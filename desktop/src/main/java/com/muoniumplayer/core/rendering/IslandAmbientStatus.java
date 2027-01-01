package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.desktop.DesktopApplication;

/** No game server latency or character motion on the desktop. */
final class IslandAmbientStatus extends IslandAmbientModel {
    private IslandAmbientStatus() {}

    static Snapshot capture(long now) {
        return selectPage(now, false, false, () -> describe(HudConfig.dynamicIslandAmbientFps, false,
                HudConfig.dynamicIslandAmbientClock, DesktopApplication.instance().frameRate(), 0, false, now));
    }

    static Snapshot captureHandoff(long now) { return captureNowPlaying(now, false); }
}
