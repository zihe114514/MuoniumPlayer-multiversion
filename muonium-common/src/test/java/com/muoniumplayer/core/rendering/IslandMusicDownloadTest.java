package com.muoniumplayer.core.rendering;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class IslandMusicDownloadTest {
    private DownloadDynamicIsland.SecondaryActivity saved;
    private long token;

    @BeforeEach
    void isolate() {
        saved = DownloadDynamicIsland.secondaryActivity();
        if (saved != null) DownloadDynamicIsland.clearSecondaryActivity(saved.key());
    }

    @AfterEach
    void restore() {
        DownloadDynamicIsland.finishMusicDownload(token);
        DownloadDynamicIsland.SecondaryActivity activity = DownloadDynamicIsland.secondaryActivity();
        if (activity != null) DownloadDynamicIsland.clearSecondaryActivity(activity.key());
        if (saved != null) DownloadDynamicIsland.setSecondaryActivity(
                saved.key(), saved.icon(), saved.color(), saved.onActivate());
    }

    @Test
    void oldProgressAndCompletionCannotReplaceOrCloseTheNewDownload() {
        long old = DownloadDynamicIsland.beginMusicDownload(() -> true);
        token = DownloadDynamicIsland.beginMusicDownload(() -> true);
        String key = DownloadDynamicIsland.secondaryActivity().key();
        DownloadDynamicIsland.updateMusicDownload(token, .25);
        DownloadDynamicIsland.updateMusicDownload(old, .95);
        DownloadDynamicIsland.finishMusicDownload(old);
        assertEquals(key, DownloadDynamicIsland.secondaryActivity().key());
        assertEquals(.25, DownloadDynamicIsland.musicDownloadProgress(key, System.currentTimeMillis() + 800));
        assertTrue(DownloadDynamicIsland.isMusicDownloadCurrent(token));
    }

    @Test
    void invalidatedPlaybackDisappearsWithoutWaitingForItsNetworkRead() {
        AtomicBoolean current = new AtomicBoolean(true);
        token = DownloadDynamicIsland.beginMusicDownload(current::get);
        current.set(false);
        assertNull(DownloadDynamicIsland.secondaryActivity());
        DownloadDynamicIsland.updateMusicDownload(token, .9);
        assertFalse(DownloadDynamicIsland.isMusicDownloadCurrent(token));
        assertNull(DownloadDynamicIsland.secondaryActivity());
    }

    @Test
    void lateInvalidRequestCannotClaimThePill() {
        token = DownloadDynamicIsland.beginMusicDownload(() -> true);
        String key = DownloadDynamicIsland.secondaryActivity().key();
        assertEquals(0, DownloadDynamicIsland.beginMusicDownload(() -> false));
        assertEquals(key, DownloadDynamicIsland.secondaryActivity().key());
    }

    @Test
    void rapidSkippingKeepsOneOwnerAndDoesNotQueueOldDownloads() {
        for (int i = 0; i < 200; i++) {
            long old = token;
            token = DownloadDynamicIsland.beginMusicDownload(() -> true);
            DownloadDynamicIsland.finishMusicDownload(old);
            assertTrue(DownloadDynamicIsland.isMusicDownloadCurrent(token));
            assertEquals("music-download:" + token, DownloadDynamicIsland.secondaryActivity().key());
        }
        DownloadDynamicIsland.finishMusicDownload(token);
        assertNull(DownloadDynamicIsland.secondaryActivity());
    }

    @Test
    void progressStartsIndeterminateAndCompletionWaitsForTransferToClose() {
        token = DownloadDynamicIsland.beginMusicDownload(() -> true);
        String key = DownloadDynamicIsland.secondaryActivity().key();
        assertEquals(-1, DownloadDynamicIsland.musicDownloadProgress(key));
        DownloadDynamicIsland.updateMusicDownload(token, 1);
        assertNotNull(DownloadDynamicIsland.secondaryActivity());
        assertEquals(1, DownloadDynamicIsland.musicDownloadProgress(key, System.currentTimeMillis() + 800));
        DownloadDynamicIsland.finishMusicDownload(token);
        assertNull(DownloadDynamicIsland.secondaryActivity());
    }

    @Test
    void finishingDownloadPreservesAnotherActivityOwner() {
        token = DownloadDynamicIsland.beginMusicDownload(() -> true);
        DownloadDynamicIsland.setSecondaryActivity("other-activity", "", 0xFFFFFFFF, null);
        DownloadDynamicIsland.finishMusicDownload(token);
        assertEquals("other-activity", DownloadDynamicIsland.secondaryActivity().key());
    }
    @Test
    void quickDownloadAndDecodeShowEveryStageWithoutBlockingTheWorker() {
        token = DownloadDynamicIsland.beginMusicDownload(() -> true, 1000);
        String key = "music-download:" + token;
        DownloadDynamicIsland.updateMusicDownload(token, 1);
        DownloadDynamicIsland.completeMusicDownload(token, 1010);
        assertEquals(token, DownloadDynamicIsland.beginMusicDecode(() -> true, 1020));
        DownloadDynamicIsland.updateMusicDecode(token, 1);
        DownloadDynamicIsland.completeMusicDecode(token, 1030);
        assertEquals("island-download", DownloadDynamicIsland.secondaryActivity(1100).icon());
        assertTrue(DownloadDynamicIsland.musicDownloadProgress(key, 1100) > 0 && DownloadDynamicIsland.musicDownloadProgress(key, 1100) < .5);
        assertEquals("island-check", DownloadDynamicIsland.secondaryActivity(1800).icon());
        assertTrue(Double.isNaN(DownloadDynamicIsland.musicDownloadProgress(key, 1800)));
        assertEquals("island-decode", DownloadDynamicIsland.secondaryActivity(2300).icon());
        assertTrue(DownloadDynamicIsland.musicDownloadProgress(key, 2300) > 0 && DownloadDynamicIsland.musicDownloadProgress(key, 2300) < .5);
        assertEquals("island-check", DownloadDynamicIsland.secondaryActivity(2900).icon());
        assertNotNull(DownloadDynamicIsland.secondaryActivity(3549));
        assertNull(DownloadDynamicIsland.secondaryActivity(3550));
    }

    @Test
    void cachedSourceStartsWithDecodeAndDoesNotInventADownload() {
        token = DownloadDynamicIsland.beginMusicDecode(() -> true, 1000);
        assertEquals("island-decode", DownloadDynamicIsland.secondaryActivity(1000).icon());
        DownloadDynamicIsland.completeMusicDecode(token, 1020);
        assertEquals("island-decode", DownloadDynamicIsland.secondaryActivity(1599).icon());
        assertEquals("island-check", DownloadDynamicIsland.secondaryActivity(1600).icon());
        assertNull(DownloadDynamicIsland.secondaryActivity(2320));
    }

    @Test
    void successfulDownloadShowsCheckButFailureNeverDoes() {
        token = DownloadDynamicIsland.beginMusicDownload(() -> true, 1000);
        DownloadDynamicIsland.completeMusicDownload(token, 1200);
        assertEquals("island-download", DownloadDynamicIsland.secondaryActivity(1749).icon());
        assertEquals("island-check", DownloadDynamicIsland.secondaryActivity(1750).icon());
        assertNull(DownloadDynamicIsland.secondaryActivity(2470));
        token = DownloadDynamicIsland.beginMusicDownload(() -> true, 3000);
        DownloadDynamicIsland.finishMusicDownload(token);
        assertNull(DownloadDynamicIsland.secondaryActivity(3001));
    }

    @Test
    void replacedDecodeAndCompletionCannotResurrectTheirOldPill() {
        long old = DownloadDynamicIsland.beginMusicDecode(() -> true, 1000);
        DownloadDynamicIsland.completeMusicDecode(old, 1020);
        token = DownloadDynamicIsland.beginMusicDownload(() -> true, 1100);
        DownloadDynamicIsland.updateMusicDecode(old, 1);
        DownloadDynamicIsland.completeMusicDecode(old, 1200);
        assertEquals("music-download:" + token, DownloadDynamicIsland.secondaryActivity(3000).key());
        assertEquals("island-download", DownloadDynamicIsland.secondaryActivity(3000).icon());
    }

}
