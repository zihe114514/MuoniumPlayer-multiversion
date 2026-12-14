package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.audio.ffmpeg.*;
import com.muoniumplayer.core.utils.network.HttpUtils;
import repackage.com.jsyn.data.ProgressivePcmSample;
import repackage.processing.sound.SoundFile;

import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.*;

/** One HTTP transfer, with optional disk spooling for cached playback. */
final class ProgressiveMusic implements AutoCloseable {
    private static final int START_FRAMES = 28_800; // 600 ms
    private static final int MAX_COMPRESSED = 128 * 1024 * 1024;
    private static final int READ_TIMEOUT = 8_000;
    private static final Semaphore ACTIVE = new Semaphore(3);
    private final CancellationToken cancel = new CancellationToken();
    private final CompletableFuture<ProgressiveMusic> ready = new CompletableFuture<>();
    private final ProgressivePcmSample pcm;
    private final int estimatedFrames;
    private final Thread worker;
    private volatile IOException failure;
    private volatile boolean closed;

    @FunctionalInterface interface Publish {
        void publish(Path completeFile, String container) throws IOException;
    }

    static boolean supports(String url, String container, long durationMillis) {
        if (!ProgressivePcmSample.supported() || url == null || !(url.startsWith("https://") || url.startsWith("http://"))
                || durationMillis < 5_000 || durationMillis > 14 * 60_000) return false;
        return switch (container == null ? "" : container.toLowerCase(Locale.ROOT)) {
            case "mp3", "flac", "ogg", "wav", "aac" -> true;
            default -> false;
        };
    }

    static ProgressiveMusic open(String url, Map<String,String> headers, long durationMillis,
                                 Path directory, Publish publish) throws IOException, InterruptedException {
        if ((directory == null) != (publish == null)) throw new IllegalArgumentException("Incomplete cache destination");
        if (!ACTIVE.tryAcquire()) throw new IOException("Progressive transfers are busy");
        ProgressiveMusic stream;
        try {
            stream = new ProgressiveMusic(url, headers, durationMillis, directory, publish);
        } catch (IOException | RuntimeException | Error failed) {
            ACTIVE.release();
            throw failed;
        }
        try {
            return stream.ready.get(5, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException failed) {
            stream.close();
            throw new IOException("Progressive preparation did not become ready", failed);
        } catch (InterruptedException stopped) {
            stream.close();
            throw stopped;
        }
    }

    private ProgressiveMusic(String url, Map<String,String> headers, long durationMillis,
                             Path directory, Publish publish) throws IOException {
        if (directory == null) {
            pcm = ProgressivePcmSample.inMemory(durationMillis);
        } else {
            Files.createDirectories(directory);
            pcm = new ProgressivePcmSample(directory);
        }
        estimatedFrames = (int) (durationMillis * ProgressivePcmSample.RATE / 1000L);
        worker = new Thread(() -> transfer(url, headers, durationMillis, directory, publish), "muonium-track-stream");
        worker.setDaemon(true);
        try {
            worker.start();
        } catch (RuntimeException | Error error) {
            pcm.close();
            throw error;
        }
    }

    SoundFile soundFile() { return new SoundFile(pcm, estimatedFrames); }
    IOException failure() { return failure; }
    boolean pending() { return !pcm.ended(); }

    private void transfer(String url, Map<String,String> headers, long expectedMillis,
                          Path directory, Publish publish) {
        long start = System.nanoTime();
        long headersAt = start;
        Path raw = null;
        try {
            if (directory != null) raw = Files.createTempFile(directory, "mp-audio-", ".stream");
            String detected;
            try (InputStream source = HttpUtils.get(url, null, headers, 5_000, READ_TIMEOUT);
                 OutputStream spool = raw == null ? OutputStream.nullOutputStream() : new BufferedOutputStream(Files.newOutputStream(raw), 64 * 1024)) {
                if (source == null) throw new IOException("Missing HTTP audio data");
                headersAt = System.nanoTime();
                int expected = source.available(); // HttpUtils documents this as declared Content-Length
                if (expected > MAX_COMPRESSED) throw new IOException("Progressive audio exceeds the size limit");
                var tee = new SpoolingInput(source, spool, expected, cancel);
                var options = DecodeOptions.builder()
                        .openTimeout(Duration.ofSeconds(5)).readTimeout(Duration.ofSeconds(10))
                        .option("probesize", "65536").option("analyzeduration", "500000")
                        .option("max_probe_packets", "32").build();
                long first = 0;
                try (var decoder = FfmpegAudioDecoder.open(AudioInput.sequential(tee, expected).withOptions(options),
                        OutputSpec.stereo(ProgressivePcmSample.RATE), cancel)) {
                    AudioInfo info = decoder.info();
                    detected = switch (info.container()) {
                        case "mp3", "flac", "ogg", "wav", "aac" -> info.container();
                        default -> throw new IOException("Unsupported progressive audio container");
                    };
                    if (info.durationMicros() > 0 && CrossSourceSwitcher.isIncompleteStream(
                            expectedMillis, info.durationMicros() / 1000L)) {
                        throw new IOException("Audio metadata reports a preview");
                    }
                    PcmBlock block = new PcmBlock(4096, 2);
                    for (int frames; (frames = decoder.read(block)) >= 0; ) {
                        cancel.throwIfCancelled();
                        pcm.append(block.samples(), frames);
                        if (first == 0 && pcm.availableFrames() >= START_FRAMES) {
                            first = System.nanoTime();
                            ready.complete(this);
                            System.out.printf("[MuoniumPlayer/Stream] HTTP headers %d ms, playable PCM %d ms%n",
                                    (headersAt - start) / 1_000_000, (first - start) / 1_000_000);
                        }
                    }
                }
                // A demuxer may stop at its logical endpoint. Copy any original footer
                // before publishing so normal replay gets exactly the HTTP entity.
                byte[] footer = new byte[8192];
                while (tee.read(footer) != -1) {}
                cancel.throwIfCancelled();
                long actualMillis = pcm.availableFrames() * 1000L / ProgressivePcmSample.RATE;
                if (actualMillis < 1 || CrossSourceSwitcher.isIncompleteStream(expectedMillis, actualMillis)) {
                    throw new IOException("Progressive audio ended before the expected recording");
                }
                System.out.printf("[MuoniumPlayer/Stream] Complete %d bytes in %d ms%n",
                        tee.count, (System.nanoTime() - headersAt) / 1_000_000);
            }
            pcm.finish();
            ready.complete(this);
            if (!closed && publish != null) {
                try { publish.publish(raw, detected); }
                catch (IOException | RuntimeException cacheFailure) {
                    System.err.println("[MuoniumPlayer/Stream] Cache publication failed: "
                            + cacheFailure.getClass().getSimpleName());
                }
            }
        } catch (IOException | RuntimeException | LinkageError error) {
            failure = new IOException("Progressive audio interrupted: " + error.getClass().getSimpleName());
            ready.completeExceptionally(failure);
        } finally {
            pcm.finish();
            if (raw != null) {
                try { Files.deleteIfExists(raw); } catch (IOException ignored) {}
            }
            ACTIVE.release();
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        cancel.cancel();
        worker.interrupt();
        try { pcm.close(); } catch (IOException | RuntimeException ignored) {}
    }

    private static final class SpoolingInput extends InputStream {
        private final InputStream source;
        private final OutputStream spool;
        private final int expected;
        private final CancellationToken cancel;
        private long count;
        SpoolingInput(InputStream source, OutputStream spool, int expected, CancellationToken cancel) {
            this.source = source;
            this.spool = spool;
            this.expected = expected;
            this.cancel = cancel;
        }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override public int read(byte[] bytes, int offset, int size) throws IOException {
            cancel.throwIfCancelled();
            int n = source.read(bytes, offset, size);
            if (n < 0 && expected > 0 && count != expected) throw new EOFException("Audio length mismatch");
            if (n > 0) {
                if (count + n > MAX_COMPRESSED || (expected > 0 && count + n > expected))
                    throw new IOException("Audio exceeds length limit");
                spool.write(bytes, offset, n);
                count += n;
            }
            return n;
        }
    }
}
