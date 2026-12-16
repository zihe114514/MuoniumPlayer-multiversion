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
            stream(song(n), file, (int) Math.round(n * 48000.0 / 44100), new CancellationToken(), p -> {}, stub);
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

    @Test void stopsOnCancellationInvalidModelAndMismatchedLength() throws Exception {
        Path file = dir.resolve("cache.wav"), input = song(SIZE + 10);
        var token = new CancellationToken();
        int frames = (int) Math.round((SIZE + 10) * 48000.0 / 44100);
        Stub stub = new Stub();
        assertThrows(InterruptedIOException.class, () -> stream(input, file, frames, token, p -> token.cancel(), stub));
        assertEquals(1, stub.calls);
        assertThrows(IOException.class, () -> stream(input, file, frames - 1000, new CancellationToken(), p -> {}, stub));
        assertThrows(IOException.class, () -> stream(input, file, frames, new CancellationToken(), p -> {}, new Stub() {
            public void infer(float[] in, float[][] out) { out[0][0] = Float.NaN; }
        }));
    }
}
