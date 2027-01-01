package com.muoniumplayer.render.skija;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;

import static com.muoniumplayer.render.skija.StartupRecovery.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class StartupRecoveryTest {
    @Test void onlyLoadedNativesAllowContinuation() {
        for (var phase : SkijaCompanionDownload.Phase.values()) {
            assertNotEquals(CONTINUE, StartupRecovery.action(false, phase, true));
            assertEquals(WAIT, StartupRecovery.action(false, phase, false));
            assertEquals(CONTINUE, StartupRecovery.action(true, phase, true));
        }
        assertEquals(WAIT, StartupRecovery.action(false, SkijaCompanionDownload.Phase.DONE, true));
        assertEquals(RETRY, StartupRecovery.action(false, SkijaCompanionDownload.Phase.FAILED, true));
        assertTrue(StartupRecovery.required(false, false, false));
        assertTrue(StartupRecovery.required(false, true, true));
        assertTrue(StartupRecovery.required(true, true, false));
        assertFalse(StartupRecovery.required(true, true, true));
        assertFalse(StartupRecovery.required(true, false, false));
    }

    @Test void backoffIsBoundedAndStartsAfterFailure() {
        for (int i = 1; i <= 5; i++) {
            assertEquals(List.of(10, 20, 40, 80, 80).get(i - 1).longValue() * 1_000_000_000L,
                    SkijaCompanionDownload.retryDelayNanos(i));
        }
    }

    @Test void offlineRescueKeepsManualRestartAndLegacyWarningAboveButtons() {
        var status = new SkijaNatives.Status(false, "windows/x64", "0.143.17", null, null,
                List.of(), List.of(), null, false);
        var rescue = SkijaNatives.describeRescue(status,
                new SkijaCompanionDownload.State(SkijaCompanionDownload.Phase.DONE, 100, null), null);
        for (int width : new int[]{240, 320, 640}) {
            List<String> lines = new ArrayList<>();
            StartupRecovery.paint(width, 170, s -> s.length() * 9, (x, y, r, b, c) -> {
                assertTrue(x >= 0 && r <= width && b < StartupRecovery.buttonsY(170));
            }, (s, x, y, c) -> {
                assertTrue(x + s.length() * 9 <= width && y + 9 < StartupRecovery.buttonsY(170));
                lines.add(s);
            }, rescue, true);
            String all = String.join("", lines);
            assertTrue(all.contains("MuoniumConfig"));
            assertTrue(all.contains("完全退出游戏"));
            assertTrue(all.contains("启动器"));
        }
    }
}
