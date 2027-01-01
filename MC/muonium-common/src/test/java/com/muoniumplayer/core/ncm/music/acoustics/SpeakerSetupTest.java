package com.muoniumplayer.core.ncm.music.acoustics;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.ncm.music.acoustics.SpeakerSession.Action.*;
import static org.junit.jupiter.api.Assertions.*;

public class SpeakerSetupTest {
    private static final String DIM = "overworld", WORLD = "save:test", KEY = SpeakerStore.worldKey(WORLD);
    private final SpeakerState before = SpeakerState.get();
    private final SpeakerStore store = new SpeakerStore();
    private final SpeakerSession session = new SpeakerSession(store);
    private final SpeakerLayout pair = new SpeakerLayout(
            SpeakerState.place(-2, 0, 0, DIM), SpeakerState.place(4, 0, 0, DIM));

    @AfterEach
    void restoreAnchor() {
        SpeakerState.set(before);
        SceneAcoustics.audition(null, -1);
    }

    private void enter() {
        store.replace(KEY, DIM, pair, true);
        session.enter(new Object(), WORLD, DIM);
        session.updateEye(0, 0, 0);
        session.update(SpeakerState.Status.ACTIVE, SpeakerState.Status.ACTIVE, ignored -> {});
    }

    private boolean change(SpeakerSession.Action action) {
        return session.change(session.layout(), action, ignored -> {});
    }

    /** 供工作台离屏检查使用，不写入玩家配置。 */
    public static SpeakerSession calibratedPair() {
        var fixture = new SpeakerSetupTest();
        fixture.enter();
        assertTrue(fixture.change(CALIBRATE));
        return fixture.session;
    }

    public static SpeakerSession concertStage() {
        var session = calibratedPair();
        var rig = StagePlan.arrange(session.layout(), false);
        var mix = new StageMix(null, rig);
        mix.rack = mix.rack.position(4, SpeakerState.place(1, 0, 8, DIM))
                .position(5, SpeakerState.place(1, 0, 1, DIM));
        session.concert().install(new ConcertStage.Playback(() -> 0, mix));
        return session;
    }

    @Test
    void previewFollowsSurfaceAndUsesListenerLeftAtLargeCoordinates() {
        for (var preset : SpeakerPlacement.Preset.values()) {
            var placement = new SpeakerPlacement(preset, SpeakerLayout.EMPTY);
            double x = 29_000_000.125;
            var floor = placement.project(DIM, x, 0, 0, 0, 0, x, 1, 3);
            assertEquals(x - preset.spacing * .5, floor.first().x());
            assertEquals(x + preset.spacing * .5, floor.second().x());
            assertTrue(floor.first().frontX() > 0 && floor.second().frontX() < 0);
            var wall = placement.project(DIM, x, 0, 0, 1, 0, x + 2, 1, 3);
            assertEquals(x, wall.first().x());
            assertEquals(preset.spacing * .5, wall.first().z());
            assertEquals(floor.first().id(), wall.first().id());
            assertFalse(placement.project(DIM, x, 0, 0, 0, 0, x, 2, 0).paired());
            assertFalse(placement.project(DIM, 30_000_000, 0, 0, 0, 1, x, 2, 3).paired());
        }
    }

    @Test
    void hideAndPreviewNeverChangeAudioUntilCommittedAndUndoRestoresSeat() {
        enter();
        assertTrue(change(CALIBRATE));
        var original = session.layout();
        Object route = session.token();
        assertTrue(change(HIDE));
        assertNull(session.markers());
        session.preview(original, SpeakerPlacement.Preset.ROOM);
        session.aim(0, 1, -3, 0, 1);
        var markers = session.markers();
        assertNull(markers.visible().first());
        assertTrue(markers.preview().paired());
        assertSame(route, session.token());
        assertSame(original, session.layout());
        assertTrue(session.placePreview(ignored -> {}));
        assertNull(session.layout().seat());
        assertEquals(markers.preview().first(), session.layout().first());
        assertTrue(session.emptyAction(true, ignored -> {}));
        assertEquals(original, session.layout());
        assertEquals(original.correction(), SpeakerSession.correction(session.token()));
        session.preview(session.layout(), SpeakerPlacement.Preset.DESK);
        assertFalse(session.emptyAction(false, ignored -> {}));
        assertNull(session.preset());
        assertTrue(session.worldOutput());
    }

    @Test
    void fixedTrimMatchesArrivalAndEnergyWithoutFollowingTheListenerOrResettingTheRoute() {
        enter();
        Object route = session.token();
        assertTrue(change(CALIBRATE));
        var c = SpeakerSession.correction(route);
        assertEquals(2, c.left().extraMeters());
        assertEquals(0, c.right().extraMeters());
        double a = DirectPath.distanceAttenuation(2), b = DirectPath.distanceAttenuation(4);
        double rms = Math.sqrt((a * a + b * b) / 2);
        assertEquals(rms, a * c.left().gain(), 1e-9);
        assertEquals(rms, b * c.right().gain(), 1e-9);
        session.updateEye(1, 0, 0);
        assertSame(c, SpeakerSession.correction(route));
        assertTrue(change(COMPARE));
        assertSame(SpeakerSeat.PHYSICAL, SpeakerSession.correction(route));
        assertTrue(change(COMPARE));
        assertEquals(c, SpeakerSession.correction(route));
        assertTrue(change(RESET));
        assertSame(route, session.token());
        assertSame(SpeakerSeat.PHYSICAL, SpeakerSession.correction(route));
        assertNull(session.layout().seat());
    }

    @Test
    void softwarePairDelaysOnlyTheNearBoxAndRetainsTheWalkAwayDifference() {
        enter();
        try {
            SceneAcoustics.route(session.token(), true);
            SceneAcoustics.setListenerPose(0, 0, 0, 0, 0, -1, 0, 1, 0);
            for (int rate : new int[]{44100, 48000}) {
                assertTrue(change(CALIBRATE));
                assertEquals(arrival(2, 4, 1, rate), arrival(2, 4, 0, rate));
                // 向左靠近一格，原补偿仍为两米，直达路程分别为 1+2 和 5 米。
                assertEquals((int) (3.0 * rate / 343), arrival(1, 5, 0, rate));
                assertEquals((int) (5.0 * rate / 343), arrival(1, 5, 1, rate));
                assertTrue(change(COMPARE));
                assertEquals((int) (2.0 * rate / 343), arrival(2, 4, 0, rate));
                assertEquals((int) (4.0 * rate / 343), arrival(2, 4, 1, rate));
            }
        } finally {
            SceneAcoustics.route(null, false);
            SceneAcoustics.setListenerPose(0, 0, 0, 0, 0, 1, 0, 1, 0);
            SceneAcoustics.flush();
        }
    }

    private static int arrival(int left, int right, int channel, int rate) {
        SceneAcoustics.applyPair(StereoPlan.of(plan(-left), plan(right)));
        double[] pcm = new double[6144 * 2];
        pcm[4096 * 2 + channel] = .25;
        SceneAcoustics.flush();
        SceneAcoustics.render(pcm, 2, rate);
        for (int i = 0; i < pcm.length; i++) {
            if (Math.abs(pcm[i]) > 1e-5) return i / 2 - 4096;
        }
        throw new AssertionError("没有收到音响脉冲");
    }

    private static RoomPlan plan(int x) {
        int distance = Math.abs(x);
        return new RoomPlan(20000, 0, 1, 1, 0, 0, .28f, 0, 0, 1,
                null, null, null, null, (float) DirectPath.distanceAttenuation(distance), 20000, 0, distance,
                false, 1, .5f, true, x, 0, 0, 0, false, distance, SpeakerState.place(x, 0, 0, DIM));
    }

    @Test
    void persistenceBindsWorldDimensionAndOrderedIdsAndRejectsCorruptSeatOnly() {
        enter();
        assertTrue(change(CALIBRATE));
        assertTrue(change(COMPARE));
        assertTrue(change(HIDE));
        var json = store.snapshot();
        var restored = new SpeakerStore();
        restored.restore(json);
        assertTrue(restored.hidden(KEY));
        assertFalse(restored.layout(KEY, DIM).seat().enabled());
        assertNull(restored.layout(KEY, "nether").seat());
        assertNull(restored.layout(SpeakerStore.worldKey("save:other"), DIM).seat());
        var value = json.getAsJsonArray("seats").get(0).getAsJsonObject();
        value.addProperty("x", "NaN");
        var invalid = new SpeakerStore();
        invalid.restore(json);
        assertTrue(invalid.layout(KEY, DIM).paired());
        assertNull(invalid.layout(KEY, DIM).seat());
        value.addProperty("x", 0);
        value.addProperty("left", pair.second().id().toString());
        var mismatched = new SpeakerStore();
        mismatched.restore(json);
        assertNull(mismatched.layout(KEY, DIM).seat());
    }

    @Test
    void rejectsExtremeOrUnavailableSeatWithoutDiscardingPreviousCorrection() {
        enter();
        assertTrue(change(CALIBRATE));
        var calibrated = session.layout();
        session.updateEye(-2, 0, 0);
        assertFalse(change(CALIBRATE));
        session.updateEye(0, 0, 0);
        session.update(SpeakerState.Status.ACTIVE, SpeakerState.Status.CHUNK_UNLOADED, ignored -> {});
        assertFalse(change(CALIBRATE));
        assertSame(calibrated, session.layout());
        session.enter(new Object(), WORLD, "nether");
        assertFalse(session.change(calibrated, RESET, ignored -> {}));
        assertSame(SpeakerSeat.PHYSICAL, SpeakerSession.correction(session.token()));
        assertNull(SpeakerSeat.at(new SpeakerLayout(pair.first(), SpeakerState.place(30, 0, 0, DIM)), 0, 0, 0, true));
    }
}
