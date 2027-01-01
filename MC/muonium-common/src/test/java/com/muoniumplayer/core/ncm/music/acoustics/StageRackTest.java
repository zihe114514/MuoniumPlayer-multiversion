package com.muoniumplayer.core.ncm.music.acoustics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StageRackTest {
    private static SpeakerState box(double x, double z) {
        return SpeakerState.place(x, 0, z, "overworld");
    }

    private static final SpeakerLayout PAIR = new SpeakerLayout(box(-4, 0), box(4, 0));
    private static final SpeakerLayout RIG = StagePlan.arrange(PAIR, false);
    private static final ConcertStage.Controls FOUR = new ConcertStage.Controls(ConcertStage.Mode.FOUR, -1, 0);
    private static final double[] PCM = new double[128];

    @Test void crossoverIsFlatInSumAndSplitsAtMinusSixDb() {
        for (int hz : new int[]{30, 90, 360, 1000}) {
            StageCrossover filters = new StageCrossover();
            double low = 0, high = 0, total = 0;
            for (int i = 0; i < 96000; i++) {
                double value = Math.sin(i * 2 * Math.PI * hz / 48000);
                double l = filters.low(value), h = filters.high(0, value);
                if (i >= 48000) {
                    low += l * l;
                    high += h * h;
                    total += (l + h) * (l + h);
                }
                assertEquals(0, filters.high(1, 0));
            }
            assertEquals(1, Math.sqrt(total / 24000), .00001);
            if (hz == 30) assertTrue(high / low < .001);
            if (hz == 90) {
                assertEquals(.5, Math.sqrt(low / 24000), .00001);
                assertEquals(.5, Math.sqrt(high / 24000), .00001);
            }
            if (hz >= 360) assertTrue(low / high < .0001);
        }
    }

    @Test void independentMovesKeepDeckAndCancelDoesNotToggleWorldOutput() {
        SpeakerState previous = SpeakerState.get();
        try {
            var session = SpeakerSetupTest.calibratedPair();
            var stage = session.concert();
            stage.install(new ConcertStage.Playback(() -> 0, new StageMix(null, RIG)));
            session.updateEye(1, 1, 2);
            Object token = session.token();
            for (int i = 0; i < 6; i++) {
                var layout = session.layout();
                var before = stage.rack().box(layout, i);
                session.armStage(layout, i);
                assertEquals(i, stage.armed());
                var at = box(i * 2, 5);
                assertEquals(i < 2, session.edit(false, at, 1, 1, 2, at.x(), 0, 5, s -> {}));
                var placed = stage.rack().box(session.layout(), i);
                assertEquals(at.x(), placed.x());
                if (before != null) assertEquals(before.id(), placed.id());
                assertTrue(stage.loaded());
                assertSame(token, session.token());
                assertEquals(-1, stage.armed());
            }
            session.faceStage(session.layout(), 2);
            assertTrue(stage.rack().rig.first().frontZ() < 0);
            assertFalse(stage.rack().sub.directional());
            session.alignStage(session.layout());
            assertTrue(stage.rack().ms(0) > 0);
            session.armStage(session.layout(), 3);
            assertFalse(session.emptyAction(false, ignored -> {}));
            assertTrue(session.worldOutput());
            assertEquals(-1, stage.armed());
            stage.removeAux(4);
            assertNull(stage.rack().fill);
            assertNotNull(stage.rack().sub);
            session.enter(null, null, null);
            assertFalse(stage.loaded());
        } finally {
            SpeakerState.set(previous);
        }
    }

    @Test void allSixImpulsesReachTheFixedSeatTogetherAndLongDelaysAreRejected() {
        var rack = new StageRack(RIG).position(4, box(0, 30)).position(5, box(0, 1));
        var aligned = rack.align(PAIR, 0, 0, 3);
        assertNotNull(aligned);
        assertNull(rack.position(4, box(0, 50)).align(PAIR, 0, 0, 3));
        assertNull(rack.align(PAIR, 0, 0, 1));
        for (int i = 0; i < 6; i++) {
            var speaker = aligned.box(PAIR, i);
            var voice = new SpeakerVoice(false);
            voice.rebuild(48000);
            voice.update(plan(speaker), 0, 0, 0, 3, 64, false, aligned.trim(i));
            int first = -1;
            for (int f = 0; f < 5000; f++) {
                voice.process(f == 0 ? 1 : 0, .99);
                if (Math.abs(voice.direct) > 1e-8) { first = f; break; }
            }
            assertEquals((int) (27 * 48000.0 / 343), first, "箱位 " + i);
            assertEquals(0, aligned.clearDelays().ms(i));
        }
        var adjusted = rack.adjust(2, 12, 300);
        assertEquals(6, adjusted.db(2));
        assertEquals(100, adjusted.ms(2));
        assertEquals(0, adjusted.adjust(2, -48, 0).trim(2).gain());
        assertEquals(0, rack.ms(2));
    }

    private static RoomPlan plan(SpeakerState s) {
        return StagePlan.direct(s, new AcousticPassage(new AcousticPassage.Point(s.x(), s.y(), s.z()),
                new AcousticPassage.Point(0, 0, 3)), RoomPlan.idle());
    }

    @Test void onlyPlacedBoxesNeedPathsAndMixEditsKeepTheSnapshot() {
        var token = new SpeakerSession.Route(PAIR);
        var mix = new StageMix(null, RIG);
        token.stage = new ConcertStage.Playback(() -> 0, mix);
        var sample = new AcousticsRuntime.ListenerSampler() {
            int paths;
            @Override public ListenerSample capture() { throw new AssertionError("不重复采样房间"); }
            @Override public Object contextKey() { return token; }
            @Override public AcousticPassage stagePath(SpeakerState s) {
                paths++;
                return new AcousticPassage(new AcousticPassage.Point(s.x(), s.y(), s.z()),
                        new AcousticPassage.Point(0, 0, 3));
            }
        };
        var pair = StereoPlan.of(plan(PAIR.first()), plan(PAIR.second()));
        var first = StagePlan.capture(sample, sample, pair);
        assertEquals(2, sample.paths);
        assertNull(first.sub());
        StageRack before = mix.rack;
        mix.rack = before.adjust(1, -6, 10).route(0, 2);
        assertTrue(StageRack.sameGeometry(before, mix.rack));
        mix.rack = mix.rack.position(4, box(2, 7)).position(5, box(0, 1));
        assertFalse(StageRack.sameGeometry(before, mix.rack));
        var all = StagePlan.capture(sample, sample, pair);
        assertEquals(6, sample.paths);
        assertSame(mix.rack.fill, all.fill().emitter);
        assertSame(mix.rack.sub, all.sub().emitter);
        token.stage.controls = new ConcertStage.Controls(ConcertStage.Mode.MAINS, -1, 0);
        assertNull(StagePlan.capture(sample, sample, pair));
        assertEquals(6, sample.paths);
    }

    @Test void sourceSwapsAreContinuousAndIndependentOfPhysicalGainAndDelay() {
        StageMix mix = new StageMix(null, RIG);
        mix.rack = mix.rack.position(4, box(1, 5)).adjust(0, -3, 10);
        var geometry = new StagePlan(RIG, plan(RIG.first()), plan(RIG.second()), plan(mix.rack.fill), null);
        run(mix, geometry, 20);
        assertEquals(.8, mix.output[0], 1e-9);
        assertEquals(.56, mix.fill, 1e-9);
        mix.rack = mix.rack.route(0, 1).route(4, 2);
        assertEquals(0, mix.rack.source(1));
        assertEquals(1, mix.rack.source(0));
        assertEquals(10, mix.rack.ms(0));
        assertEquals(-3, mix.rack.db(0));
        run(mix, geometry, 1);
        assertTrue(mix.output[0] < .8 && mix.output[0] > .7);
        run(mix, geometry, 15);
        assertEquals(.8, mix.output[1], 1e-9);
        assertEquals(0, mix.output[0], 1e-9);
        assertEquals(.32, mix.fill, 1e-9);
        mix.rack = mix.rack.position(4, box(1, 6));
        run(mix, geometry, 1);
        assertFalse(mix.useFill, "不能用旧快照驱动新箱位");
    }

    @Test void lossOrMuteOfSubRestoresFullBandAndMainModeDoesNotDuplicate() {
        StageMix mix = new StageMix(null, RIG);
        mix.rack = mix.rack.position(5, box(0, 1));
        var geometry = new StagePlan(RIG, plan(RIG.first()), plan(RIG.second()), null, plan(mix.rack.sub));
        run(mix, geometry, 80);
        assertEquals(.56, mix.sub, .0001);
        assertEquals(0, mix.output[0], .0001);
        mix.rack = mix.rack.adjust(5, -48, 0);
        run(mix, geometry, 20);
        assertEquals(.8, mix.output[0], 1e-9);
        mix.rack = mix.rack.adjust(5, 0, 0);
        run(mix, geometry, 80);
        run(mix, new StagePlan(RIG, geometry.a(), geometry.b()), 20);
        assertFalse(mix.useSub);
        assertEquals(.8, mix.output[0], 1e-9);
        var mains = new ConcertStage.Controls(ConcertStage.Mode.MAINS, -1, 0);
        for (int block = 0; block < 500; block++) {
            assertTrue(mix.prepare(PCM, 0, 64, 0, mains, true, geometry, mix.rack));
            for (int i = 0; i < 64; i++) mix.next(1, 0);
        }
        assertArrayEquals(new double[]{1, 0, 0, 0}, mix.output, 1e-9);
        assertFalse(mix.hasExtraOutput());
    }

    private static void run(StageMix mix, StagePlan geometry, int blocks) {
        for (int block = 0; block < blocks; block++) {
            assertTrue(mix.prepare(PCM, 0, 64, 0, FOUR, true, geometry, mix.rack));
            for (int i = 0; i < 64; i++) mix.next(1, 0);
        }
    }
}
