package com.muoniumplayer.player;

import com.muoniumplayer.audio.ffmpeg.*;
import com.muoniumplayer.player.switching.CrossSourceSwitcher;
import repackage.com.jsyn.data.ProgressivePcmSample;
import repackage.processing.sound.SoundFile;

import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.*;

/** One HTTP transfer, with optional disk spooling for cached playback. */
final class ProgressiveMusic implements AutoCloseable {
    private static final int START_FRAMES = 24_000; // 500 ms
    private static final int MAX_COMPRESSED = 128 * 1024 * 1024;
    private final boolean memory;
    private final boolean preview;
    private static final Semaphore ACTIVE = new Semaphore(3);
    private final CancellationToken cancel = new CancellationToken();
    private final PlaybackTransfer transport = new PlaybackTransfer();
    private final CompletableFuture<ProgressiveMusic> ready = new CompletableFuture<>();
    private final ProgressivePcmSample pcm;
    private final int estimatedFrames;
    private final Thread worker;
    private volatile IOException failure;
    private volatile int sourceRate;

    int sourceRate() { return sourceRate; }
    private volatile boolean closed;
    private volatile File published;
    private volatile boolean transferDone;
    private volatile boolean fastStart;
    private volatile double feedRate;
    private final int resumeFrame;
    private volatile int requestedFrame;
    private volatile AudioRange range;
    private int attemptedFrame = -1;
    private long headersReceived;

    void prioritize(float seconds) {
        if (!Float.isFinite(seconds) || closed || pcm.ended()) return;
        int frame = Math.max(0, Math.round(seconds * ProgressivePcmSample.RATE));
        int previous = requestedFrame;
        if (frame == previous) return;
        // A scrub inside the window currently being filled must not abandon its tail.
        if (previous > pcm.availableFrames() && frame >= previous && frame < pcm.availableEnd(frame)) return;
        requestedFrame = frame;
        AudioRange active = range;
        if (active != null) active.cancelReadAsync();
    }

    long bufferedAt(long millis) {
        int at = (int) (Math.max(0L, Math.min(900_000L, millis)) * 48L);
        return pcm.availableEnd(at) / 48L;
    }


    long bufferedMillis() { return pcm.availableFrames() * 1000L / ProgressivePcmSample.RATE; }
    double feedRate() { return feedRate; }

    File stemSource() { return closed ? null : published; }
    boolean awaitingStemSource() { return !closed && !memory && !transferDone; }

    @FunctionalInterface interface Publish {
        default boolean cached() { return false; }
        File publish(Path completeFile, String container) throws IOException;
    }

    static boolean supports(String url, String container, long durationMillis) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))
                || durationMillis < 5_000 || durationMillis > 14 * 60_000) return false;
        return OnlineAudio.streamable(container);
    }

    static ProgressiveMusic open(String url, Map<String,String> headers, long durationMillis,
                                 Path directory, Publish publish) throws IOException, InterruptedException {
        return open(new OnlineAudio(url, headers, null, null, ""), durationMillis, directory, publish);
    }

    static ProgressiveMusic open(OnlineAudio source, long durationMillis, Path directory, Publish publish)
            throws IOException, InterruptedException {
        return open(source, durationMillis, directory, publish, 0L);
    }

    static ProgressiveMusic open(OnlineAudio source, long durationMillis, Path directory, Publish publish,
                                 long resumeMillis) throws IOException, InterruptedException {
        if ((directory == null) != (publish == null)) throw new IllegalArgumentException("Incomplete cache destination");
        if (!ACTIVE.tryAcquire()) throw new IOException("Progressive transfers are busy");
        ProgressiveMusic stream;
        try {
            stream = new ProgressiveMusic(source, durationMillis, directory, publish, resumeMillis);
        } catch (IOException | RuntimeException | Error failed) {
            ACTIVE.release();
            throw failed;
        }
        try {
            return stream.ready.get(source.buffered() || durationMillis == 0 || resumeMillis > 0 ? 120 : 45, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException failed) {
            stream.close();
            throw new IOException("Progressive preparation did not become ready", failed);
        } catch (InterruptedException stopped) {
            stream.close();
            throw stopped;
        }
    }

    private ProgressiveMusic(OnlineAudio source, long durationMillis,
                             Path directory, Publish publish, long resumeMillis) throws IOException {
        resumeFrame = (int) (Math.max(0L, Math.min(Math.min(840_000L, durationMillis - 50), resumeMillis)) * 48);
        requestedFrame = resumeFrame;
        memory = directory == null;
        var song = source.song();
        preview = song != null && song.isProviderPreview();
        if (memory) {
            pcm = ProgressivePcmSample.inMemory(durationMillis);
        } else {
            Files.createDirectories(directory);
            CacheMigration.requireSpace(directory, Math.max(0, durationMillis) * 384L);
            pcm = new ProgressivePcmSample(directory);
        }
        estimatedFrames = (int) (durationMillis * ProgressivePcmSample.RATE / 1000L);
        worker = new Thread(() -> transfer(source, durationMillis, directory, publish), "muonium-track-stream");
        worker.setDaemon(true);
        worker.setPriority(Thread.NORM_PRIORITY);
        try {
            worker.start();
        } catch (RuntimeException | Error error) {
            pcm.close();
            throw error;
        }
    }

    SoundFile soundFile() {
        // A streamed track may be the first deck. SoundFile selects its output during construction.
        AudioPlayer.ensureAudioBackend();
        SoundFile sound = new SoundFile(pcm, estimatedFrames);
        if (fastStart) sound.useFastInitialBuffer();
        return sound;
    }
    IOException failure() { return failure; }
    boolean pending() { return !pcm.ended(); }

    static boolean fits(long millis) {
        return ProgressivePcmSample.canReserve(millis);
    }

    /** Wait only on a background preparation worker, never on a JSyn callback or GUI thread. */
    void awaitDecoded() throws IOException, InterruptedException {
        worker.join(120_000L);
        if (worker.isAlive()) throw new IOException("预加载超时");
        if (failure != null) throw failure;
        if (closed || !pcm.ended()) throw new IOException("预加载已取消");
    }

    AnalysisAudio analysis() {
        if (!memory || closed || pending() || failure != null) return null;
        return new AnalysisAudio() {
            @Override public int sampleRate() { return ProgressivePcmSample.RATE; }
            @Override public float[] readMono(long startMillis, long lengthMillis) {
                if (closed || startMillis < 0 || startMillis >= 900_000 || lengthMillis <= 0) return new float[0];
                int from = (int) (startMillis * 48);
                int count = (int) Math.min(pcm.availableFrames() - from, Math.min(90_000, lengthMillis) * 48);
                if (count <= 0) return new float[0];
                float[] mono = new float[count];
                for (int i = 0; i < count; i++) {
                    if ((i & 4095) == 0 && (closed || Thread.currentThread().isInterrupted())) return new float[0];
                    int at = (from + i) * 2;
                    mono[i] = (float) ((pcm.readDouble(at) + pcm.readDouble(at + 1)) * .5);
                }
                return mono;
            }
            @Override public void close() { /* PCM lifetime belongs to the deck. */ }
        };
    }

    /** Keep the normal reserve for slow sources, accelerated playback and unverified durations. */
    static boolean readyForStart(long frames, long elapsedNanos, float speed, boolean trustedDuration) {
        if (frames >= START_FRAMES) return true;
        return trustedDuration && speed > 0f && speed <= 1f && frames >= SoundFile.FAST_START_FRAMES
                && elapsedNanos >= 0L && elapsedNanos <= 100_000_000L;
    }

    private String decode(AudioInput input, long expectedMillis, long start, long headersAt) throws IOException {
        var options = DecodeOptions.builder()
                .openTimeout(Duration.ofSeconds(5)).readTimeout(Duration.ofSeconds(10))
                .option("probesize", "32768").option("analyzeduration", "180000")
                .option("max_probe_packets", "32").build();
        headersReceived = headersAt;
        long sampleAt = headersAt;
        int sampledFrames = 0;
        try (var decoder = FfmpegAudioDecoder.open(input.withOptions(options),
                OutputSpec.stereo(ProgressivePcmSample.RATE), cancel)) {
            AudioInfo info = decoder.info();
            sourceRate = info.sourceSampleRate();
            String detected = AudioContainerSupport.containerFromDemuxer(info.container());
            if (detected == null || "audio".equals(detected)) throw new IOException("不支持的音频容器");
            if (!preview && info.durationMicros() > 0 && CrossSourceSwitcher.isIncompleteStream(
                    expectedMillis, info.durationMicros() / 1000L)) {
                throw new IOException("Audio metadata reports a preview");
            }
            PcmBlock block = new PcmBlock(4096, 2);
            for (int frames; (frames = decoder.read(block)) >= 0; ) {
                cancel.throwIfCancelled();
                pcm.append(block.samples(), frames);
                int published = pcm.availableFrames();
                if (published - sampledFrames >= ProgressivePcmSample.RATE) {
                    long now = System.nanoTime();
                    feedRate = (published - sampledFrames) * 1e9 / ProgressivePcmSample.RATE
                            / Math.max(1L, now - sampleAt);
                    sampleAt = now;
                    sampledFrames = published;
                }
                if (range != null && requestedFrame != attemptedFrame) {
                    prioritizeRange(start, options, detected);
                }
                if (expectedMillis > 0 && !ready.isDone()) {
                    int ahead = published - resumeFrame;
                    long elapsed = System.nanoTime() - headersAt;
                    float speed = PlaybackSpeed.speed();
                    if (readyForStart(ahead, elapsed, speed, !preview && info.durationMicros() > 0)
                            && ahead >= startupReserve(elapsed, speed, published)) {
                        announce(start, ahead < START_FRAMES && resumeFrame == 0);
                    }
                }
            }
            return detected;
        }
    }

    static int startupReserve(long elapsed, float speed, int frames) {
        if (elapsed <= 100_000_000L && speed <= 1f) return SoundFile.FAST_START_FRAMES;
        if (elapsed < 400_000_000L || frames * 1e9 >= elapsed * 72_000.0 * speed) return START_FRAMES;
        return (int) Math.min(96_000, Math.max(48_000, 48_000 * speed));
    }

    private void announce(long start, boolean fast) {
        fastStart = fast;
        PlaybackPerformance.elapsed(PlaybackPerformance.Metric.STREAM, start);
        ready.complete(this);
        if (Boolean.getBoolean("muonium.playback.profile")) {
            System.out.println("[MuoniumPlayer/Stream] HTTP headers " + (headersReceived - start) / 1_000_000
                    + " ms, playable PCM " + (System.nanoTime() - start) / 1_000_000 + " ms");
        }
    }

    // The same worker owns both decoders. Park the sequential decoder while feeding
    // a distant playhead. Only the original, gap-free transfer may publish a cache file.
    private void prioritizeRange(long start, DecodeOptions options, String container) throws IOException {
        int target = requestedFrame;
        attemptedFrame = target;
        if (target < pcm.availableFrames() + 3 * ProgressivePcmSample.RATE
                || target + 24_000 < pcm.availableEnd(target) || target >= estimatedFrames) return;
        int from = target - 4_800;
        int at = from;
        boolean delivered = false;
        try (AudioRange cursor = range;
             var decoder = FfmpegAudioDecoder.open(cursor.begin(() -> requestedFrame == target && !closed)
                     .withOptions(options), OutputSpec.stereo(ProgressivePcmSample.RATE), cancel)) {
            var info = decoder.info();
            if (!info.seekable() || info.sourceSampleRate() != sourceRate ||
                    !container.equals(AudioContainerSupport.containerFromDemuxer(info.container()))) {
                throw new IOException("Seek metadata mismatch");
            }
            decoder.seek(Duration.ofNanos(((from * 1_000L + 47) / 48) * 1_000L));
            PcmBlock block = new PcmBlock(4096, 2);
            while (target == requestedFrame) {
                int count = decoder.read(block);
                cancel.throwIfCancelled();
                if (target != requestedFrame) return;
                if (count < 0) {
                    if (at > target && Math.abs(at - estimatedFrames) < 48_000) pcm.finishWindow(at);
                    break;
                }
                pcm.appendWindow(from, at, block.samples(), count);
                at += count;
                if (!delivered && at >= target + START_FRAMES) {
                    delivered = true;
                    PlaybackPerformance.Count.RANGE_READY.mark();
                    if (!ready.isDone() && target == resumeFrame) announce(start, false);
                }
            }
        } catch (IOException | RuntimeException failed) {
            cancel.throwIfCancelled();
            if (target == requestedFrame) {
                PlaybackPerformance.Count.RANGE_FALLBACK.mark();
                if (failed instanceof java.net.ProtocolException) range = null;
            }
        }
    }

    private CacheGuard playing;
    private CacheGuard spool;

    // Never wait for an eviction lease under the monitor needed by close() to interrupt us.
    private void retain(Path root, String key) throws IOException {
        CacheGuard streams = CacheGuard.audioPin(root, "streams");
        CacheGuard track = null;
        try {
            if (key != null) track = CacheGuard.audioPin(root, key);
            synchronized (this) {
                if (closed) throw new IOException("Stream closed");
                spool = streams;
                playing = track;
            }
        } catch (IOException | RuntimeException failure) {
            streams.close();
            if (track != null) track.close();
            throw failure;
        }
    }

    private CacheGuard streamWriter(OnlineAudio source, Path directory) throws IOException {
        if (memory || source.song() == null) return null;
        try {
            return CacheGuard.audioWriter(directory.getParent(), source.song().getStableKey(), 120);
        } catch (CacheGuard.Busy busy) {
            // Another transfer owns publication. Only our private PCM spool is needed for playback.
            return null;
        }
    }

    private void transfer(OnlineAudio source, long expectedMillis, Path directory, Publish publish) {
        long start = System.nanoTime();
        Path raw = null;
        try (var binding = transport.bind(); var guard = streamWriter(source, directory)) {
            if (!memory && source.song() != null && guard == null) publish = null;
            if (publish != null && publish.cached()) throw new IOException("Another instance published this track");
            if (!memory && source.song() != null) retain(directory.getParent(), guard == null ? null : source.song().getStableKey());
            String detected;
            if (memory && source.buffered()) {
                byte[] data = source.complete(cancel);
                cancel.throwIfCancelled();
                detected = decode(AudioInput.buffered(data), expectedMillis, start, System.nanoTime());
            } else {
                boolean inspectMp4 = !memory && OnlineAudio.mp4(source.type());
                if (publish != null || inspectMp4) raw = Files.createTempFile(directory, "mp-audio-", ".stream");
                InputStream original = source.open();
                try (InputStream stream = PlaybackTransfer.watch(original);
                     OutputStream spool = raw == null ? OutputStream.nullOutputStream()
                             : new BufferedOutputStream(Files.newOutputStream(raw), 64 * 1024)) {
                    int expected = stream.available();
                    if (expected > MAX_COMPRESSED) throw new IOException("Progressive audio exceeds the size limit");
                    if (!preview && expectedMillis > 0 && original instanceof ResumableAudio http) {
                        range = http.range();
                    }
                    var tee = new SpoolingInput(stream, spool, expected, cancel);
                    long headersAt = System.nanoTime();
                    if (inspectMp4) {
                        var bytes = new BufferedInputStream(tee);
                        if (metadataFirst(bytes)) {
                            detected = decode(AudioInput.sequential(bytes, expected), expectedMillis, start, headersAt);
                        } else {
                            // A trailing moov atom needs seeking. Finish this response once and reuse the spool.
                            bytes.transferTo(OutputStream.nullOutputStream());
                            spool.flush();
                            detected = decode(AudioInput.file(raw), expectedMillis, start, headersAt);
                        }
                    } else {
                        detected = decode(AudioInput.sequential(tee, expected), expectedMillis, start, headersAt);
                    }
                    if (raw != null) {
                        byte[] footer = new byte[8192];
                        while (tee.read(footer) != -1) { /* retain footer for cache */ }
                    }
                }
            }
            cancel.throwIfCancelled();
            long actualMillis = pcm.availableFrames() * 1000L / ProgressivePcmSample.RATE;
            if (actualMillis < 1 || !preview && CrossSourceSwitcher.isIncompleteStream(expectedMillis, actualMillis)) {
                throw new IOException("Progressive audio ended before the expected recording");
            }
            pcm.finish();
            ready.complete(this);
            if (!closed && publish != null) {
                try { published = publish.publish(raw, detected); }
                catch (IOException | RuntimeException cacheFailure) {
                    System.err.println("[MuoniumPlayer/Stream] Cache publication failed: "
                            + cacheFailure.getClass().getSimpleName());
                }
            }
        } catch (IOException | InterruptedException | RuntimeException | LinkageError error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            if (!closed && !cancel.isCancelled()) {
                var frames = error.getStackTrace();
                String site = frames.length == 0 ? "" : " at " + frames[0].getClassName() + "." + frames[0].getMethodName();
                System.err.println("[Desktop] Stream interrupted: " + error.getClass().getSimpleName() + site);
            }
            failure = new IOException("Progressive audio interrupted: " + error.getClass().getSimpleName());
            ready.completeExceptionally(failure);
        } finally {
            transferDone = true;
            pcm.finish();
            if (raw != null) {
                try { Files.deleteIfExists(raw); } catch (IOException ignored) {}
            }
            ACTIVE.release();
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        cancel.cancel();
        worker.interrupt();
        transport.cancel();
        AudioRange current = range;
        if (current != null) current.cancelReadAsync();
        if (playing != null) playing.close();
        if (spool != null) spool.close();
        try { pcm.close(); } catch (IOException | RuntimeException ignored) {}
    }

    /** Inspect only the leading top-level boxes. The decoder always sees byte zero. */
    static boolean metadataFirst(BufferedInputStream bytes) throws IOException {
        final int limit = 64 * 1024;
        bytes.mark(limit);
        var in = new DataInputStream(bytes);
        try {
            int remaining = limit;
            while (remaining >= 8) {
                long length = Integer.toUnsignedLong(in.readInt());
                int type = in.readInt();
                if (type == 0x6d6f6f76) return true;  // moov
                if (type == 0x6d646174) return false; // mdat
                int header = 8;
                if (length == 1 && remaining >= 16) {
                    length = in.readLong();
                    header = 16;
                }
                if (length < header || length > remaining) return false;
                in.skipNBytes(length - header);
                remaining -= (int) length;
            }
            return false;
        } catch (EOFException incomplete) {
            return false;
        } finally {
            bytes.reset();
        }
    }

    private static final class SpoolingInput extends InputStream {
        private final InputStream source;
        private final OutputStream spool;
        private final int expected;
        private final CancellationToken cancel;
        private long count;
        private final byte[] one = new byte[1];
        SpoolingInput(InputStream source, OutputStream spool, int expected, CancellationToken cancel) {
            this.source = source;
            this.spool = spool;
            this.expected = expected;
            this.cancel = cancel;
        }

        @Override public int read() throws IOException {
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
