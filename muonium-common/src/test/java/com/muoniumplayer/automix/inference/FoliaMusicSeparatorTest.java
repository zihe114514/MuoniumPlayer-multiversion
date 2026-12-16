package com.muoniumplayer.automix.inference;

import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static com.muoniumplayer.automix.inference.FoliaMusicSeparator.*;

class FoliaMusicSeparatorTest {
    @TempDir Path dir;
    private static final int SIZE = Profile.FOUR.size, OVERLAP = Profile.FOUR.overlap, HOP = Profile.FOUR.hop;

    @Test void windowsX64Only() {
        assertTrue(PortablePlatform.supports("Windows 11", "amd64", "OpenJDK"));
        assertTrue(PortablePlatform.supports("Windows 10", "x86_64", "Temurin"));
        assertFalse(PortablePlatform.supports("Linux", "amd64", "Android Runtime"));
        assertFalse(PortablePlatform.supports("Darwin", "amd64", "OpenJDK"));
        assertFalse(PortablePlatform.supports("Windows 11", "aarch64", "OpenJDK"));
        assertFalse(PortablePlatform.supports("Windows 10", "amd64", "Android Runtime"));
    }

    private Path song(int n) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(36 + n * 4).putInt(0x45564157).putInt(0x20746d66).putInt(16)
                .putShort((short) 1).putShort((short) 2).putInt(44100).putInt(176400)
                .putShort((short) 4).putShort((short) 16).putInt(0x61746164).putInt(n * 4);
        for (int f = 0; f < n; f++) b.putShort((short) 4096).putShort((short) -8192);
        return Files.write(dir.resolve("song.wav"), b.array());
    }

    static class Stub implements Model {
        int calls;
        public void infer(float[] in, float[][] out) {
            assertEquals(.125f, in[0]);
            assertEquals(-.25f, in[SIZE]);
            calls++;
            for (int i = 0; i < 4; i++) Arrays.fill(out[i], (i + calls) * .125f);
        }
        public void close() {}
    }

    @Test void padsFinalSegmentWithoutDuplicatingTailAndCrossfadesInModelOrder() throws Exception {
        for (int n : new int[]{1024, SIZE, SIZE + 123, SIZE + HOP}) {
            Stub stub = new Stub();
            Path file = dir.resolve("cache.wav");
            stream(Profile.FOUR, song(n), file, (int) Math.round(n * 48000.0 / 44100), new CancellationToken(), p -> {}, stub);
            ByteBuffer wav = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(n * 8 + 68, wav.capacity());
            assertEquals(n > SIZE ? 2 : 1, stub.calls);
            assertEquals(4096, wav.getShort(68), 1);
            assertEquals(6144, wav.getShort(70), 1);
            assertEquals(8192, wav.getShort(72), 1);
            assertEquals(2048, wav.getShort(74), 1);
            if (n > SIZE) {
                assertEquals(4096, wav.getShort(68 + HOP * 8), 1);
                assertEquals(5120, wav.getShort(68 + (HOP + OVERLAP / 2) * 8), 1);
                assertEquals(6144, wav.getShort(68 + (SIZE - 1) * 8), 1);
            }
            assertEquals(n > SIZE ? 6144 : 4096, wav.getShort(68 + (n - 1) * 8), 1);
        }
    }

    @Test void sixStemModelPreservesGuitarPianoAndPartialLastBlock() throws Exception {
        Profile profile = Profile.SIX;
        int n = profile.size + 500;
        Path file = dir.resolve("six.wav");
        stream(profile, song(n), file, (int) Math.round(n * 48000.0 / 44100), new CancellationToken(), p -> {},
                new Stub() {
                    @Override public void infer(float[] in, float[][] out) {
                        assertEquals(6, out.length);
                        assertEquals(-.25f, in[profile.size]);
                        for (int s = 0; s < out.length; s++) Arrays.fill(out[s], (s + 1) * .125f);
                    }
                });
        ByteBuffer wav = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(68 + n * 12, wav.capacity());
        assertEquals(6, wav.getShort(22));
        assertEquals(0x3f, wav.getInt(40));
        for (int frame : new int[]{0, profile.hop + 4, n - 1}) {
            assertEquals(10240, wav.getShort(68 + 12 * frame + 8), 1);
            assertEquals(12288, wav.getShort(68 + 12 * frame + 10), 1);
        }
    }

    @Test void stopsOnCancellationInvalidModelAndMismatchedLength() throws Exception {
        Path file = dir.resolve("cache.wav"), input = song(SIZE + 10);
        var token = new CancellationToken();
        int frames = (int) Math.round((SIZE + 10) * 48000.0 / 44100);
        Stub stub = new Stub();
        assertThrows(InterruptedIOException.class, () -> stream(Profile.FOUR, input, file, frames, token, p -> token.cancel(), stub));
        assertEquals(1, stub.calls);
        assertThrows(IOException.class, () -> stream(Profile.FOUR, input, file, frames - 1000, new CancellationToken(), p -> {}, stub));
        assertThrows(IOException.class, () -> stream(Profile.FOUR, input, file, frames, new CancellationToken(), p -> {}, new Stub() {
            public void infer(float[] in, float[][] out) { out[0][0] = Float.NaN; }
        }));
    }

    @Test void introIsBoundedRestoresHolesAndFeedsForegroundWithoutRepeatingInference() throws Exception {
        int n = SIZE + HOP * 3, frames = (int) Math.round(n * 48000.0 / 44100);
        Path input = song(n);
        var stored = new java.util.HashMap<Integer, byte[]>();
        var last = new java.util.ArrayList<Boolean>();
        Blocks blocks = new Blocks() {
            public boolean restore(int index, byte[] pcm, int bytes) {
                byte[] data = stored.get(index);
                if (data == null) return false;
                System.arraycopy(data, 0, pcm, 0, bytes);
                return true;
            }
            public void accept(int index, byte[] pcm, int bytes, boolean reused) {
                assertEquals(stored.containsKey(index), reused);
                stored.put(index, Arrays.copyOf(pcm, bytes));
            }
        };
        Stub model = new Stub() {
            public void infer(float[] in, float[][] out, boolean trim) {
                last.add(trim);
                super.infer(in, out);
            }
        };
        new StemWindows(Profile.FOUR, frames, new CancellationToken()).intro(input, blocks, model);
        assertEquals(java.util.Set.of(0, 1, 2), stored.keySet());
        assertEquals(java.util.List.of(false, false, true), last);
        new StemWindows(Profile.FOUR, frames, new CancellationToken()).intro(input, blocks, new Stub() {
            public void open() { fail("cached prefix should not start a process"); }
        });
        stored.remove(1);
        new StemWindows(Profile.FOUR, frames, new CancellationToken()).intro(input, blocks, model);
        assertEquals(4, model.calls);
        new StemWindows(Profile.FOUR, frames, new CancellationToken()).run(input, dir.resolve("intro.wav"),
                p -> {}, () -> 0, blocks, model);
        assertEquals(java.util.List.of(false, false, true, true, true), last);
        assertEquals(4, stored.size());
    }

    @Test void automixReusesStereoPipeWithMonoInputAndItsOwnQuarterOverlap() throws Exception {
        int overlap = SIZE / 4, hop = SIZE - overlap;
        float[] samples = new float[SIZE + 100];
        Arrays.fill(samples, .25f);
        var result = FoliaStemSeparator.analyseWindows(Profile.FOUR, samples, new Stub() {
            public void infer(float[] in, float[][] out, boolean last) {
                assertEquals(.25f, in[SIZE]);
                assertEquals(calls++ > 0, last);
                assertEquals(last ? 0f : .25f, in[SIZE - 1]);
                assertEquals(last ? 0f : .25f, in[2 * SIZE - 1]);
                for (int i = 0; i < out.length; i++) Arrays.fill(out[i], (i + calls) * .125f);
            }
        });
        assertEquals(3, result.length);
        assertEquals(.125f, result[0][hop]);
        assertEquals(.25f, result[1][hop]);
        assertEquals(.5f, result[2][hop]);
        assertEquals(.5625f, result[2][hop + overlap / 2], .00001f);
        assertEquals(.625f, result[2][SIZE - 1]);
        assertEquals(.625f, result[2][SIZE + 99]);
    }

    @Test void seekAndResumeReuseRawWindowsAndRebuildIdenticalOverlaps() throws Exception {
        int n = 3 * HOP + OVERLAP + 213;
        int frames = (int) Math.round(n * 48000.0 / 44100);
        Path input = song(n), target = dir.resolve("out.wav");
        var stored = new java.util.HashMap<Integer, byte[]>();
        var order = new java.util.ArrayList<Integer>();
        Blocks checkpoints = new Blocks() {
            public boolean restore(int i, byte[] buffer, int bytes) {
                byte[] block = stored.get(i);
                if (block == null) return false;
                assertEquals(bytes, block.length);
                System.arraycopy(block, 0, buffer, 0, bytes);
                return true;
            }
            public void accept(int i, byte[] buffer, int bytes, boolean reused) {
                assertEquals(stored.containsKey(i), reused);
                if (!reused) stored.put(i, Arrays.copyOf(buffer, bytes));
                order.add(i);
            }
        };
        var cancel = new CancellationToken();
        Stub first = new Stub();
        assertThrows(InterruptedIOException.class, () -> new StemWindows(Profile.FOUR, frames, cancel)
                .run(input, target, p -> { if (order.size() == 2) cancel.cancel(); },
                        () -> order.isEmpty() ? HOP * 2 : 0, checkpoints, first));
        assertEquals(java.util.List.of(2, 0), order);
        order.clear();
        Stub second = new Stub();
        new StemWindows(Profile.FOUR, frames, new CancellationToken()).run(input, target, p -> {},
                () -> 3 * HOP, checkpoints, second);
        assertEquals(java.util.List.of(0, 2, 3, 1), order);
        assertEquals(2, second.calls);
        byte[] complete = Files.readAllBytes(target);
        assertEquals(68 + n * 8, complete.length);
        new StemWindows(Profile.FOUR, frames, new CancellationToken()).run(input, target, p -> {},
                () -> HOP, checkpoints, second);
        assertEquals(2, second.calls);
        assertArrayEquals(complete, Files.readAllBytes(target));
    }
}
