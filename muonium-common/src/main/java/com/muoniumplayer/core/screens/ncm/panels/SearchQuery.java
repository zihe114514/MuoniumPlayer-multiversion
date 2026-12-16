package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.function.BiConsumer;

/** 单次查询的不可变输入。工作线程不读取控件，成功和失败都在主线程发布。 */
record SearchQuery(MusicPlatform platform, UnifiedMusicSearchService.Category category,
                   String keyword, int offset) {
    static boolean supportsCategory(MusicPlatform platform, UnifiedMusicSearchService.Category category) {
        if (UnifiedMusicSearchService.supports(platform)) return true;
        if (category == UnifiedMusicSearchService.Category.SONG) return true;
        return category == UnifiedMusicSearchService.Category.PLAYLIST
                && UnifiedMusicSearchService.supportsPlaylistSearch(platform);
    }

    void execute(BiConsumer<UnifiedMusicSearchService.Page, String> publish) {
        MultiThreadingUtil.runAsync(() -> {
            UnifiedMusicSearchService.Page page = null;
            String failure = null;
            try {
                page = UnifiedMusicSearchService.supports(platform)
                        ? UnifiedMusicSearchService.search(platform, category,
                                this.keyword, offset, UnifiedMusicSearchService.DEFAULT_PAGE_SIZE)
                        : UnifiedMusicSearchService.searchFallback(platform, category,
                                this.keyword);
            } catch (Throwable throwable) {
                failure = throwable.getMessage();
                System.err.println("[Music/Search] search failed: " + throwable);
            }
            UnifiedMusicSearchService.Page result = page;
            String error = failure;
            MultiThreadingUtil.runOnMainThread(() -> publish.accept(result, error));
        });
    }
}
