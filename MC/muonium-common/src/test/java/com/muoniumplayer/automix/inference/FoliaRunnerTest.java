package com.muoniumplayer.automix.inference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;

class FoliaRunnerTest {
    @Test
    void chunkInputsCoverEveryFrameAndPadWithZero() {
        for (int frames : new int[]{1, 150, 1488, 1489, 1501, 2976, 3000, 6000}) {
            float[][] mel = new float[frames][128];
            for (int i = 0; i < frames; i++) Arrays.fill(mel[i], i + 1);
            boolean[] seen = new boolean[frames];
            for (int[] spec : FoliaBeatOnnx.chunks(frames)) {
                int start = spec[0], count = spec[1];
                assertTrue(count > 0 && count <= 1500);
                float[] block = FoliaBeatOnnx.chunkInput(mel, start, count);
                for (int i = 0; i < count; i++) {
                    int source = start + i;
                    float expected = source < 0 || source >= frames ? 0 : source + 1;
                    assertEquals(expected, block[i * 128]);
                    assertEquals(expected, block[i * 128 + 127]);
                    if (i >= 6 && i < count - 6) seen[source] = true;
                }
            }
            for (boolean covered : seen) assertTrue(covered);
        }
    }

    @Test
    void nearestBeatKeepsEarlierTieAndDeduplicates() {
        assertArrayEquals(new double[]{0, 1, 3}, FoliaBeatOnnx.snapDownbeats(
                new double[]{0, 1, 2, 3}, new double[]{0.5, 0.9, 1, 1.5, 2.9, 3.2}));
        assertEquals(0, FoliaBeatOnnx.snapDownbeats(new double[0], new double[]{0}).length);
        assertEquals(0, FoliaMelFrontend.spectrogram(new float[0]).length);
    }

    @Test
    void planarFloat32WritesCrossBufferBoundaries(@TempDir Path dir) throws Exception {
        float[] mono = new float[32771];
        for (int i = 0; i < mono.length; i++) mono[i] = (i - 20000) / 137f;
        for (int planes = 1; planes <= 2; planes++) {
            Path file = dir.resolve("samples");
            FoliaRunner.writePlanes(file.toFile(), mono, planes);
            ByteBuffer bytes = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < planes; i++) {
                for (float value : mono) assertEquals(value, bytes.getFloat());
            }
            assertFalse(bytes.hasRemaining());
        }
        assertSame(mono, FoliaRunner.resample(mono, 44100, 44100));
        assertArrayEquals(new float[]{0, 1, 2, 2}, FoliaRunner.resample(new float[]{0, 2}, 1, 2));
    }

    @Test
    void cancellationPreservesInterruptAndAvoidsStartingModelWork() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class, () -> FoliaMelFrontend.spectrogram(new float[1024]));
            assertThrows(CancellationException.class, () -> FoliaRunner.resample(new float[2048], 48000, 22050));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
