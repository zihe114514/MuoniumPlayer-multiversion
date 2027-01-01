package repackage.com.jsyn.ports;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import repackage.com.jsyn.data.FloatSample;
import repackage.com.jsyn.data.ProgressivePcmSample;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ProgressiveQueueTest {
    @Test void queueDoesNotConsumeAnUnpublishedFrameAndEndsOnlyOnce() {
        UnitDataQueuePort queue = new UnitDataQueuePort("fixture");
        QueueDataCommand command = queue.createQueueDataCommand(new FloatSample(128));
        AtomicInteger published = new AtomicInteger();
        AtomicInteger completed = new AtomicInteger();
        command.setFrameAvailability(frame -> frame < published.get() ? 1 : published.get() == 3 ? -1 : 0);
        command.setCallback(new UnitDataQueueCallback() {
            @Override public void started(QueueDataEvent event) {}
            @Override public void looped(QueueDataEvent event) {}
            @Override public void finished(QueueDataEvent event) { completed.incrementAndGet(); }
        });
        command.run();
        assertEquals(0, queue.nextFrameAvailability());
        assertEquals(0, queue.getFrameCount());
        published.set(3);
        for (int i = 0; i < 3; i++) {
            assertEquals(1, queue.nextFrameAvailability());
            queue.beginFrame(1d / 48_000);
            queue.endFrame();
        }
        assertEquals(-1, queue.nextFrameAvailability());
        queue.firePendingCallbacks();
        queue.firePendingCallbacks();
        assertEquals(3, queue.getFrameCount());
        assertEquals(1, completed.get());
    }

    @Test void diskSpoolPublishesAcrossMappingBoundaryAndReleasesFile(@TempDir Path directory) throws Exception {
        assumeTrue(ProgressivePcmSample.supported(), "26.1.2 Java 25 storage is not on this target");
        float[] samples = new float[600_000];
        samples[2] = 0.25f;
        samples[524_288] = -0.125f;
        try (ProgressivePcmSample pcm = new ProgressivePcmSample(directory)) {
            pcm.append(samples, 300_000);
            assertEquals(300_000, pcm.availableFrames());
            assertEquals(0.25, pcm.readDouble(2));
            assertEquals(-0.125, pcm.readDouble(524_288));
            assertEquals(0.0, pcm.readDouble(600_000));
        }
        try (var entries = Files.list(directory)) {
            assertEquals(0, entries.count());
        }
    }
}
