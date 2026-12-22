package com.muoniumplayer.automix.model;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FoliaRuntimeSourcesTest {
    @Test void desktopRuntimesUseCfThenOurOwnReleaseMirror() {
        for (String platform : List.of("win32-x64", "darwin-arm64", "linux-x64")) {
            String name = "folia-runtime-" + platform + ".zip";
            assertEquals(List.of("https://file.melodifymc.cc.cd/folia/" + name,
                    "https://gh-proxy.com/https://github.com/zihe114514/MuoniumPlayer-updates/releases/download/folia-runtime-v1/" + name),
                    FoliaModelManager.downloadSources(name));
        }
    }
}
