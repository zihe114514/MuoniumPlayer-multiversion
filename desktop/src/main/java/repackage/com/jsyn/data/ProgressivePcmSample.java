package repackage.com.jsyn.data;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Single-writer PCM spool. Published frames never change, so the render reader never waits for the network. */
public final class ProgressivePcmSample extends FloatSample implements AutoCloseable {
    public static final int RATE = 48_000;
    public static final int MAX_FRAMES = RATE * 15 * 60;
    private static final int QUEUE_FRAME_LIMIT = MAX_FRAMES * 4;
    private static final int FRAMES_PER_REGION = 262_144;
    private static final long FRAME_BYTES = 8;
    private final Region[] regions = new Region[(MAX_FRAMES + FRAMES_PER_REGION - 1) / FRAMES_PER_REGION];
    private final Path path;
    private final FileChannel file;
    private final Storage storage;
    private static final java.util.concurrent.atomic.AtomicLong RESERVED = new java.util.concurrent.atomic.AtomicLong();
    private static final long HEAP_LIMIT = Math.min(384L << 20, Runtime.getRuntime().maxMemory() / 6);
    private long reservation;
    private final boolean unknownDuration;

    private static long reservationBytes(long millis) {
        long frames = (millis + 5000) * RATE / 1000;
        return ((frames + FRAMES_PER_REGION - 1) / FRAMES_PER_REGION) * FRAMES_PER_REGION * FRAME_BYTES;
    }

    public static boolean canReserve(long millis) {
        return millis >= 0 && millis <= 840_000 && reservationBytes(millis) <= HEAP_LIMIT - RESERVED.get();
    }

    private static boolean reserve(long bytes) {
        long used;
        do {
            used = RESERVED.get();
            if (bytes > HEAP_LIMIT - used) return false;
        } while (!RESERVED.compareAndSet(used, used + bytes));
        return true;
    }

    static long reservedBytes() { return RESERVED.get(); }

    /** Retain published PCM for random access. No file, mapping, or allocation on the audio reader. */
    public static ProgressivePcmSample inMemory(long millis) throws IOException {
        if (millis < 0 || millis > 14 * 60_000L) throw new IOException("歌曲时长不适合内存播放");
        long bytes = reservationBytes(millis);
        if (!reserve(bytes)) {
            throw new IOException("内存播放空间不足，请切换缓存模式");
        }
        try {
            return new ProgressivePcmSample(bytes, millis == 0);
        } catch (RuntimeException | Error failure) {
            RESERVED.addAndGet(-bytes);
            throw failure;
        }
    }

    private ProgressivePcmSample(long bytes, boolean unknownDuration) {
        this.unknownDuration = unknownDuration;
        reservation = bytes;
        storage = null;
        file = null;
        path = null;
        this.numFrames = this.maxFrames = QUEUE_FRAME_LIMIT;
        setChannelsPerFrame(2);
        setFrameRate(RATE);
    }

    private static final class HeapRegion implements Region {
        private final float[] samples = new float[FRAMES_PER_REGION * 2];
        @Override public void write(float[] data, int offset, long byteOffset, int count) {
            System.arraycopy(data, offset, samples, (int) (byteOffset / Float.BYTES), count);
        }
        @Override public float get(long byteOffset) { return samples[(int) (byteOffset / Float.BYTES)]; }
    }
    private static final java.lang.reflect.Constructor<? extends Storage> BACKEND = findBackend();

    public interface Region {
        void write(float[] samples, int offset, long byteOffset, int count);
        float get(long byteOffset);
    }

    public interface Storage extends AutoCloseable {
        Region map(FileChannel file, long offset, long bytes) throws IOException;
        @Override void close();
    }

    /**
     * 26.x 的确定性 unmap 后端优先；它只在 Java 25 树里存在（{@code java.lang.foreign} 不在
     * Java 17 基线内），缺失时回落到共享的 {@link MappedProgressivePcmStorage}，让七树都能启用边下边播。
     */
    private static java.lang.reflect.Constructor<? extends Storage> findBackend() {
        try {
            return Class.forName("repackage.com.jsyn.data.Java25ProgressivePcmStorage", false,
                    ProgressivePcmSample.class.getClassLoader()).asSubclass(Storage.class).getConstructor();
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            try {
                return MappedProgressivePcmStorage.class.getConstructor();
            } catch (NoSuchMethodException baselineMissing) {
                return null;
            }
        }
    }

    public static boolean supported() { return BACKEND != null; }

    private static Storage openStorage() throws IOException {
        if (!supported()) throw new IOException("Progressive PCM storage is unavailable");
        try {
            return BACKEND.newInstance();
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IOException("Could not open progressive PCM storage", failure);
        }
    }
    // One producer publishes a contiguous prefix plus at most one out-of-order seek window.
    // Pack the bounds so the real-time reader never observes a new start with an old end.
    private volatile long window;
    private volatile int tailEnd;
    private volatile int published;
    private volatile boolean ended;
    private volatile boolean closed;

    public ProgressivePcmSample(Path dir) throws IOException {
        reservation = 0;
        unknownDuration = false;
        this.storage = openStorage();
        Path candidate = null;
        try {
            candidate = Files.createTempFile(dir, "mp-pcm-", ".stream");
            this.file = FileChannel.open(candidate, StandardOpenOption.READ, StandardOpenOption.WRITE);
            this.path = candidate;
        } catch (IOException | RuntimeException error) {
            storage.close();
            if (candidate != null) Files.deleteIfExists(candidate);
            throw error;
        }
        this.numFrames = this.maxFrames = QUEUE_FRAME_LIMIT; // queue ceiling, not duration shown in the UI
        setChannelsPerFrame(2);
        setFrameRate(RATE);
    }

    public int availableFrames() { return published; }
    public boolean ended() { return ended; }

    public int availableEnd(int frame) {
        int prefix = published;
        long span = window;
        int first = (int) (span >>> 32);
        return frame >= first || prefix >= first ? Math.max(prefix, (int) span) : prefix;
    }

    public int playableFrames() { return Math.max(published, (int) window); }
    public boolean tailComplete(int frame) {
        int end = tailEnd;
        long span = window;
        return end > 0 && end == (int) span && frame >= (int) (span >>> 32);
    }

    public synchronized void finishWindow(int end) {
        if (end == (int) window) tailEnd = end;
    }

    public synchronized void appendWindow(int start, int at, float[] samples, int frames) throws IOException {
        if (start < published || at < start || at > MAX_FRAMES - frames
                || at != start && window != (((long) start << 32) | (at & 0xffffffffL))) {
            throw new IOException("Non-contiguous seek window");
        }
        if (at == start) window = 0;
        store(at, samples, frames);
        tailEnd = 0;
        window = ((long) start << 32) | (at + frames);
    }

    public synchronized void finish() {
        if (ended) return;
        // 解码结束后只为实际保留的块记账。短流、时长高估和末尾保护量不能一直挤占下一首。
        if (storage == null) {
            long retained = 0;
            for (Region region : regions) {
                if (region != null) retained += FRAMES_PER_REGION * FRAME_BYTES;
            }
            RESERVED.addAndGet(retained - reservation);
            reservation = retained;
        }
        ended = true;
    }

    public synchronized void append(float[] samples, int frames) throws IOException {
        store(published, samples, frames);
        published += frames;
        if (published >= (int) window) window = 0;
    }

    private void store(int at, float[] samples, int frames) throws IOException {
        if (closed || ended || frames < 1 || frames > MAX_FRAMES - at) {
            throw new IOException("Progressive PCM is closed or exceeds its recording limit");
        }
        if (storage == null && (at + (long) frames) * FRAME_BYTES > reservation) {
            if (!unknownDuration) throw new IOException("音频超过内存播放预算");
            long bytes = (at + (long) frames) * FRAME_BYTES;
            long region = FRAMES_PER_REGION * FRAME_BYTES;
            long extra = (bytes + region - 1) / region * region - reservation;
            if (!reserve(extra)) {
                throw new IOException("音频超过内存播放预算");
            }
            reservation += extra;
        }
        int cursor = at;
        for (int offset = 0; offset < frames; ) {
            int index = cursor / FRAMES_PER_REGION;
            int relative = cursor % FRAMES_PER_REGION;
            int count = Math.min(frames - offset, FRAMES_PER_REGION - relative);
            Region region = regions[index];
            if (region == null) {
                region = storage == null ? new HeapRegion() : storage.map(file, (long) index * FRAMES_PER_REGION * FRAME_BYTES,
                        FRAMES_PER_REGION * FRAME_BYTES);
                regions[index] = region;
            }
            // Backfill only holes. A verified seek window may still be read by JSyn.
            int existingStart = (int) (window >>> 32);
            int existingEnd = (int) window;
            if (cursor < existingStart) count = Math.min(count, existingStart - cursor);
            if (cursor >= existingStart && cursor < existingEnd) {
                count = Math.min(count, existingEnd - cursor);
            } else {
                region.write(samples, offset * 2, relative * FRAME_BYTES, count * 2);
            }
            offset += count;
            cursor += count;
        }
    }

    @Override public double readDouble(int interleavedIndex) {
        int frame = interleavedIndex >>> 1;
        if (closed || frame >= published && frame >= availableEnd(frame)) return 0;
        Region region = regions[frame / FRAMES_PER_REGION];
        if (region == null) return 0;
        try {
            return region.get((frame % FRAMES_PER_REGION) * FRAME_BYTES + (interleavedIndex & 1) * 4L);
        } catch (IllegalStateException retiring) {
            return 0; // a stop can race the final queued callback
        }
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        ended = true;
        if (storage == null) {
            java.util.Arrays.fill(regions, null);
            RESERVED.addAndGet(-reservation);
            return;
        }
        try { storage.close(); }
        finally {
            try { file.close(); }
            finally { Files.deleteIfExists(path); }
        }
    }
}
