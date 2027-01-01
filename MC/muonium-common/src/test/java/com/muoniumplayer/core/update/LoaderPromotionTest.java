package com.muoniumplayer.core.update;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LoaderPromotionTest {
    private static final String CONFIG = """
            {"schema":3,"channels":{},"loaderPromotion":{"enabled":true,"id":"launch",
            "title":"动态加载","link":"https://melodifymc.cc.cd/sponsor.html#loader",
            "body":"无需手动换包","linkText":"查看权益","image":"https://melodifymc.cc.cd/art.png"}}
            """;

    @Test void homeDismissalIsIndependentOfUpdateAndReadState() {
        UpdateManifest manifest = UpdateManifest.parse(CONFIG);
        assertTrue(manifest.announcements().isEmpty());
        Announcement card = manifest.loaderPromotion();
        assertEquals("查看权益", card.linkText());
        assertTrue(card.image().endsWith("art.png"));
        assertSame(card, AnnouncementChecker.visiblePromotion(card, true, "previous", ""));
        assertNull(AnnouncementChecker.visiblePromotion(card, true, "launch", ""));
        assertSame(card, AnnouncementChecker.visiblePromotion(card, false, "launch", ""));
        for (boolean home : new boolean[]{true, false}) {
            assertNull(AnnouncementChecker.visiblePromotion(card, home, "", "active"));
        }
    }

    @Test void invalidOrDisabledPromotionDoesNotInvalidateUpdates() {
        for (String json : new String[]{"{\"channels\":{}}", CONFIG.replace("true", "false"),
                CONFIG.replace("https:", "http:"), CONFIG.replace(".cc.cd", ".cc.cd.invalid"),
                CONFIG.replace("launch", ""), CONFIG.replace("动态加载", "")}) {
            assertNull(UpdateManifest.parse(json).loaderPromotion());
        }
    }
}
