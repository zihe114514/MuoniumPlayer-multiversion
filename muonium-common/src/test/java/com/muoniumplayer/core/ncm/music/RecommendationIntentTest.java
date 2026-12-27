package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;
import com.muoniumplayer.core.ncm.music.dto.Music;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RecommendationIntentTest {
    @Test void newSelectionAndAccountSwitchBothInvalidateTheOldIntent() {
        MusicSourceIdentity source = MusicSourceIdentity.current();
        long request = RecommendationIntent.current();
        assertTrue(RecommendationIntent.matches(request, source));
        long newer = RecommendationIntent.invalidate();
        assertFalse(RecommendationIntent.matches(request, source));
        assertTrue(RecommendationIntent.matches(newer, source));
        HomeRecommendations.invalidate(source.platform());
        assertFalse(RecommendationIntent.matches(newer, source));
    }

    @Test void qqPageKeepsUnplayedTracksInOrderWithoutRepeats() {
        Music a = new Music("a", "a", "", 1L, List.of(), List.of(), null, 1L, 0L, 0L, List.of());
        Music b = new Music("b", "b", "", 2L, List.of(), List.of(), null, 1L, 0L, 0L, List.of());
        Music c = new Music("c", "c", "", 3L, List.of(), List.of(), null, 1L, 0L, 0L, List.of());
        var remaining = PersonalFmManager.radarRemainder(List.of(a, b, b, a, c));
        assertEquals(List.of(b, c), remaining);
        assertEquals(List.of(c), PersonalFmManager.radarRemainder(remaining));
        assertTrue(PersonalFmManager.radarRemainder(List.of(c)).isEmpty());
    }

    @Test void supportedRecommendationSourcesHaveIndependentRouting() {
        assertTrue(PersonalFmManager.isFmSource(MusicPlatform.QQ));
        assertTrue(PersonalFmManager.isFmSource(MusicPlatform.NETEASE));
        assertTrue(PersonalFmManager.isFmSource(MusicPlatform.KUGOU));
        assertTrue(PersonalFmManager.isFmSource(MusicPlatform.QISHUI));
        assertFalse(PersonalFmManager.isFmSource(MusicPlatform.LOCAL));
    }
}
