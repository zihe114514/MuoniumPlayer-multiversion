package repackage.com.jsyn.data;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;

/** Java 25 implementation, deliberately absent from older Minecraft targets. */
public final class Java25ProgressivePcmStorage implements ProgressivePcmSample.Storage {
    private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.nativeOrder());
    private final Arena arena = Arena.ofShared();

    @Override public ProgressivePcmSample.Region map(FileChannel file, long offset, long bytes) throws IOException {
        MemorySegment segment = file.map(FileChannel.MapMode.READ_WRITE, offset, bytes, arena);
        return new ProgressivePcmSample.Region() {
            @Override public void write(float[] samples, int offset, long byteOffset, int count) {
                MemorySegment.copy(MemorySegment.ofArray(samples), offset * 4L, segment, byteOffset, count * 4L);
            }

            @Override public float get(long byteOffset) { return segment.get(FLOAT, byteOffset); }
        };
    }

    @Override public void close() { arena.close(); }
}
