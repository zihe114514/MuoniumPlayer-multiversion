package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.UnifiedMusicSearchService;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** 单次查询的不可变输入。工作线程不读取控件，成功和失败都在主线程发布。 */
record SearchQuery(MusicPlatform platform, UnifiedMusicSearchService.Category category,
                   String keyword, int offset) {
    static boolean supportsCategory(MusicPlatform platform, UnifiedMusicSearchService.Category category) {
        if (UnifiedMusicSearchService.supports(platform)) return true;
        if (category == UnifiedMusicSearchService.Category.SONG) return true;
        return category == UnifiedMusicSearchService.Category.PLAYLIST
                && UnifiedMusicSearchService.supportsPlaylistSearch(platform);
    }

    void execute(BooleanSupplier current, BiConsumer<UnifiedMusicSearchService.Page, String> publish) {
        long start = System.nanoTime();
        MultiThreadingUtil.runAsync(() -> {
            if (!current.getAsBoolean()) return;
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
            MultiThreadingUtil.runOnMainThread(() -> {
                if (UnifiedMusicSearchService.supports(platform))
                    com.muoniumplayer.core.ncm.music.PlaybackPerformance.elapsed(
                            com.muoniumplayer.core.ncm.music.PlaybackPerformance.Metric.SEARCH, start);
                publish.accept(result, error);
            });
        });
    }
}
