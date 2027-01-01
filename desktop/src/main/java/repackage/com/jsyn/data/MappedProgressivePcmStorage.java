package repackage.com.jsyn.data;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;

/** Windows desktop PCM spool. Only the stream worker maps and writes regions. */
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
