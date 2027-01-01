package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.desktop.DesktopApplication;

/** The player owns the whole application. It never overlays a game world or its chat. */
final class IslandVisibilityGate extends IslandVisibility {
    private IslandVisibilityGate() {}

    static Scene capture() {
        var current = DesktopApplication.instance().screen();
        return new Scene(false, false, current instanceof NCMScreen, current != null, true);
    }
}
