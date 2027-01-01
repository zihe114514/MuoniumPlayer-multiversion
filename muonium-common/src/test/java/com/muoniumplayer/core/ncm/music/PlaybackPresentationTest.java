package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.playback.PlaybackWatchdog;

import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import org.junit.jupiter.api.Test;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackPresentationTest {
    @Test void pendingTrackOwnsHighlightButNotAudio() {
        Music old = song(1, "old");
        Music next = song(2, "next");
        PlaybackPresentation snapshot = new PlaybackPresentation(old, next, 42L);
        assertSame(old, snapshot.audibleTrack);
        assertSame(next, snapshot.displayTrack);
        assertEquals("next", snapshot.title);
        assertEquals("album", snapshot.album);
        assertEquals(next.getArtistsName(), snapshot.artists);
        assertFalse(snapshot.isSelected(old));
        assertTrue(snapshot.isSelected(next));
        assertTrue(snapshot.preparing);
        assertEquals(42L, snapshot.requestNanos);
    }

    @Test void stableIdentityDoesNotFlickerWhenMetadataChanges() {
        PlaybackPresentation snapshot = new PlaybackPresentation(null, song(2, "first title"), 42L);
        assertTrue(snapshot.isSelected(song(2, "updated title")));
        assertFalse(snapshot.isSelected(song(3, "first title")));
        assertFalse(snapshot.isSelected(null));
    }

    @Test void emptyAndAudibleOnlyStatesAreSafe() {
        PlaybackPresentation empty = new PlaybackPresentation(null, null, 42L);
        assertFalse(empty.preparing);
        assertEquals("", empty.displayKey());
        assertEquals("", empty.title);
        assertEquals("", empty.album);
        assertEquals("", empty.artists);
        assertFalse(empty.isSelected(song(1, "a")));
        Music audible = song(1, "a");
        PlaybackPresentation playing = new PlaybackPresentation(audible, null, 42L);
        assertSame(audible, playing.displayTrack);
        assertEquals(0L, playing.requestNanos);
        assertTrue(playing.isSelected(audible));
    }

    private static Music song(long id, String title) {
        return new Music(title, title, "", id, Collections.emptyList(), Collections.emptyList(),
                new Album(id, "album", "", Collections.emptyList()),
                180_000L, 0L, 0L, Collections.emptyList());
    }

    @Test void pendingClickCanResumeWithoutChangingTrackOwnership() {
        Music old = song(1, "old"), next = song(2, "new");
        var view = new PlaybackPresentation(old, next, 42L, true);
        assertTrue(view.preparing && view.waitingForResume);
        assertSame(old, view.audibleTrack);
        assertSame(next, view.displayTrack);
        assertFalse(new PlaybackPresentation(old, next, 42L, false).waitingForResume);
        assertFalse(new PlaybackPresentation(old, null, 42L, true).waitingForResume);
    }

    @Test void abandonedAndExpiredPreparationsDoNotWaitForAnotherCompletion() {
        var job = new java.util.concurrent.FutureTask<Void>(() -> null);
        assertNull(PlaybackWatchdog.preparationFailure(job, 89_999_999_999L));
        assertNotNull(PlaybackWatchdog.preparationFailure(job, 90_000_000_000L));
        job.run();
        assertNotNull(PlaybackWatchdog.preparationFailure(job, 1L));
        assertNotNull(PlaybackWatchdog.preparationFailure(null, 1L));
    }
}
