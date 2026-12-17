package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.gdstudio.GdStudioMusicService;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;

record HeaderAccount(MusicPlatform platform, boolean online, boolean expired, String name) {
    static HeaderAccount current() {
        MusicPlatform current = MusicServices.getCurrentPlatform();
        boolean gd = current == MusicPlatform.GD;
        boolean stale = current == MusicPlatform.QISHUI && QishuiMusicService.isReauthRequired();
        boolean loggedIn = !gd && !stale && MusicServices.isLoggedIn(current);
        String next = gd ? GdStudioMusicService.displayName(GdStudioSourceSettings.getPlatform())
                : stale ? "重新登录" : loggedIn ? MusicServices.getAccountName(current) : "登录";
        if (next == null || next.isBlank()) next = current.getDisplayName();
        return new HeaderAccount(current, loggedIn, stale, next);
    }
}
