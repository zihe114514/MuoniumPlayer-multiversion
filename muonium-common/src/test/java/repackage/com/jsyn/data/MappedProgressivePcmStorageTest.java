package repackage.com.jsyn.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** 共享层 Java 17 映射后端：七树（含 1.20.1）都用它，26.x 只在有 Arena 时优先 Java 25 后端。 */
class MappedProgressivePcmStorageTest {

    @Test
    void storageIsAvailableOnEveryLane() {
        assertTrue(ProgressivePcmSample.supported(), "共享层必须提供可用的映射后端");
    }

    @Test
    void mappedBackendPublishesAndReadsAcrossRegionBoundaries(@TempDir Path directory) throws Exception {
        float[] samples = new float[600_000];
        samples[2] = 0.25f;
        samples[524_288] = -0.125f;
        try (ProgressivePcmSample pcm = new ProgressivePcmSample(directory)) {
            pcm.append(samples, 300_000);
            assertEquals(300_000, pcm.availableFrames());
            assertEquals(0.25, pcm.readDouble(2), 1e-6);
            assertEquals(-0.125, pcm.readDouble(524_288), 1e-6);
            assertEquals(0.0, pcm.readDouble(600_000), 1e-6, "未发布的帧必须读作静音");
        }
        try (var entries = Files.list(directory)) {
            assertEquals(0, entries.count(), "close 必须把 spool 文件删掉");
        }
    }
}
