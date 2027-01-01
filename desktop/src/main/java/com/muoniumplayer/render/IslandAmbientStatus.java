package com.muoniumplayer.render;

import com.muoniumplayer.settings.PlayerConfig;
import com.muoniumplayer.desktop.DesktopApplication;

/** No game server latency or character motion on the desktop. */
final class IslandAmbientStatus extends IslandAmbientModel {
    private IslandAmbientStatus() {}

    static Snapshot capture(long now) {
        return selectPage(now, false, false, () -> describe(PlayerConfig.dynamicIslandAmbientFps, false,
                PlayerConfig.dynamicIslandAmbientClock, DesktopApplication.instance().frameRate(), 0, false, now));
    }

    static Snapshot captureHandoff(long now) { return captureNowPlaying(now, false); }
}
