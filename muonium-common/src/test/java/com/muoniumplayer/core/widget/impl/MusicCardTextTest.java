package com.muoniumplayer.core.widget.impl;

import com.muoniumplayer.core.rendering.entities.impl.ScrollText;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MusicCardTextTest {
    @Test
    void clocksAreIndependentAcrossSecondBoundariesAndSeeks() {
        MusicCardText card = new MusicCardText();
        String last = card.elapsed.label(59_000);
        assertEquals("00:59", last);
        assertEquals("100:01", card.total.label(6_001_500));
        assertSame(last, card.elapsed.label(59_999.9));
        assertEquals("01:00", card.elapsed.label(60_000));
        assertEquals("00:00", card.elapsed.label(0));
        assertEquals("00:59", card.elapsed.label(59_900));
    }

    @Test
    void preparingAndLyricTransitionsRefreshOnlyTheirOwnState() {
        MusicCardText card = new MusicCardText();
        String first = card.artist("A", true);
        assertEquals("准备播放 · A", first);
        assertSame(first, card.artist(new String("A"), true));
        assertEquals("A", card.artist("A", false));
        assertEquals("准备播放 · B", card.artist("B", true));
        ScrollText text = new ScrollText();
        card.scroll(text, true, 1234);
        assertEquals(1_234_000_000L, text.anim.getDuration());
        card.scroll(text, false, 0);
        assertEquals(0L, text.anim.getDuration());
    }
}
