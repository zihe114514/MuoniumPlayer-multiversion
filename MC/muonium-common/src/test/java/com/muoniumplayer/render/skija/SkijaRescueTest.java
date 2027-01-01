package com.muoniumplayer.render.skija;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SkijaRescueTest {
    private final SkijaNatives.Status missing = new SkijaNatives.Status(false, "windows/x64", "0.143.17",
            null, null, List.of(), List.of(), null, false);

    private SkijaNatives.Rescue notice(SkijaCompanionDownload.Phase phase, int progress, String restart) {
        return SkijaNatives.describeRescue(missing, new SkijaCompanionDownload.State(phase, progress, "fixture"), restart);
    }

    @Test void byteCompletionIsNeverReportedAsAnInstalledPackage() {
        var progress = notice(SkijaCompanionDownload.Phase.DOWNLOADING, 42, null);
        assertTrue(progress.title().contains("42%"));
        assertEquals(42, progress.percent());
        var verify = notice(SkijaCompanionDownload.Phase.DOWNLOADING, 100, null);
        assertEquals(-1, verify.percent());
        assertTrue(verify.title().contains("校验"));
        assertEquals(-1, notice(SkijaCompanionDownload.Phase.INSTALLING, 100, null).percent());
        var done = notice(SkijaCompanionDownload.Phase.DONE, 100, "倒计时");
        assertEquals(100, done.percent());
        assertTrue(done.lines().contains("倒计时"));
        assertTrue(done.lines().stream().noneMatch(line -> line.contains("完全退出")));
    }

    @Test void failedOrUnavailablePackKeepsTheManualRoute() {
        for (var phase : List.of(SkijaCompanionDownload.Phase.FAILED, SkijaCompanionDownload.Phase.IDLE)) {
            var problem = notice(phase, 0, null);
            assertFalse(problem.showBar());
            String details = String.join(" ", problem.lines());
            assertTrue(details.contains(missing.expectedDirectory()));
            assertTrue(details.contains(missing.expectedPackageName()));
            assertTrue(details.contains(SkijaNatives.NATIVE_DOWNLOAD_PAGE));
        }
    }
}
