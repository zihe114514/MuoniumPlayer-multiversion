package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import repackage.com.jsyn.data.FloatSample;
import repackage.com.jsyn.engine.SynthesisEngine;
import repackage.com.jsyn.unitgen.ChannelOut;
import repackage.com.jsyn.unitgen.VariableRateStereoReader;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

public class StageMixTest {
    @TempDir Path folder;
    private static final double[] ALL = {1, 1, 1, 1};
    private static final ConcertStage.Controls FOUR = new ConcertStage.Controls(ConcertStage.Mode.FOUR, -1, 0);
    private static final int FRAMES = 24000;

    // WAVEFORMATEXTENSIBLE, 每声道独立电平，在中点反相以验证跨页定位。
    private Path wav(String name, int rate, int mask, int... samples) throws IOException {
        int channels = samples.length, frames = rate / 2, bytes = frames * channels * 2;
        ByteBuffer b = ByteBuffer.allocate(68 + bytes).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(60 + bytes).putInt(0x45564157).putInt(0x20746d66).putInt(40);
        b.putShort((short) 0xfffe).putShort((short) channels).putInt(rate).putInt(rate * channels * 2)
                .putShort((short) (channels * 2)).putShort((short) 16).putShort((short) 22)
                .putShort((short) 16).putInt(mask).putInt(1).putInt(0x00100000).putInt(0xaa000080)
                .putInt(0x719b3800).putInt(0x61746164).putInt(bytes);
        for (int f = 0; f < frames; f++) {
            for (int value : samples) b.putShort((short) (f < frames / 2 ? value : -value));
        }
        return Files.write(folder.resolve(name + ".wav"), b.array());
    }

    private StageMaterial stems() throws IOException {
        wav("bass", 44100, 4, 1024);
        wav("other", 48000, 3, 1024, 3072);
        wav("drums", 48000, 4, 4096);
        return StageMaterial.load(wav("vocals", 48000, 4, 3072), FRAMES, new CancellationToken());
    }

    @Test void actualDecodePreservesStereoAndResamplesEachTrackOnOneTimeline() throws IOException {
        StageMaterial m = stems();
        assertTrue(m.stems);
        assertEquals(5, m.channels);
        double[] out = new double[6];
        m.split(4000, ALL, out);
        assertArrayEquals(new double[]{.05, .1, .15, .2, 9.0/32, 11.0/32}, out, .0002);
        m.split(19000, ALL, out);
        assertArrayEquals(new double[]{-.05, -.1, -.15, -.2, -9.0/32, -11.0/32}, out, .0003);
    }

    @Test void quadAndSurroundUseMasksFoldCenterAndKeepRearsSeparate() throws IOException {
        double[] out = new double[6];
        StageMaterial quad = StageMaterial.load(wav("quad", 48000, 0x33, 0, 0, 4096, -4096),
                FRAMES, new CancellationToken());
        quad.split(3000, ALL, out);
        assertArrayEquals(new double[]{0, 0, .1, -.1, .07071, -.07071}, out, .0002);
        StageMaterial surround = StageMaterial.load(wav("surround", 48000, 0x60f, 0, 0, 4096, 4096, 2048, 0),
                FRAMES, new CancellationToken());
        surround.split(3000, ALL, out);
        double center = (.70710678 + .25) * .125 * .65 * .8;
        assertArrayEquals(new double[]{center, center, .05, 0, center + .05 * .70710678, center}, out, .0002);
        assertFalse(StageMaterial.supported(4, 0));
        assertFalse(StageMaterial.supported(4, 0xf));
    }

    @Test void refusePartialMisalignedOversizedAndCancelledImports() throws IOException {
        Path vocals = wav("vocals", 48000, 4, 1024);
        assertThrows(IOException.class, () -> StageMaterial.load(vocals, FRAMES, new CancellationToken()));
        Path quad = wav("quad", 48000, 0x33, 0, 0, 0, 0);
        for (int n : new int[]{FRAMES - 49, FRAMES + 49, Integer.MAX_VALUE}) {
            assertThrows(IOException.class, () -> StageMaterial.load(quad, n, new CancellationToken()));
        }
        CancellationToken cancel = new CancellationToken();
        cancel.cancel();
        assertThrows(InterruptedIOException.class, () -> StageMaterial.load(quad, FRAMES, cancel));
    }

    @Test void soloMuteAndFallbackAreRampedAndForeignAudioIsNeverReplaced() throws IOException {
        StageMix mix = new StageMix(stems(), null);
        double[] pcm = new double[128];
        Arrays.fill(pcm, .25);
        for (int block = 0; block < 96; block++) {
            int start = block * 64;
            for (int f = 0; f < 64; f++) mix.frame(start + f, start + f, .5, .25, .25);
            var controls = new ConcertStage.Controls(block >= 80 ? ConcertStage.Mode.ORIGINAL : ConcertStage.Mode.FOUR,
                    block >= 16 && block < 32 ? 2 : -1, 4);
            if (block == 95) {
                assertFalse(mix.prepare(pcm, 0, 64, start + 64, controls, false),
                        "回到原曲满 960 帧后必须旁路，不再读分轨");
                continue;
            }
            assertTrue(mix.prepare(pcm, 0, 64, start + 64, controls, block < 48));
            for (int i = 0; i < 64; i++) mix.next(.25, .25);
            if (block == 0) assertTrue(mix.output[0] > .23 && mix.output[0] < .25);
            if (block == 15) assertArrayEquals(new double[]{.025, .05, 0, .1}, mix.output, .0002);
            if (block == 31) assertArrayEquals(new double[]{0, 0, .075, 0}, mix.output, .0002);
            if (block == 63) assertArrayEquals(new double[]{6.0/64, 8.0/64, 0, 0}, mix.output, .0003);
            if (block == 94) assertArrayEquals(new double[]{.25, .25, 0, 0}, mix.output, .0002);
        }
        assertFalse(mix.prepare(pcm, 0, 64, 97 * 64, FOUR, true));
        pcm[11] = -.5;
        assertFalse(mix.prepare(pcm, 0, 64, 96 * 64, FOUR, true));
    }

    @Test void realReaderClockFollowsNonzeroQueueOffsetAndRejectsSpeedChanges() throws IOException {
        StageMix mix = new StageMix(stems(), null);
        SynthesisEngine engine = new SynthesisEngine(null);
        engine.setRealTime(false);
        engine.start(48000);
        try {
            VariableRateStereoReader reader = new VariableRateStereoReader();
            engine.add(reader);
            for (int i = 0; i < 2; i++) {
                ChannelOut channel = new ChannelOut();
                engine.add(channel);
                channel.setChannelIndex(i);
                reader.output.connect(i, channel.input, 0);
                channel.start();
            }
            float[] samples = new float[FRAMES * 2];
            Arrays.fill(samples, .25f);
            reader.rate.set(48000);
            reader.amplitude.set(.5);
            reader.dataQueue.queue(new FloatSample(samples, 2), 18000, 6000);
            reader.setFrameObserver(mix);
            boolean[] valid = {false};
            engine.setOutputProcessor((pcm, channels, rate) -> {
                valid[0] = mix.prepare(pcm, 0, pcm.length / 2, engine.getFrameCount(), FOUR, true);
                if (valid[0]) for (int p = 0; p < pcm.length; p += 2) mix.next(pcm[p], pcm[p + 1]);
            });
            for (int i = 0; i < 24; i++) engine.generateNextBuffer();
            assertTrue(valid[0]);
            assertArrayEquals(new double[]{-.025, -.05, -.075, -.1}, mix.output, .0002);
            reader.rate.set(54000);
            engine.generateNextBuffer();
            assertFalse(valid[0]);
        } finally {
            engine.stop();
        }
    }

    @Test void sixPointsRemainDiscreteAfterFfmpegResampling() throws IOException {
        StageMaterial six = StageMaterial.ai(wav("six", 44100, 0x3f, 0, 0, 0, 0, 4096, -2048),
                FRAMES, new CancellationToken(), Profile.SIX);
        double[] out = new double[6];
        six.points(4500, out);
        assertArrayEquals(new double[]{0, 0, 0, 0, .25, -.125}, out, .0002);
        six.points(18000, out);
        assertArrayEquals(new double[]{0, 0, 0, 0, -.25, .125}, out, .0002);
    }

    @Test void portablePointsFollowActualReaderAndDoNotStealANewerObserver() throws IOException {
        StageMaterial material = StageMaterial.ai(wav("ai", 48000, 0x33, 0, 0, 4096, 0),
                FRAMES, new CancellationToken(), Profile.FOUR);
        SynthesisEngine engine = new SynthesisEngine(null);
        engine.setRealTime(false);
        engine.start(48000);
        try {
            VariableRateStereoReader reader = new VariableRateStereoReader();
            engine.add(reader);
            for (int i = 0; i < 2; i++) {
                ChannelOut channel = new ChannelOut();
                engine.add(channel);
                channel.setChannelIndex(i);
                reader.output.connect(i, channel.input, 0);
                channel.start();
            }
            var clock = new StemClock();
            var mix = new PortableMix();
            var controls = TrackField.initial(4).solo(2).move(2, 1, 0, 0);
            reader.rate.set(48000);
            reader.amplitude.set(.5);
            reader.dataQueue.queue(new FloatSample(new float[FRAMES * 2], 2), 13000, 11000);
            reader.setFrameObserver(clock);
            reader.clearFrameObserver(new StemClock());
            double[] last = new double[2];
            engine.setOutputProcessor((pcm, channels, rate) -> {
                mix.render(pcm, clock, engine.getFrameCount(), FRAMES, material, controls, true);
                last[0] = pcm[0];
                last[1] = pcm[1];
            });
            for (int i = 0; i < 42; i++) engine.generateNextBuffer();
            assertTrue(mix.synced);
            assertTrue(last[1] < -.09 && last[0] < 0 && last[0] > last[1] * .4, Arrays.toString(last));
            reader.clearFrameObserver(clock);
            engine.generateNextBuffer();
            assertFalse(mix.synced);
            assertArrayEquals(new double[2], last);
        } finally { engine.stop(); }
    }

    @Test void isolatedSurroundVoiceReachesBothEarsAndReversesOnTurningAround() throws IOException {
        StageMaterial material = StageMaterial.load(wav("quad", 48000, 0x33, 0, 0, 8192, 0),
                FRAMES, new CancellationToken());
        var pair = new SpeakerLayout(SpeakerState.place(-3, 0, 0, "world"), SpeakerState.place(3, 0, 0, "world"));
        SpeakerLayout rig = StagePlan.arrange(pair, false);
        var mix = new StageMix(material, rig);
        assertDirectional(pair, mix, new StagePlan(rig, plan(rig.first()), plan(rig.second())));
    }

    @Test void guitarAndPianoEachFollowTheirOwnWorldPositionWhenTurning() throws IOException {
        var pair = new SpeakerLayout(SpeakerState.place(-3, 0, 0, "world"), SpeakerState.place(3, 0, 0, "world"));
        StageRack rack = StageRack.concert(pair);
        StagePlan plan = new StagePlan(rack.rig, plan(rack.rig.first()), plan(rack.rig.second()),
                plan(rack.fill), plan(rack.sub));
        double[] balance = new double[2];
        for (int i = 0; i < 2; i++) {
            var material = StageMaterial.ai(wav("wing" + i, 48000, 0x3f, 0, 0, 0, 0,
                    i == 0 ? 4096 : 0, i == 1 ? 4096 : 0), FRAMES, new CancellationToken(), Profile.SIX);
            balance[i] = assertDirectional(pair, new StageMix(material, rack, true), plan);
        }
        assertTrue(balance[0] * balance[1] < -.001, Arrays.toString(balance));
    }

    private static double assertDirectional(SpeakerLayout pair, StageMix mix, StagePlan stage) {
        var token = new SpeakerSession.Route(pair);
        long[] end = {0};
        token.stage = new ConcertStage.Playback(() -> end[0], mix);
        var left = plan(pair.first());
        var right = plan(pair.second());
        try {
            SceneAcoustics.route(token, true);
            SceneAcoustics.applyPair(new StereoPlan(left, right, left, stage));
            double[] pcm = new double[128];
            double[] balance = new double[2];
            for (int side = 0; side < 2; side++) {
                SceneAcoustics.setListenerPose(0, 0, 4, 0, 0, side == 0 ? -1 : 1, 0, 1, 0);
                SceneAcoustics.flush();
                double l = 0, r = 0;
                for (int block = 0; block < 100; block++) {
                    Arrays.fill(pcm, 0);
                    for (int i = 0; i < 64; i++) {
                        mix.frame(end[0], (int) end[0], 1, 0, 0);
                        end[0]++;
                    }
                    SceneAcoustics.render(pcm, 2, 48000);
                    if (block >= 60) for (int i = 0; i < pcm.length; i += 2) {
                        l += Math.abs(pcm[i]);
                        r += Math.abs(pcm[i + 1]);
                    }
                }
                assertTrue(l > 0 && r > 0);
                balance[side] = (l - r) / (l + r);
            }
            assertTrue(balance[0] * balance[1] < -.001, Arrays.toString(balance));
            return balance[0];
        } finally {
            SceneAcoustics.route(null, false);
            SceneAcoustics.setListenerPose(0, 0, 0, 0, 0, 1, 0, 1, 0);
            SceneAcoustics.flush();
        }
    }

    private static RoomPlan plan(SpeakerState box) {
        return StagePlan.direct(box, new AcousticPassage(new AcousticPassage.Point(box.x(), box.y(), box.z()),
                new AcousticPassage.Point(0, 0, 4)), RoomPlan.idle());
    }

    public static SpeakerSession sixStage(Path directory) throws IOException {
        StageMixTest fixture = new StageMixTest();
        fixture.folder = directory;
        Path wave = fixture.wav("concert", 44100, 0x3f, 1024, 2048, 3072, 4096, 5120, 6144);
        StageMaterial material = StageMaterial.ai(wave, FRAMES, new CancellationToken(), Profile.SIX);
        SpeakerSession session = SpeakerSetupTest.calibratedPair();
        StageRack rack = StageRack.concert(session.layout());
        assertNotNull(rack);
        session.concert().install(new ConcertStage.Playback(() -> 0, new StageMix(material, rack, true)));
        return session;
    }

    @Test void concertSendsAllSixFullRangeTracksAndSwapsThemWithoutChangingSeatOrTrim() throws Exception {
        SpeakerState previous = SpeakerState.get();
        SpeakerSession session;
        try { session = sixStage(folder); }
        finally { SpeakerState.set(previous); }
        var stage = session.concert();
        StageRack rack = stage.rack();
        assertTrue(stage.six());
        assertEquals("钢琴", stage.label(5));
        for (int i = 0; i < 6; i++) {
            assertEquals(i, rack.source(i));
            assertNotNull(rack.box(session.layout(), i));
            for (int j = 0; j < i; j++) assertNotEquals(rack.box(session.layout(), i), rack.box(session.layout(), j));
        }
        var layout = session.layout();
        var aligned = rack.align(layout, 0, 2, 8);
        assertNotNull(aligned);
        var swap = aligned.adjust(5, -4, 8).route(5, 2);
        assertEquals(5, swap.source(2));
        assertEquals(2, swap.source(5));
        assertEquals(8, swap.ms(5));
        assertEquals(-4, swap.db(5));
        assertSame(swap, swap.route(4, -1));
        assertTrue(StageRack.sameGeometry(swap, rack));
        stage.route(4, 1);
        assertEquals(1, stage.rack().source(4));
        assertEquals(4, stage.rack().source(1));
        stage.removeAux(5);
        assertNotNull(stage.rack().sub);

        Path wav = folder.resolve("concert.wav");
        try (var file = new java.io.RandomAccessFile(wav.toFile(), "r")) {
            float[][] cached = PortableStemCache.readWindow(file, Profile.SIX, 300, 3000);
            assertNotNull(cached);
            assertEquals(-.25, cached[0][0], .0001);
            assertEquals(-.0625, cached[1][0], .0001);
            assertEquals(-.1875, cached[2][0], .0001);
            assertNull(PortableStemCache.readWindow(file, Profile.FOUR, 0, 100));
            assertNull(PortableStemCache.readWindow(file, Profile.SIX, 495, 2000));
        }
        StageMaterial material = StageMaterial.ai(wav, FRAMES, new CancellationToken(), Profile.SIX);
        var mix = new StageMix(material, rack, true);
        var full = new StagePlan(rack.rig, plan(rack.rig.first()), plan(rack.rig.second()), plan(rack.fill), plan(rack.sub));
        var partial = new StagePlan(rack.rig, full.a(), full.b(), full.fill(), null);
        double[] pcm = new double[128];
        for (int block = 0; block < 100; block++) {
            int f = block * 64;
            for (int i = 0; i < 64; i++) mix.frame(f + i, f + i, 1, 0, 0);
            var controls = block < 64 ? FOUR : new ConcertStage.Controls(ConcertStage.Mode.FOUR, 2, 0);
            assertTrue(mix.prepare(pcm, 0, 64, f+64, controls, true, block < 88 ? full : partial,
                    block < 32 ? rack : swap));
            for (int i = 0; i < 64; i++) mix.next(0, 0);
            if (block == 30) {
                for (int i = 0; i < 4; i++) assertEquals((i+1)*1.55/16, mix.output[i], .0003);
                assertEquals(5*1.55/16, mix.fill, .0003);
                assertEquals(6*1.55/16, mix.sub, .0003);
            }
            if (block == 60) {
                assertEquals(3*1.55/16, mix.sub, .0003);
                assertEquals(6*1.55/16, mix.output[2], .0003);
            }
            if (block == 84) {
                assertArrayEquals(new double[4], mix.output, .0001);
                assertEquals(3*1.55/16, mix.sub, .0003);
            }
        }
        assertEquals(3*1.55/16, mix.output[1], .0003);
        assertEquals(0, mix.sub, 1e-6);
        float[] wet = new float[2];
        mix.aimTail(5, 3, 0, 0, 1, 0, 0, 2048);
        mix.addTail(5, 1, wet, 0);
        assertTrue(wet[1] > wet[0]);
        assertEquals(.78, (wet[0]+wet[1])*.5, .001);
    }

    @Test void rigUsesWorldSpaceAndExtraPathsRespectWallsAndRange() {
        var pair = new SpeakerLayout(SpeakerState.place(-3, 1, 0, "world"), SpeakerState.place(3, 1, 0, "world"));
        SpeakerLayout stage = StagePlan.arrange(pair, true);
        assertEquals(0, stage.first().x());
        assertTrue(stage.second().z() < 0);
        SpeakerLayout rear = StagePlan.arrange(pair, false);
        assertEquals(-3, rear.first().x());
        assertTrue(rear.first().z() > 3);
        assertEquals(rear.first().z(), rear.second().z());
        AcousticPassage.Point source = new AcousticPassage.Point(0, 1, 0);
        AcousticPassage path = new AcousticPassage(source, new AcousticPassage.Point(0, 1, 6));
        RoomPlan room = RoomPlan.idle();
        RoomPlan clear = StagePlan.direct(stage.first(), path, room);
        path.cell(0, 1, 2, AcousticPassage.Material.MASONRY);
        path.box(0, 0, 0, 1, 1, 1);
        RoomPlan blocked = StagePlan.direct(stage.first(), path, room);
        assertEquals(6, clear.directPathMeters);
        assertTrue(blocked.directGain < clear.directGain);
        assertTrue(blocked.directCutoffHz < clear.directCutoffHz);
        assertNull(StagePlan.direct(stage.first(), null, room));
        assertNull(StagePlan.direct(stage.first(), new AcousticPassage(source,
                new AcousticPassage.Point(0, 1, 161)), room));
    }
}
