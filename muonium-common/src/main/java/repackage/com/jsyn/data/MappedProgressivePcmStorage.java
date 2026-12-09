package repackage.com.jsyn.data;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Java 17 baseline mapping backend for {@link ProgressivePcmSample}.
 *
 * <p>Uses only {@link FileChannel#map} + {@link ByteBuffer} so the progressive PCM spool can run
 * on every supported Minecraft lane, not just the Java 25 trees. 26.x targets prefer
 * {@code Java25ProgressivePcmStorage} (an {@code Arena}-owned mapping with deterministic
 * unmapping); this backend is the fallback that keeps 1.20.1 … 26.x all on the same playback path.</p>
 *
 * <p><b>Lifetime.</b> {@link MappedByteBuffer} cannot be unmapped deterministically without
 * {@code sun.misc.Unsafe} / {@code DirectBuffer.cleaner()}, neither of which is usable under the
 * Java 17 language/API baseline the shared layer must respect. We therefore rely on the file being
 * unlinked while mapped: Windows (verified on JDK 21 and 25) and POSIX both permit deleting a
 * memory-mapped file, the mapping stays readable until GC, and the freed disk space is reclaimed as
 * soon as the mapping is collected. Callers already treat {@code close()} as "release my reference";
 * a spool is at most ~200 MB, so a delayed unmap cannot accumulate meaningfully.</p>
 */
public final class MappedProgressivePcmStorage implements ProgressivePcmSample.Storage {
    private static final ByteOrder ORDER = ByteOrder.nativeOrder();

    @Override
    public ProgressivePcmSample.Region map(FileChannel file, long offset, long bytes) throws IOException {
        if (bytes > Integer.MAX_VALUE) throw new IOException("Progressive PCM region exceeds 2 GiB");
        final MappedByteBuffer mapped = file.map(FileChannel.MapMode.READ_WRITE, offset, bytes);
        mapped.order(ORDER);
        final FloatBuffer floats = mapped.asFloatBuffer();
        return new ProgressivePcmSample.Region() {
            @Override public void write(float[] samples, int offset, long byteOffset, int count) {
                // Absolute bulk put: the audio thread's absolute get() never touches this view's
                // position, so no shared cursor is mutated across threads.
                floats.put((int) (byteOffset / 4), samples, offset, count);
            }

            @Override public float get(long byteOffset) {
                return floats.get((int) (byteOffset / 4));
            }
        };
    }

    @Override
    public void close() {
        // See class doc: the mapping is intentionally left to GC after the spool file is unlinked.
    }
}
