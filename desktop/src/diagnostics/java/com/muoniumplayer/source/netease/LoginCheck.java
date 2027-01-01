package com.muoniumplayer.source.netease;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.muoniumplayer.app.DesktopVersion;
import com.muoniumplayer.library.LibraryTrackJson;
import com.muoniumplayer.player.model.PlayList;
import com.muoniumplayer.settings.AccountStorage;
import com.muoniumplayer.settings.ConfigPaths;
import com.muoniumplayer.settings.UserStorage;
import com.muoniumplayer.source.spi.MuCredentialStore;
import com.muoniumplayer.util.json.JsonUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Exercises the same DTOs and Windows vault as an app login. Never contacts a provider. */
public final class LoginCheck {
    private LoginCheck() {}

    public static void verify() throws IOException {
        Path sandbox = Path.of("").toRealPath();
        Path data = sandbox.resolve("test-user/MuoniumPlayer");
        if (!sandbox.getFileName().toString().startsWith("MuoniumDesktop-check-")
                || !data.getParent().equals(Path.of(System.getenv("LOCALAPPDATA")).toRealPath()))
            throw new IOException("Login checks require a disposable user profile");
        if (!ConfigPaths.sharedAccounts() || !UserStorage.usingSharedSettings()
                || !data.resolve("auth/vault-v1/music_auth.json").equals(ConfigPaths.MUSIC_AUTH)
                || !data.resolve("config/player.json").equals(ConfigPaths.PLAYER.toPath()))
            throw new IOException("Unexpected shared account or settings path");

        var response = JsonParser.parseString("""
                {"data":{"account":{"id":81},"profile":{"userId":81,"nickname":"本地测试","vipType":1,
                "signature":"diagnostic","avatarUrl":""}}}
                """).getAsJsonObject();
        var user = NeteaseAccountRepository.parseLogin(response);
        if (user == null || user.getId() != 81 || !"本地测试".equals(user.getName()) || !user.isVipMember())
            throw new IOException("Login profile did not round-trip");
        var row = new JsonObject();
        row.addProperty("name", "测试歌单");
        row.addProperty("id", 73);
        row.addProperty("subscribed", true);
        row.add("creator", response.getAsJsonObject("data").get("profile"));
        PlayList playlist = JsonUtils.parse(row, PlayList.class);
        if (!user.equals(playlist.getCreator()) || playlist.getId() != 73 || !playlist.isSubscribed())
            throw new IOException("Login playlist did not round-trip");
        var track = LibraryTrackJson.deserializeTrack(JsonParser.parseString("""
                {"id":513,"name":"测试","ar":[{"name":"演唱","id":41}],"al":{"name":"专辑","id":65},"dt":10000}
                """));
        if (track == null || track.getAlbum().getId() != 65 || track.getArtists().get(0).getId() != 41)
            throw new IOException("Song did not round-trip");
        try (var bytes = LoginCheck.class.getResourceAsStream("/muonium/textures/brands/netease.jpg")) {
            if (bytes == null) throw new IOException("Missing local avatar image fixture");
            var avatar = com.muoniumplayer.render.texture.DynamicTexture.readImage(bytes);
            if (avatar == null || avatar.getWidth() < 1) throw new IOException("Avatar JPEG decoding failed");
            var background = com.muoniumplayer.player.cover.MusicCoverService.blurCover(avatar);
            if (background == null || background.getWidth() != avatar.getWidth())
                throw new IOException("Cover preparation failed");
            background.flush();
            avatar.flush();
        }
        Path file = ConfigPaths.MUSIC_AUTH.resolveSibling("login-check.json");
        String fixture = "offline-profile-fixture";
        try {
            new MuCredentialStore(file).setNetease(fixture);
            var restored = new MuCredentialStore(file);
            restored.load();
            if (!fixture.equals(restored.getNeteaseCookie()) ||
                    new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).contains(fixture))
                throw new IOException("Encrypted login round-trip failed");
        } finally {
            if (Files.exists(file)) AccountStorage.remove(file);
        }
        if (Files.exists(file)) throw new IOException("Login cleanup failed");
        System.out.println("PASS account profile, playlists, tracks and protected credentials " + DesktopVersion.VERSION);
    }
}
