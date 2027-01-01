package com.muoniumplayer.core.ncm.qishui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QishuiMirrorSourcesTest {
    @Test
    void domesticMirrorComesFirst() {
        assertEquals(3, QishuiCompanionDownload.MIRRORS.size());
        assertEquals("https://123.57.233.241:18443/files/fenfa/qishui-companion/",
                QishuiCompanionDownload.MIRRORS.get(0));
        for (String mirror : QishuiCompanionDownload.MIRRORS) {
            assertTrue(mirror.startsWith("https://") && mirror.endsWith("/qishui-companion/"), mirror);
        }
    }
}
