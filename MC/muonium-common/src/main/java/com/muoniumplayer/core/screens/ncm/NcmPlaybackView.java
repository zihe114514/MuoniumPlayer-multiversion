package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.PlaybackView;
import com.muoniumplayer.core.rendering.texture.DynamicTexture;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.utils.network.HttpUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.io.IOException;
import java.io.InputStream;

/** 只在通知到达时读取当前页面，后台图片加载不持有屏幕实例。 */
public final class NcmPlaybackView implements PlaybackView {
    @Override
    public void libraryChanged() {
        NCMScreen screen = NCMScreen.getInstance();
        screen.markLibraryDirty();
        screen.reloadCurrentPanel();
    }

    @Override
    public void panelChanged() {
        NCMScreen.getInstance().reloadCurrentPanel();
    }

    @Override
    public void seekApplied() {
        MusicLyricsPanel.relayoutAfterSeek();
    }

    @Override
    public void lyricsChanged() {
        MusicLyricsPanel.timelineChanged();
    }

    @Override
    public void loginPreview(Thread owner, String nickname, String avatarUrl) {
        LoginRenderer login = currentLogin(owner);
        if (login == null) return;
        if (nickname != null) login.tempUsername = nickname;
        if (avatarUrl == null || login.avatarLoaded) return;
        login.avatarLoaded = true;
        MultiThreadingUtil.runAsync(() -> {
            try (InputStream input = HttpUtils.get(avatarUrl, null)) {
                var image = DynamicTexture.readImage(input);
                MultiThreadingUtil.runOnMainThread(() -> {
                    LoginRenderer current = currentLogin(owner);
                    if (current != null) Textures.loadTextureAsyncly(current.tempAvatar, image);
                    else if (image != null) image.flush();
                });
            } catch (IOException failure) {
                failure.printStackTrace();
            }
        });
    }

    private static LoginRenderer currentLogin(Thread owner) {
        LoginRenderer login = NCMScreen.getInstance().loginRenderer;
        return login != null && login.loginThread == owner && !login.closing ? login : null;
    }

    @Override
    public void sharedProfile(boolean sourceChanged) {
        NCMScreen screen = NCMScreen.getInstance();
        if (sourceChanged) screen.handleSourceChanged();
        else screen.markDirty();
        libraryChanged();
    }

    @Override
    public void sharedSettings(com.google.gson.JsonObject settings) {
        com.muoniumplayer.core.ncm.music.CloudMusic.applySharedSettings(settings);
    }

    @Override
    public void sharedTheme(com.google.gson.JsonObject theme) {
        NCMTheme.applyShared(theme);
    }
}
