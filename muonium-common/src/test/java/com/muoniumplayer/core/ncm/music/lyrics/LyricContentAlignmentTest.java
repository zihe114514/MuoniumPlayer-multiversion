package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.screens.ncm.LyricLine;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static com.muoniumplayer.core.ncm.music.lyrics.LyricContentCheck.Verdict.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LyricContentAlignmentTest {
    private static final String[] VERSE = {
            "The blue train leaves the station", "An empty bench waits in London",
            "The weather turns in the evening", "The tower shines across the river",
            "A golden leaf sweeps through the air", "The late bell rings across the valley",
            "I take the road beneath a rising moon", "Then see the sunrise from the window"
    };

    private static List<LyricLine> lyrics(long start, long gap, String... text) {
        var result = new java.util.ArrayList<LyricLine>();
        for (int i = 0; i < text.length; i++) result.add(new LyricLine(start + i * gap, text[i]));
        return result;
    }

    @Test void disallowsReorderedLyricsEvenWhenEveryLineExists() {
        var reordered = VERSE.clone();
        java.util.Collections.reverse(Arrays.asList(reordered));
        assertEquals(TEXT_CONFLICT, LyricContentCheck.check(lyrics(0, 5000, VERSE), lyrics(0, 5000, reordered)).verdict);
    }

    @Test void repeatedChorusCannotBeReusedForEveryOccurrence() {
        var complete = lyrics(0, 5000, "A silver bell on the shore", "We make our way home",
                "Night follows day", "We make our way home", "Night follows day", "We make our way home",
                "Night follows day", "We make our way home", "Night follows day", "We make our way home", "Night follows day");
        var missing = lyrics(0, 5000, "A silver bell on the shore", "We make our way home", "Night follows day",
                "Night follows day");
        assertEquals(TEXT_CONFLICT, LyricContentCheck.check(complete, missing).verdict);
    }

    @Test void catchesConstantShiftAndTempoChange() {
        var reference = lyrics(2500, 6000, VERSE);
        var shifted = LyricContentCheck.check(reference, lyrics(7000, 6000, VERSE));
        assertEquals(TIMING_CONFLICT, shifted.verdict);
        assertEquals(4500L, shifted.offsetMs);
        var stretched = LyricContentCheck.check(reference, lyrics(500, 6560, VERSE));
        assertEquals(TIMING_CONFLICT, stretched.verdict);
        assertTrue(stretched.driftMs > 1800);
    }

    @Test void goodContentAndModestJitterStayVerified() {
        var reference = lyrics(0, 5000, VERSE);
        var candidate = lyrics(420, 5000, VERSE);
        candidate.get(2).timestamp += 350;
        candidate.get(6).timestamp -= 320;
        candidate.get(3).lyric = "The tower shines acros the river";
        var result = LyricContentCheck.check(reference, candidate);
        assertEquals(VERIFIED, result.verdict);
        assertEquals(7, result.timingAnchors);
    }

    @Test void toleratesOrdinaryLineWrapping() {
        var candidate = lyrics(350, 5000, VERSE);
        candidate.get(2).lyric = "The weather turns";
        candidate.add(3, new LyricLine(candidate.get(2).timestamp + 1300, "in the evening"));
        assertEquals(VERIFIED, LyricContentCheck.check(lyrics(0, 5000, VERSE), candidate).verdict);
    }

    @Test void unrelatedScriptsAndUntimedTextCannotVerify() {
        var translation = lyrics(0, 5000, "蓝色列车驶出车站", "伦敦空着一张长椅", "傍晚天气变了",
                "塔在河那边闪耀", "金色树叶迎风扫过", "山谷响起晚钟", "月亮升起时我踏上路", "我从窗口看见日出");
        assertEquals(INSUFFICIENT, LyricContentCheck.check(lyrics(0, 5000, VERSE), translation).verdict);
        assertEquals(INSUFFICIENT, LyricContentCheck.check(lyrics(0, 5000, VERSE), lyrics(0, 0, VERSE)).verdict);
    }

    @Test void wholeSongRepeatedCanStillVerifyWhenThereAreIndependentAnchors() {
        var reference = lyrics(0, 5000, "The lights come on", "A newspaper lies on the road",
                "The lights come on", "Clouds race westward", "The lights come on",
                "Suddenly quiet", "Before the day is over");
        var candidate = lyrics(250, 5000, "The lights come on", "A newspaper lies on the road",
                "The lights come on", "Clouds race westward", "The lights come on",
                "Suddenly quiet", "Before the day is over");
        var result = LyricContentCheck.check(reference, candidate);
        assertEquals(VERIFIED, result.verdict);
        assertEquals(4, result.timingAnchors);
    }
}
