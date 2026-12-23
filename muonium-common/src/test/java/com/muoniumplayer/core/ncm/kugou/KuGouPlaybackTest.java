package com.muoniumplayer.core.ncm.kugou;

import com.google.gson.JsonParser;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static com.muoniumplayer.core.ncm.kugou.KuGouMusicApi.PlaybackFailure.*;
import static com.muoniumplayer.core.ncm.kugou.KuGouQuality.*;
import static org.junit.jupiter.api.Assertions.*;

class KuGouPlaybackTest {
    private static final String STANDARD_HASH = "a".repeat(32);
    private static final String HIGH_HASH = "b".repeat(32);
    private static final String FLAC_HASH = "c".repeat(32);
    private static final String GOOD = "https://example.com/v3/" + STANDARD_HASH + "/a.ogg";
    private static final String WRONG = "https://example.com/v3/" + HIGH_HASH + "/b.ogg";

    @Test
    void usableAddressWinsOverStatusAndCanComeFromAnyOfTheThreeFields() {
        assertEquals(GOOD, parse("{" + "\"status\":0,\"url\":\"" + GOOD + "\"}").stream().url);
        var stream = parse("""
                {"status":0,"url":[null,123,"file:///tmp/a","%s"],
                 "backup_url":["%s","%s"],"backupdownurl":"https://b.example.com/a.ogg?ticket=test", "extName":"flac"}
                """.formatted(WRONG, GOOD, GOOD)).stream();
        assertEquals(GOOD, stream.url);
        assertEquals("ogg", stream.format);
        assertEquals(STANDARD, stream.quality);
        assertEquals(List.of("https://b.example.com/a.ogg?ticket=test"),
                stream.backups.stream().map(backup -> backup.url).toList());
    }

    @Test
    void matchingPathCannotOverrideWrongReportedHashAndViceVersa() {
        assertNull(parse("{\"hash\":\"" + HIGH_HASH + "\",\"url\":\"" + GOOD + "\"}").stream());
        assertNull(parse("{\"hash\":\"" + STANDARD_HASH + "\",\"url\":\"" + WRONG + "\"}").stream());
        assertNotNull(parse("{\"std_hash\":\"" + HIGH_HASH + "\",\"url\":\"" + GOOD + "\"}").stream());
    }

    @Test
    void mapsOnlyRecognizableFailuresToActionableHints() {
        assertEquals(ACCOUNT, parse("{\"fail_process\":[\"pkg\",\"buy\"]}").failure());
        assertEquals(VERIFICATION, parse("{\"errmsg\":\"请进行安全验证\",\"fail_process\":[\"vip\"]}").failure());
        assertEquals(LOGIN, parse("{\"message\":\"登录已失效\"}").failure());
        var unknown = parse("{\"error_code\":20006,\"message\":\"internal details\"}").failure();
        assertEquals(UNAVAILABLE, unknown);
        assertFalse(unknown.hint().contains("internal details"));
        assertEquals(CONNECTION, KuGouMusicApi.parsePlaybackResponse(null, STANDARD_HASH, STANDARD).failure());
    }

    @Test
    void privilegeProbePairsNamedFilesWithoutMistakingOggForRegularTiers() {
        var node = JsonParser.parseString("""
                {"trans_param":{"ogg_128_hash":"%s","ogg_320_hash":"%s"},
                 "relate_goods":[{"quality":"320","hash":"%s","privilege":0}]}
                """.formatted(STANDARD_HASH, FLAC_HASH, HIGH_HASH)).getAsJsonObject();
        var privilege = new KuGouMusicApi.Privilege();
        KuGouMusicApi.parseRelateGoods(node, privilege);
        KuGouMusicApi.parseFreeListenHashes(node, privilege);
        KuGouMusicApi.collectQualityFields(node, privilege, 0);
        assertEquals(STANDARD_HASH, privilege.freeListenOggHash);
        assertEquals(HIGH_HASH, privilege.hashesByQuality.get(HIGH.key()));
        assertFalse(privilege.hashesByQuality.containsKey(STANDARD.key()));
    }

    @Test
    void probeRetriesOnlyNewPairsAndOldCdnIsAfterBothModernRoutes() {
        var track = track();
        List<String> calls = new ArrayList<>();
        var result = KuGouMusicApi.resolvePlayback(track, FLAC, () -> {
            calls.add("probe");
            track.hashesByQuality.put(HIGH.key(), HIGH_HASH);
        }, false, true, quality -> false, (song, hash, quality, hashOnly) -> {
            calls.add("gateway:" + quality.key() + ":" + hash.charAt(0));
            assertFalse(hashOnly);
            return KuGouMusicApi.PlaybackResult.failed(UNAVAILABLE);
        }, (song, hash, quality) -> {
            calls.add("auth:" + quality.key() + ":" + hash.charAt(0));
            return null;
        }, (song, hash, br) -> {
            calls.add("legacy:" + br + ":" + hash.charAt(0));
            return br.equals("128") ? new KuGouMusicApi.Stream(GOOD, "ogg") : null;
        });
        assertEquals(STANDARD, result.stream().quality);
        assertEquals(List.of("gateway:flac:c", "gateway:128:a", "probe", "gateway:320:b",
                "auth:flac:c", "auth:320:b", "auth:128:a", "legacy:flac:c", "legacy:hq:b", "legacy:128:a"), calls);
    }

    @Test
    void retriesSameStandardFileOnceWithIdsCleared() {
        var track = track();
        track.mixSongId = "42";
        var calls = new ArrayList<String>();
        var result = KuGouMusicApi.resolvePlayback(track, FLAC, null, false, false, q -> false,
                (song, hash, quality, hashOnly) -> {
                    calls.add(quality.key() + ":" + hashOnly);
                    return hashOnly ? parse("{\"url\":\"" + GOOD + "\"}")
                            : KuGouMusicApi.PlaybackResult.failed(UNAVAILABLE);
                }, (s, h, q) -> fail("auth disabled"), (s, h, q) -> fail("no need to try legacy"));
        assertEquals(GOOD, result.stream().url);
        assertEquals(List.of("flac:false", "128:false", "128:true"), calls);
        assertEquals("42", track.mixSongId, "原曲 ID 不被备用请求污染");
    }

    @Test
    void gatewayOutageStillFallsBackToLegacyWithListedHash() {
        var track = track();
        track.hashesByQuality.put(STANDARD.key(), HIGH_HASH);
        var result = KuGouMusicApi.resolvePlayback(track, STANDARD, null, false, false, q -> false,
                (song, hash, quality, hashOnly) -> {
                    assertEquals(HIGH_HASH, hash);
                    assertFalse(hashOnly);
                    return KuGouMusicApi.PlaybackResult.failed(CONNECTION);
                }, (s, h, q) -> fail("auth disabled"), (song, hash, br) -> {
                    assertEquals(STANDARD_HASH, hash);
                    assertEquals("128", br);
                    return new KuGouMusicApi.Stream(GOOD, "ogg");
                });
        assertEquals(GOOD, result.stream().url);
    }

    @Test
    void conceptFreeListenUsesItsOwnHashEvenWhenRegularTiersAreLocked() {
        var track = track();
        track.freeListenOggHash = STANDARD_HASH;
        track.hash = HIGH_HASH;
        var result = KuGouMusicApi.resolvePlayback(track, FLAC, null, true, true, q -> true,
                (s, h, q, ids) -> fail("free listen ran first"), (song, hash, quality) -> {
                    assertEquals(track.freeListenOggHash, hash);
                    assertEquals(STANDARD, quality);
                    return parse("{\"url\":\"" + GOOD + "\"}");
                }, (s, h, q) -> fail("no need to try legacy"));
        assertEquals("ogg", result.stream().format);
    }

    @Test
    void conceptAuthMissFallsThroughButVerificationStopsRequests() {
        var track = track();
        var calls = new ArrayList<String>();
        var result = KuGouMusicApi.resolvePlayback(track, FLAC, () -> fail("must not probe"), true, true, q -> false,
                (s, h, q, ids) -> {
                    calls.add("gateway:" + q.key());
                    return KuGouMusicApi.PlaybackResult.failed(VERIFICATION);
                }, (s, h, q) -> {
                    calls.add("auth:" + q.key());
                    return KuGouMusicApi.PlaybackResult.failed(UNAVAILABLE);
                }, (s, h, q) -> fail("must not try legacy"));
        assertEquals(VERIFICATION, result.failure());
        assertEquals(List.of("auth:flac", "gateway:flac"), calls);
    }

    @Test
    void roomStreamDoesNotStartLocalStandardRecovery() {
        Music song = Music.fromKuGouTrack(track());
        song.setPartyStreamUrl(GOOD);
        song.setPartyStreamType("ogg");
        var shared = song.getPlayUrl();
        assertEquals(GOOD, shared.getA());
        assertTrue(Music.kuGouBackupUrls(shared).isEmpty());
        assertNull(song.kuGouStandardRecoveryUrl(shared));
    }

    @Test
    void preparationTriesOriginalBackupsBeforeStandardRecovery() throws Exception {
        String source = Files.readString(ProjectPaths.sharedJava()
                .resolve("com/muoniumplayer/core/ncm/music/PlaybackDeckFactory.java"));
        int start = source.indexOf("static File getMusicFile(");
        int end = source.indexOf("private static File getValidationFallbackFile(", start);
        assertTrue(start >= 0 && end > start);
        String preparation = source.substring(start, end);
        int backups = preparation.indexOf("Music.kuGouBackupUrls(playUrl)");
        int recovery = preparation.indexOf("song.kuGouStandardRecoveryUrl(playUrl)");
        assertTrue(backups >= 0 && recovery > backups);
        assertTrue(preparation.contains("true, forceReload, KUGOU_RECOVERY_QUALITY"),
                "回退不能写进请求的无损缓存");
    }

    private static KuGouMusicApi.Track track() {
        var track = new KuGouMusicApi.Track();
        track.hash = STANDARD_HASH;
        track.hashLossless = FLAC_HASH;
        return track;
    }

    private static KuGouMusicApi.PlaybackResult parse(String json) {
        return KuGouMusicApi.parsePlaybackResponse(JsonParser.parseString(json).getAsJsonObject(), STANDARD_HASH, STANDARD);
    }
}
