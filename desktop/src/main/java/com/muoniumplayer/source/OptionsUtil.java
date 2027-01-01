package com.muoniumplayer.source;

import com.muoniumplayer.player.HomeRecommendations;
import com.muoniumplayer.player.MusicPlatform;
import lombok.experimental.UtilityClass;

/**
 */
@UtilityClass
public class OptionsUtil {

    private volatile String COOKIE = "";

    public void setCookie(String cookie) {
        if (java.util.Objects.equals(COOKIE, cookie)) return;
        COOKIE = cookie;
        HomeRecommendations.invalidate(MusicPlatform.NETEASE);
    }

    public static String getCookie() {
        return COOKIE;
    }

    public RequestUtil.RequestOptions createOptions() {
        return createOptions("");
    }

    public RequestUtil.RequestOptions createOptions(String crypto) {
        return RequestUtil.RequestOptions.builder()
                .crypto(crypto)
                .cookie(COOKIE)
                .ua("")
                .proxy("")
//                .realIP("123.168.116.9")
                .encryptedResponse(null)
                .build();
    }

}
