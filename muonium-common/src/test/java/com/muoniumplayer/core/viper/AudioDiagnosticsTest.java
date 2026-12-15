package com.muoniumplayer.core.viper;

import org.junit.jupiter.api.Test;
import repackage.com.jsyn.engine.AudioDiagnostics;
import static org.junit.jupiter.api.Assertions.*;

class AudioDiagnosticsTest {
    @Test void intervalTotalsAndRollingPercentilesAreSeparate() {
        AudioDiagnostics.setEnabled(true);
        try {
            var meter = AudioDiagnostics.current();
            double[] buffer = new double[128];
            buffer[0] = -1.25;
            buffer[1] = Double.NaN;
            meter.record(buffer, 2, 48000, 2000000, 0, 2000000);
            buffer[0] = buffer[1] = 0;
            for (int i = 0; i < 2048; i++) meter.record(buffer, 2, 48000, 1000, 3000, 5000);
            var snapshot = meter.snapshot();
            assertEquals(2049, snapshot.blocks());
            assertEquals(48000, snapshot.rate());
            assertEquals(1.25, snapshot.peak());
            assertEquals(1, snapshot.over());
            assertEquals(1, snapshot.invalid());
            assertEquals(1, snapshot.slow());
            assertEquals(.005, snapshot.totalMs());
            assertEquals(.001, snapshot.viperMs());
            assertEquals(.003, snapshot.roomMs());
        } finally {
            AudioDiagnostics.setEnabled(false);
        }
        assertNull(AudioDiagnostics.current());
    }
}
