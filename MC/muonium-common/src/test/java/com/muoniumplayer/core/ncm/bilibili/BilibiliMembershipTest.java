package com.muoniumplayer.core.ncm.bilibili;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BilibiliMembershipTest {
    @Test void navAcceptsBooleanOrNumericLoginAndRequiresAnActiveProduct() {
        JsonObject data = new JsonObject();
        JsonObject vip = new JsonObject();
        data.add("vip", vip);
        vip.addProperty("vipType", 2);
        vip.addProperty("vipStatus", 1);
        assertNull(BilibiliMusicService.navMembership(data));
        data.addProperty("isLogin", true);
        assertEquals(Boolean.TRUE, BilibiliMusicService.navMembership(data));
        data.addProperty("isLogin", false);
        assertEquals(Boolean.FALSE, BilibiliMusicService.navMembership(data));
        data.addProperty("isLogin", 1);
        assertEquals(Boolean.TRUE, BilibiliMusicService.navMembership(data));
        vip.addProperty("vipStatus", 0);
        assertEquals(Boolean.FALSE, BilibiliMusicService.navMembership(data));
        vip.addProperty("vipStatus", "unknown");
        assertNull(BilibiliMusicService.navMembership(data));
        data.remove("vip");
        assertNull(BilibiliMusicService.navMembership(data));
        data.addProperty("vipStatus", 1);
        data.addProperty("vipType", 1);
        assertEquals(Boolean.TRUE, BilibiliMusicService.navMembership(data));
    }
}
