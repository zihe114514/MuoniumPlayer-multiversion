package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator;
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

    @Test void portablePreferencesRememberLastToggleAndExplicitModelAcrossRestarts() throws Exception {
        var file = dir.resolve("portable_tracks.json").toFile();
        var defaults = PortableTrackSettings.read(file, Profile.FOUR);
        assertFalse(defaults.enabled());
        assertTrue(defaults.automatic());
        assertFalse(defaults.prefetch());
        assertEquals(Profile.FOUR, defaults.profile());
        var settings = new PortableTrackSettings();
        var active = new PortableTrackSettings.Options(true, true, true, Profile.SIX);
        settings.save(file, active);
        settings.save(file, defaults);
        settings.save(file, active).get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertNull(settings.error());
        assertEquals(active, PortableTrackSettings.read(file, Profile.FOUR));
        var manual = new PortableTrackSettings.Options(true, false, false, Profile.FOUR);
        settings.save(file, manual).get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(manual, PortableTrackSettings.read(file, Profile.SIX));
        Files.writeString(file.toPath(), "{\"enabled\":\"true\",\"six\":null}");
        assertEquals(defaults, PortableTrackSettings.read(file, Profile.FOUR));
    }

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

    private Path wave(Profile profile, int frames) throws Exception {
        Path file = dir.resolve(profile.name() + ".wav");
        int length = (int) Math.round(frames * 147.0 / 160);
        var random = new java.util.Random(682);
        byte[] data = new byte[65536];
        try (var out = Files.newOutputStream(file)) {
            out.write(FoliaMusicSeparator.header(profile, length));
            for (int left = length * 2 * profile.channels; left > 0; left -= data.length) {
                random.nextBytes(data);
                for (int i = 1; i < data.length; i += 2) data[i] >>= 3;
                out.write(data, 0, Math.min(left, data.length));
            }
        }
        return file;
    }

    private static void awaitPages(StageMaterial m, int start, int frames) throws Exception {
        long limit = System.nanoTime() + 10_000_000_000L;
        while (!m.playable(start, frames, false)) {
            assertNull(m.maintain());
            if (System.nanoTime() > limit) fail("no audio at " + start);
            Thread.sleep(5);
        }
    }

    @Test void pagedCacheMatchesFullDecodeAcrossSeamsAndSeeks() throws Exception {
        int step = StemPageCache.GROUP, frames = step * 6 + 125;
        for (Profile p : Profile.values()) {
            Path file = wave(p, frames);
            var token = new CancellationToken();
            StageMaterial full = StageMaterial.ai(file, frames, token, p);
            StageMaterial m = StageMaterial.cached(file, frames, token, p, 0);
            assertEquals(2 * step, m.availableEnd(0));
            double[] expected = new double[6], actual = new double[6];
            try {
                for (int start : new int[]{0, step, 2 * step, 5 * step, step, 3 * step, 0}) {
                    awaitPages(m, start, step + 96);
                    int from = Math.max(start, m.availableEnd(start) - 2 * step);
                    for (int i = from; i < m.availableEnd(start); i++) {
                        full.points(i, expected);
                        m.points(i, actual);
                        if (!Arrays.equals(expected, actual)) fail(p + " mismatch at " + i);
                    }
                }
                assertFalse(m.playable(frames - 64, 64, false));
                awaitPages(m, frames - 64, 64);
                assertEquals(frames, m.availableEnd(frames - 64));
            } finally {
                m.stopPaging();
            }
        }
    }

    @Test void pagedCacheRejectsReplacedSourceAndHonorsCancellation() throws Exception {
        int frames = StemPageCache.GROUP * 5;
        var file = wave(Profile.FOUR, frames);
        var token = new CancellationToken();
        StageMaterial m = StageMaterial.cached(file, frames, token, Profile.FOUR, 0);
        token.cancel();
        assertThrows(java.io.IOException.class, () -> StageMaterial.cached(file, frames, token, Profile.FOUR, 0));
        Files.write(file, new byte[80]);
        assertFalse(m.playable(frames - 64, 64, false));
        long limit = System.nanoTime() + 10_000_000_000L;
        try {
            while (m.maintain() == null) {
                if (System.nanoTime() > limit) fail("source change undetected");
                Thread.sleep(5);
            }
            assertFalse(m.playable(frames - 64, 64, false));
        } finally {
            m.stopPaging();
        }
    }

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
