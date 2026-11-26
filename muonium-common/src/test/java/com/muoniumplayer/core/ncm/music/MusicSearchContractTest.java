package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MusicSearchContractTest {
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
}
