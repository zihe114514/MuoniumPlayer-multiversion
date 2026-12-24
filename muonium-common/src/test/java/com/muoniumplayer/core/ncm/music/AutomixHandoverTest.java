package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.automix.planning.AutomixPlan;
import org.junit.jupiter.api.Test;
import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AutomixHandoverTest {
    private static final AutomixPlan ANALYZED = new AutomixPlan(12000L, 8000L, 4000L,
            1f, false, false, 1f, false, 0L, 0f, "test");

    @Test void rapidPlainSkipStaysShortAndAnEndedDeckNeverMutesTheNewAttack() throws Exception {
        assertEquals(180L, AutomixHandover.resolve(ANALYZED, 180, false, false, false, 300).overlapMillis());
        for (boolean enabled : new boolean[]{false, true}) {
            var ended = AutomixHandover.resolve(ANALYZED, 1200, false, enabled, true, 0);
            assertTrue(ended.manual());
            assertFalse(ended.processing());
            assertEquals(0, ended.overlapMillis());
            Deck incoming = deck();
            assertTrue(ended.prepare(incoming));
            assertTrue(ended.start(deck(), incoming, false, false));
            assertEquals(1f, incoming.gain);
        }
    }

    @Test void endedNaturalStartsAtFullGainWithoutAnArtificialFade() throws Exception {
        Deck outgoing = deck(), incoming = deck();
        for (boolean enabled : new boolean[]{false, true}) {
            var ended = AutomixHandover.resolve(ANALYZED, 1200, true, enabled, true, 0);
            assertEquals(0, ended.overlapMillis());
            assertTrue(ended.prepare(incoming));
            assertTrue(ended.start(outgoing, incoming, false, false));
            assertEquals(1f, incoming.gain);
        }
        var overlap = AutomixHandover.resolve(ANALYZED, 1200, true, true, false, 1200);
        assertTrue(overlap.start(outgoing, incoming, false, false));
        assertEquals(0f, incoming.gain);
    }

    @Test void naturalOverlapAndLateAutomaticFireStayDistinct() {
        assertSame(ANALYZED, resolve(0, false, 15000).plan());
        assertEquals(8000, resolve(0, false, 15000).overlapMillis());
        assertEquals(2100, resolve(0, false, 2100).overlapMillis());
        assertEquals(700, resolve(0, false, 399).overlapMillis());
        assertEquals(700, AutomixHandover.resolve(ANALYZED, 0, false, true, true, 2000).overlapMillis());
        AutomixHandover natural = resolve(1200, true, 0);
        assertEquals(1200, natural.overlapMillis());
        assertFalse(natural.manual());
        assertFalse(natural.processing());
        assertFalse(natural.rewind());
    }

    @Test void manualReuseResetsAnalyzedCueEvenWhenEffectsWereDisabled() throws Exception {
        Deck deck = deck();
        AutomixHandover plain = AutomixHandover.resolve(ANALYZED, 1200, false, false, false, 4000);
        assertTrue(plain.prepare(deck));
        assertEquals(List.of("reset", "cue:0.0"), deck.events);
        assertFalse(plain.processing());
        assertEquals(0L, plain.plan().incomingCueMillis);
        deck.events.clear();
        AutomixHandover prepared = AutomixHandover.resolve(AutomixPlan.manualQuickMix(1200), 1200,
                false, true, false, 4000);
        assertTrue(prepared.prepare(deck));
        assertEquals(List.of("reset", "enable"), deck.events);
        deck.failCue = true;
        assertFalse(plain.prepare(deck), "Failed stream priming must not fall through to play()");
    }

    @Test void firstBlockAndPrerollRespectExistingReader() throws Exception {
        Deck outgoing = deck(), incoming = deck();
        AutomixHandover handover = resolve(0, false, 9000);
        assertTrue(handover.start(outgoing, incoming, false, false));
        assertEquals(List.of("volume", "speed", "bass", "duck", "mid", "high", "gain", "start"), incoming.events);
        incoming.events.clear();
        assertTrue(handover.start(outgoing, incoming, true, false));
        assertFalse(incoming.events.contains("start"));
        incoming.events.clear();
        incoming.reject = true;
        assertFalse(handover.start(outgoing, incoming, true, true));
        assertEquals("start", incoming.events.get(incoming.events.size() - 1));
        assertTrue(outgoing.events.isEmpty());
    }

    private static AutomixHandover resolve(long override, boolean natural, long left) {
        return AutomixHandover.resolve(ANALYZED, override, natural, true, false, left);
    }

    // 与手动选曲测试一样绕过真实解码器构造，覆盖播放命令的实际调用顺序。
    static Deck deck() throws Exception {
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Deck deck = (Deck) ((sun.misc.Unsafe) field.get(null)).allocateInstance(Deck.class);
        deck.events = new ArrayList<>();
        return deck;
    }

    static final class Deck extends AudioPlayer {
        List<String> events;
        boolean failCue, reject;
        float gain;
        private Deck() { super((File) null); }
        @Override public boolean isUsable() { return true; }
        @Override public boolean isPrepared() { return !failCue; }
        @Override public void resetAutomixProcessing() { events.add("reset"); }
        @Override void enableManualTransitionProcessing() { events.add("enable"); }
        @Override public void prepareStart(float ms) { events.add("cue:" + ms); }
        @Override public void setVolume(float v) { events.add("volume"); }
        @Override public boolean applyUserSpeed(float s, int n, boolean p) { events.add("speed"); return true; }
        @Override public void setBassGainDb(float v) { events.add("bass"); }
        @Override public void setVocalDuckDepth(float v) { events.add("duck"); }
        @Override public void setMidGainDb(float v) { events.add("mid"); }
        @Override public void setHighGainDb(float v) { events.add("high"); }
        @Override float appliedTrackLoudnessGain() { return 1f; }
        @Override public void setFadeGain(float v) { gain = v; events.add("gain"); }
        @Override public void startPrepared() { events.add("start"); }
        @Override public boolean isPausing() { return reject; }
    }
}
