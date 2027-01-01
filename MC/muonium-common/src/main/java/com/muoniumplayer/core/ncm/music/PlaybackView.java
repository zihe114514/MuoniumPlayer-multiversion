package com.muoniumplayer.core.ncm.music;

/** 应用启动时绑定一次。所有通知在客户端线程交付，不要求播放器页面已经打开。 */
public interface PlaybackView {
    void libraryChanged();
    void panelChanged();
    void lyricsChanged();
    void seekApplied();
    void loginPreview(Thread owner, String nickname, String avatarUrl);

    void sharedProfile(boolean sourceChanged);
    void sharedSettings(com.google.gson.JsonObject settings);
    void sharedTheme(com.google.gson.JsonObject theme);
}
