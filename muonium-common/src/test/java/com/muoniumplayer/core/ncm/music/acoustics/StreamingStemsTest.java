package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class StreamingStemsTest {
    @TempDir Path dir;

    @Test void lookaheadIsOptInAndRequiresEnoughPlaybackAndLeadTime() {
        assertFalse(new StemLookahead().enabled);
        assertFalse(StemLookahead.inRange(7999, 17000));
        assertFalse(StemLookahead.inRange(8000, 53001));
        assertTrue(StemLookahead.inRange(8000, 53000));
        assertTrue(StemLookahead.inRange(96500, 100000));
        assertFalse(StemLookahead.inRange(96501, 100000));
        assertFalse(StemLookahead.inRange(50000, Float.NaN));
    }

    private static int at(int frame) { return (int) Math.round(frame * 160.0 / 147); }

    private static byte[] signal(Profile p, int value) {
        ByteBuffer pcm = ByteBuffer.allocate(p.size * p.channels * 2).order(ByteOrder.LITTLE_ENDIAN);
        while (pcm.hasRemaining()) pcm.putShort((short) value);
        return pcm.array();
    }

    @Test void checkpointRejectsTruncationCorruptionAndWrongPosition() throws Exception {
        Profile p = Profile.FOUR;
        StageMaterial m = StageMaterial.streaming(at(p.size + p.hop), p);
        var store = new PortableStemCache.Checkpoints(dir, "probe-", new CancellationToken(), m,
                first -> assertSame(m, first), PortableStemCache.SourceStamp.capture(Files.createFile(dir.resolve("song"))));
        byte[] samples = signal(p, 4096);
        store.accept(0, samples, samples.length, false);
        byte[] read = new byte[samples.length];
        assertTrue(store.restore(0, read, read.length));
        assertArrayEquals(samples, read);
        Path file = dir.resolve("probe-0.stem");
        Files.copy(file, dir.resolve("probe-1.stem"));
        assertFalse(store.restore(1, read, read.length));
        try (var f = new java.io.RandomAccessFile(file.toFile(), "rw")) {
            f.seek(300);
            f.write(77);
            assertFalse(store.restore(0, read, read.length));
            f.setLength(8);
            assertFalse(store.restore(0, read, read.length));
        }
        Files.write(dir.resolve("song"), new byte[]{1});
        assertThrows(java.io.IOException.class, () -> store.accept(1, samples, samples.length, false));
        assertFalse(Files.exists(file));
    }

    @Test void outOfOrderWindowsNeverExposeAHoleOrAnUnmixedSeam() throws Exception {
        for (Profile p : Profile.values()) {
            int frames = at(p.size + 2 * p.hop);
            StageMaterial m = StageMaterial.streaming(frames, p);
            var token = new CancellationToken();
            byte[] a = signal(p, 4096), b = signal(p, -4096);
            m.append(2, a, a.length, token);
            assertEquals(0, m.availableEnd(0));
            assertEquals(frames, m.availableEnd(at(2 * p.hop + p.overlap)));
            m.append(0, a, a.length, token);
            assertEquals(at(p.hop), m.availableEnd(0));
            assertFalse(m.playable(at(p.hop) - 512, 64, true));
            assertFalse(m.playable(at(p.hop) - 4800, 64, false));
            m.append(1, b, b.length, token);
            assertEquals(frames, m.availableEnd(0));
            double[] out = new double[6];
            for (int edge : new int[]{p.hop, 2 * p.hop}) {
                m.points(at(edge + p.overlap / 2), out);
                for (int c = 0; c < p.channels; c++) assertEquals(0, out[c], .001);
            }
            m.points(at(p.size + 240), out);
            assertEquals(-.25, out[0], .001);
        }
    }

    @Test void portableAndWorldFadeBackBeforeMissingSamplesAndReenterFromOriginal() throws Exception {
        Profile p = Profile.SIX;
        int frames = at(p.size + p.hop);
        StageMaterial m = StageMaterial.streaming(frames, p);
        byte[] zeros = signal(p, 0);
        var token = new CancellationToken();
        m.append(0, zeros, zeros.length, token);
        var clock = new StemClock();
        var portable = new PortableMix();
        var controls = TrackField.initial(6);
        var pair = new SpeakerLayout(SpeakerState.place(-3, 0, 0, "test"), SpeakerState.place(3, 0, 0, "test"));
        var stage = new StageMix(m, StageRack.concert(pair), true);
        var mode = new ConcertStage.Controls(ConcertStage.Mode.FOUR, -1, 0);
        double[] pcm = new double[128];
        double last = .25;
        for (int k = -48000; k < 4096; k += 64) {
            if (k == 1024) m.append(1, zeros, zeros.length, token);
            int position = at(p.hop) + k;
            Arrays.fill(pcm, .25);
            for (int f = 0; f < 64; f++) {
                clock.frame(position + f, position + f, 1, .25, .25);
                stage.frame(position + f, position + f, 1, .25, .25);
            }
            boolean valid = stage.prepare(pcm, 0, 64, position + 64, mode, true);
            portable.render(pcm, clock, position + 64, frames, m, controls, true);
            for (int f = 0; f < 64; f++) {
                if (valid) stage.next(.25, .25);
                assertEquals(valid ? stage.output[0] : .25, pcm[2 * f], .00001);
                assertTrue(Math.abs(last - pcm[2 * f]) <= .00027);
                last = pcm[2 * f];
            }
            if (k >= 0 && k < 1024) assertEquals(.25, last);
            if (k == -24000 || k >= 2048) assertEquals(0, last, .00001);
        }
    }
}
