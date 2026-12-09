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
    private volatile int published;
    private volatile boolean ended;
    private volatile boolean closed;

    public ProgressivePcmSample(Path dir) throws IOException {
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
    public void finish() { ended = true; }

    public synchronized void append(float[] samples, int frames) throws IOException {
        if (closed || ended || frames < 1 || frames > MAX_FRAMES - published) {
            throw new IOException("Progressive PCM is closed or exceeds its recording limit");
        }
        int cursor = published;
        for (int offset = 0; offset < frames; ) {
            int index = cursor / FRAMES_PER_REGION;
            int relative = cursor % FRAMES_PER_REGION;
            int count = Math.min(frames - offset, FRAMES_PER_REGION - relative);
            Region region = regions[index];
            if (region == null) {
                region = storage.map(file, (long) index * FRAMES_PER_REGION * FRAME_BYTES,
                        FRAMES_PER_REGION * FRAME_BYTES);
                regions[index] = region;
            }
            region.write(samples, offset * 2, relative * FRAME_BYTES, count * 2);
            offset += count;
            cursor += count;
        }
        published = cursor;
    }

    @Override public double readDouble(int interleavedIndex) {
        int frame = interleavedIndex >>> 1;
        if (closed || frame >= published) return 0;
        Region region = regions[frame / FRAMES_PER_REGION];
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
        try { storage.close(); }
        finally {
            try { file.close(); }
            finally { Files.deleteIfExists(path); }
        }
    }
}
