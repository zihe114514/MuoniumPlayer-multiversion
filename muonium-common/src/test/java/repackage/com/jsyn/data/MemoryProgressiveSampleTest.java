package repackage.com.jsyn.data;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

class MemoryProgressiveSampleTest {
    @Test void publishedStereoRegionsAllowSeekWithoutFiles() throws Exception {
        ProgressivePcmSample sample = ProgressivePcmSample.inMemory(8000);
        try (sample) {
            float[] audio = new float[2 * 262149];
            for (int i = 0; i < audio.length; i++) audio[i] = i * .0001f;
            sample.append(audio, audio.length / 2);
            assertEquals(262149, sample.availableFrames());
            assertEquals(audio[audio.length - 1], sample.readDouble(audio.length - 1));
            assertEquals(audio[15], sample.readDouble(15));
            assertEquals(0.0, sample.readDouble(audio.length));
            sample.finish();
            assertThrows(IOException.class, () -> sample.append(audio, 1));
        }
        assertEquals(0.0, sample.readDouble(15));
        sample.close();
        assertThrows(IOException.class, () -> ProgressivePcmSample.inMemory(Long.MAX_VALUE));
    }
}
