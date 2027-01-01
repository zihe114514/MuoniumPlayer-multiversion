package com.muoniumplayer.render.skija;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Guards delayed-GUI glass sampling and island compositing order on every deferred port. */
class PostCompositeOverlayStaticTest {
    private static final String EMPTY_SUPPRESSED_OVERLAY_GUARD =
            "if (editorOrOtherUi && !DownloadDynamicIsland.isDownloadActive()\n"
                    + "                && !DownloadDynamicIsland.needsChatOverlay()\n"
                    + "                && !DownloadDynamicIsland.needsTrackNoticeOverlay()) return;";

    @Test
    void deferredScreenRegistrationDoesNotOpenAnEmptySkijaFrame() throws Exception {
        Path repository = ProjectPaths.repoRoot();
        for (String port : DELAYED_PORTS) {
            Path client = repository.resolve(port).resolve(Path.of("src", "main", "java",
                    "com", "muoniumplayer", "MuoniumPlayerClient.java"));
            String source = Files.readString(client, StandardCharsets.UTF_8).replace("\r\n", "\n");
            int start = source.indexOf("public void onScreenRendered(Screen screen)");
            String overlay = source.substring(start);
            assertFalse(overlay.contains("inSkijaFrame(() -> onScreenRenderedUnguarded(screen))"),
                    port + ": registering a deferred task must not open a drawing frame");
            assertTrue(emptyGuardIndex(overlay) >= 0,
                    port + ": empty suppressed overlays must not be scheduled");
            assertTrue(overlay.contains("if (!SkijaHost.deferPostCompositeOverlay(islandOverlay)) inSkijaFrame(islandOverlay);"),
                    port + ": immediate fallback must still have paired begin/end");
        }
    }

    @Test
    void immediatePortsKeepTheDrawingFrameButRejectEmptyOverlaysBeforeIt() throws Exception {
        Path repository = ProjectPaths.repoRoot();
        for (String port : List.of("1.20.1 recode", "1.21.1")) {
            Path client = repository.resolve(port).resolve(Path.of("src", "main", "java",
                    "com", "muoniumplayer", "MuoniumPlayerClient.java"));
            String source = Files.readString(client, StandardCharsets.UTF_8).replace("\r\n", "\n");
            String overlay = source.substring(source.indexOf("public void onScreenRendered(Screen screen)"));
            int guard = emptyGuardIndex(overlay);
            int frame = overlay.indexOf("inSkijaFrame(() -> onScreenRenderedUnguarded(screen));");
            assertTrue(guard >= 0 && frame > guard, port + ": reject no-op before snapshot/clear/composite");
            int tick = overlay.indexOf("Interpolations.calcFrameDelta();");
            int idlePlayer = overlay.indexOf("!DownloadDynamicIsland.needsScreenOverlay()");
            assertTrue(tick >= 0 && tick < idlePlayer, port + ": the room must fade in even with no island");
            assertEquals(tick, overlay.lastIndexOf("Interpolations.calcFrameDelta();"), port + ": one tick per pass");
        }
    }

    @Test
    void morphingPlayerRejectsTheEmptyTopmostPassBeforeOpeningAFrame() throws Exception {
        for (String port : List.of("1.20.1 recode", "1.21.1", "1.21.10",
                "1.21.11 recode", "26.1.2", "26.2", "26.3", "26.4", "26.4.1")) {
            Path client = ProjectPaths.repoRoot().resolve(port).resolve(Path.of("src", "main", "java",
                    "com", "muoniumplayer", "MuoniumPlayerClient.java"));
            String source = Files.readString(client, StandardCharsets.UTF_8).replace("\r\n", "\n");
            String overlay = source.substring(source.indexOf("public void onScreenRendered(Screen screen)"));
            int guard = overlay.indexOf("!DownloadDynamicIsland.needsScreenOverlay()");
            int frame = overlay.indexOf(DELAYED_PORTS.contains(port)
                    ? "Runnable islandOverlay" : "inSkijaFrame(() -> onScreenRenderedUnguarded(screen));");
            assertTrue(guard >= 0 && guard < frame, port + ": skip the empty capture/clear/composite pass");
            assertTrue(overlay.contains("&& !AutomixTransitionAnimation.hasStandaloneOverlay()) return;"),
                    port + ": an active standalone ring must retain its drawing pass");
        }
    }

    /** Indentation can change when lifecycle cleanup is moved into finally; conditions/order cannot. */
    private static int emptyGuardIndex(String source) {
        // Quote each non-whitespace token so all logical operators and the return remain mandatory.
        String expression = java.util.Arrays.stream(EMPTY_SUPPRESSED_OVERLAY_GUARD.split("\\s+"))
                .map(java.util.regex.Pattern::quote).collect(java.util.stream.Collectors.joining("\\s+"));
        java.util.regex.Matcher match = java.util.regex.Pattern.compile(expression).matcher(source);
        return match.find() ? match.start() : -1;
    }

    private static final List<String> DELAYED_PORTS = List.of(
            "1.21.10", "1.21.11 recode", "26.1.2", "26.2", "26.3", "26.4", "26.4.1");

    @Test
    void baseScreenIsCompositedThenSampledBeforeIslandOverlay() throws Exception {
        Path repository = ProjectPaths.repoRoot();
        for (String port : DELAYED_PORTS) {
            Path host = repository.resolve(port).resolve(Path.of("src", "main", "java",
                    "com", "muoniumplayer", "render", "skija", "SkijaHost.java"));
            String source = Files.readString(host, StandardCharsets.UTF_8);
            int compositeFrame = source.indexOf("public static void compositeFrame()");
            int deferMethod = source.indexOf("public static boolean deferPostCompositeOverlay", compositeFrame);
            assertTrue(compositeFrame >= 0 && deferMethod > compositeFrame,
                    port + ": expected frame compositor and deferred overlay hook");

            String compositor = source.substring(compositeFrame, deferMethod);
            int consumeQueuedOverlay = compositor.indexOf("Runnable topOverlay = postCompositeOverlay;");
            int clearQueuedOverlay = compositor.indexOf("postCompositeOverlay = null;", consumeQueuedOverlay);
            boolean explicitTarget = !port.equals("1.21.10");
            String fbo = explicitTarget ? "targetFbo" : "0";
            int captureBase = compositor.indexOf("GlassBackdrop.captureNow(" + fbo + ", window.getWidth(), window.getHeight(),");
            int captureTopmost = compositor.indexOf("GlassBackdrop.captureTopmostNow(" + fbo + ", window.getWidth(), window.getHeight());");
            int drawIsland = compositor.indexOf(explicitTarget
                    ? "renderPostCompositeOverlay(topOverlay, targetFbo)" : "renderPostCompositeOverlay(topOverlay)");
            if (explicitTarget) {
                int drawMain = compositor.indexOf("composite(targetFbo);");
                assertTrue(drawMain > captureBase && drawMain < captureTopmost, port + ": base and lens must share the real frame");
            }
            assertTrue(consumeQueuedOverlay >= 0 && clearQueuedOverlay > consumeQueuedOverlay,
                    port + ": queued overlay must be consumed exactly at frame composition");
            assertTrue(captureBase >= 0 && captureTopmost > captureBase && drawIsland > captureTopmost,
                    port + ": sample the completed base GUI before drawing the island over it");

            int defer = source.indexOf("public static boolean deferPostCompositeOverlay");
            int deferEnd = source.indexOf("private static void renderPostCompositeOverlay", defer);
            String deferBody = source.substring(defer, deferEnd);
            assertTrue(deferBody.contains("context == null") && deferBody.contains("offscreen == null"),
                    port + ": uninitialized hosts must use the paired immediate fallback");
            assertTrue(deferBody.contains("postCompositeOverlay = overlay;")
                            && deferBody.contains("return true;"),
                    port + ": deferred render request must be retained until the composite hook");
        }
    }
}
