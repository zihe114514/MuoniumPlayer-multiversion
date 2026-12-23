package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AccountPageTest {
    @Test void loginRetrySwitchLeaveAndReentryInvalidateEarlierCallbacks() {
        AccountPage page = new AccountPage();
        long first = page.open(MusicPlatform.QQ);
        long retry = page.renew();
        assertFalse(page.accepts(MusicPlatform.QQ, first));
        assertTrue(page.accepts(MusicPlatform.QQ, retry));
        assertFalse(page.accepts(MusicPlatform.NETEASE, retry));
        long next = page.open(MusicPlatform.APPLE);
        assertFalse(page.accepts(MusicPlatform.QQ, retry));
        page.leave();
        assertNull(page.platform());
        assertFalse(page.accepts(MusicPlatform.APPLE, next));
        long current = page.open(MusicPlatform.APPLE);
        assertFalse(page.accepts(MusicPlatform.APPLE, next));
        assertTrue(page.accepts(MusicPlatform.APPLE, current));
    }
}
