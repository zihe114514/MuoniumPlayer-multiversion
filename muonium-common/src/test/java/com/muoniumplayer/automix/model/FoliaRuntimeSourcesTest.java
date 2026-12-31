package com.muoniumplayer.automix.model;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FoliaRuntimeSourcesTest {
    @Test void desktopRuntimesUseDomesticMirrorThenCfThenOurOwnReleaseMirror() {
        String win = "folia-runtime-win32-x64.zip";
        assertEquals(List.of("https://123.57.233.241:18443/files/fenfa/folia/" + win,
                "https://file.melodifymc.cc.cd/folia/" + win,
                "https://gh-proxy.com/https://github.com/zihe114514/MuoniumPlayer-updates/releases/download/folia-runtime-v1/" + win),
                FoliaModelManager.downloadSources(win));
        for (String platform : List.of("darwin-arm64", "linux-x64")) {
            String name = "folia-runtime-" + platform + ".zip";
            assertEquals(List.of("https://file.melodifymc.cc.cd/folia/" + name,
                    "https://gh-proxy.com/https://github.com/zihe114514/MuoniumPlayer-updates/releases/download/folia-runtime-v1/" + name),
                    FoliaModelManager.downloadSources(name));
        }
    }
}
