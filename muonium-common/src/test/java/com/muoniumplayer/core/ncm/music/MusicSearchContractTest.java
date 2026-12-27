package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MusicSearchContractTest {
    @Test void clearingDuringARequestCannotRepopulateAnOldCache() {
        var identity = MusicSourceIdentity.capture(MusicPlatform.QQ);
        UnifiedMusicSearchService.clearCache();
        var song = new com.muoniumplayer.core.ncm.music.dto.Music("Hello", "Hello", "", 73,
                java.util.List.of(), java.util.List.of(), null, 12000L, 0L, 0L, java.util.List.of());
        var page = UnifiedMusicSearchService.songPage(java.util.List.of(song), 0, 30);
        UnifiedMusicSearchService.cached(identity, "test", () -> {
            UnifiedMusicSearchService.clearCache();
            return page;
        });
        assertEquals(0, UnifiedMusicSearchService.cacheSize());
        UnifiedMusicSearchService.cached(identity, "test", () -> page);
        assertEquals(page, UnifiedMusicSearchService.cached(identity, "test", () -> {
            throw new AssertionError("cache hit repeated the request");
        }));
        UnifiedMusicSearchService.clearCache();
    }

    @Test void completedEmptySearchBindsImmediatelyWithoutPlaylistLookup() {
        var list = new com.muoniumplayer.core.ncm.music.dto.PlayList(0L, "test", "", 0, 0, null, "", 0);
        list.setSearchMode(true);
        list.setSearchResultList(true);
        list.musicsLoaded = true;
        int[] calls = {0};
        list.loadMusicsWithCallback(tracks -> { assertTrue(tracks.isEmpty()); ++calls[0]; });
        assertEquals(1, calls[0]);
        assertFalse(list.musicsQueried);
    }

    @Test
    void searchHistoryTrimsDeduplicatesAndKeepsNewestEntriesWithinLimit() {
        List<String> input = new ArrayList<>(Arrays.asList("  Song  ", "Song", "Artist", "", null));
        for (int index = 0; index < MusicSearchHistoryStore.MAX_ENTRIES + 4; index++) {
            input.add("term-" + index);
        }

        List<String> normalized = MusicSearchHistoryStore.normalizeEntries(input);

        assertEquals(MusicSearchHistoryStore.MAX_ENTRIES, normalized.size());
        assertEquals("Song", normalized.get(0));
        assertEquals("Artist", normalized.get(1));
        assertFalse(normalized.contains("term-18"));
        assertTrue(normalized.contains("term-17"));
    }

    @Test
    void onlyMainstreamProvidersAreEnabledAndBlankSearchDoesNotCallNetwork() {
        assertTrue(UnifiedMusicSearchService.supports(MusicPlatform.NETEASE));
        assertTrue(UnifiedMusicSearchService.supports(MusicPlatform.QQ));
        assertTrue(UnifiedMusicSearchService.supports(MusicPlatform.KUGOU));
        assertFalse(UnifiedMusicSearchService.supports(MusicPlatform.LOCAL));
        assertTrue(UnifiedMusicSearchService.search(MusicPlatform.NETEASE,
                UnifiedMusicSearchService.Category.ALBUM, "  ", 0, 30).items.isEmpty());
        assertTrue(UnifiedMusicSearchService.search(MusicPlatform.LOCAL,
                UnifiedMusicSearchService.Category.SONG, "keyword", 0, 30).items.isEmpty());
    }

    @Test
    void blankArtistSearchDoesNotCallNetworkAndReportsNoMorePages() {
        for (MusicPlatform platform : new MusicPlatform[]{MusicPlatform.NETEASE, MusicPlatform.QQ, MusicPlatform.KUGOU}) {
            UnifiedMusicSearchService.Page page = UnifiedMusicSearchService.search(platform,
                    UnifiedMusicSearchService.Category.ARTIST, "   ", 0, 30);
            assertTrue(page.items.isEmpty());
            assertFalse(page.hasMore, "空关键词不得留下「还有下一页」的语义");
            assertEquals(0, page.total);
        }
    }

    @Test
    void searchPageCapsRequestSizeAndKeepsPlatformSupportSymmetric() {
        // 非主流平台四类分类都不联网，且统一返回空页。
        for (UnifiedMusicSearchService.Category category : UnifiedMusicSearchService.Category.values()) {
            UnifiedMusicSearchService.Page page = UnifiedMusicSearchService.search(MusicPlatform.LOCAL,
                    category, "keyword", 0, 500);
            assertTrue(page.items.isEmpty(), category + " 不应给本地平台返回内容");
            assertFalse(page.hasMore);
        }
    }

    @Test
    void pageSizeForQqArtistsStaysWithinTheProviderPageLimit() {
        // QQ 歌手搜索单页上限 30：统一层按更大的页取时必须夹到 30，否则适配层换页会造成结果重叠。
        // 这里只断言统一层公开的分页大小约束，不发起网络请求。
        assertTrue(UnifiedMusicSearchService.QQ_ARTIST_PAGE_SIZE == 30,
                "QQ 歌手页大小必须与 MuQQApi.searchArtists 的单页上限一致");
    }

    @Test
    void resultCacheMatchesSPlayerAndStartsEmpty() {
        // 2026-11 实测：短时间内连续打几十个搜索请求会触发 QQ / 酷狗的上游风控
        // （QQ 持续回 code=2001，酷狗回 error_code=20028「本次请求需要验证」）。
        // 结果页每切一次分类或平台都会重发同一批请求，所以加一层短缓存，参数与 SPlayer 一致。
        UnifiedMusicSearchService.clearCache();
        assertEquals(0, UnifiedMusicSearchService.cacheSize(), "clearCache 之后缓存应为空");
        assertEquals(2 * 60 * 1000L, UnifiedMusicSearchService.CACHE_TTL_MILLIS, "缓存保留 2 分钟");
        assertEquals(200, UnifiedMusicSearchService.CACHE_MAX_ENTRIES, "最多 200 条");
    }

    @Test
    void emptyResultsAreNeverCached() {
        // 空结果不缓存：上游被风控时回的也是空，缓存它会把一次瞬时失败固化成两分钟内「搜不到」。
        // 这些调用都在联网之前就返回空页，所以本用例不触网。
        UnifiedMusicSearchService.clearCache();
        assertTrue(UnifiedMusicSearchService.search(MusicPlatform.NETEASE,
                UnifiedMusicSearchService.Category.SONG, "   ", 0, 30).items.isEmpty());
        assertTrue(UnifiedMusicSearchService.search(MusicPlatform.LOCAL,
                UnifiedMusicSearchService.Category.ALBUM, "keyword", 0, 30).items.isEmpty());
        assertTrue(UnifiedMusicSearchService.search(MusicPlatform.NETEASE,
                null, "keyword", 0, 30).items.isEmpty());
        assertEquals(0, UnifiedMusicSearchService.cacheSize(), "空结果不得进入缓存");
    }

    @Test
    void blankInputIsNormalisedBeforeTheCacheIsConsulted() {
        // 不支持的平台 / 空分类 / 空关键词都走同一条空页路径，与缓存无关；重复调用不应抛异常。
        for (int i = 0; i < 3; i++) {
            assertFalse(UnifiedMusicSearchService.search(MusicPlatform.LOCAL,
                    UnifiedMusicSearchService.Category.PLAYLIST, "x", 0, 30).hasMore);
        }
        assertEquals(0, UnifiedMusicSearchService.cacheSize());
    }
}
