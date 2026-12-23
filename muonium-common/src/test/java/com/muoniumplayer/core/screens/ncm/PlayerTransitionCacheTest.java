package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlayerTransitionCacheTest {
    @Test
    void layerDrawLeavesLocalOpacityAndRestoresTheOuterFadeAfterFailure() {
        var outer = new Panel().setAlpha(.5f);
        var group = new Panel().setAlpha(.6f);
        var child = new Panel().setAlpha(.8f);
        outer.addChild(group);
        group.addChild(child);
        assertEquals(.24f, child.getAlpha(), .0001f);
        assertThrows(IllegalStateException.class, () -> group.paintLayer(() -> {
            assertEquals(1f, group.getAlpha());
            assertEquals(.6f, group.getWidgetAlpha());
            assertEquals(.8f, child.getAlpha());
            throw new IllegalStateException("cancel layer");
        }));
        assertEquals(.3f, group.getAlpha(), .0001f);
        assertEquals(.24f, child.getAlpha(), .0001f);
    }

    @Test
    void partialRepaintIncludesThePreviousHoverAndRejectsOverlappingNeighbours() {
        PlayerBarCache.Band band = new PlayerBarCache.Band(false);
        Panel previous = new Panel().setBounds(15, 0, 12, 24);
        Panel skipped = new Panel().setBounds(30, 0, 12, 24);
        Panel hovered = new Panel().setBounds(45, 0, 12, 24);
        Panel neighbour = new Panel().setBounds(60, 0, 12, 24);
        band.include(hovered);
        band.include(previous);
        assertTrue(band.intersects(skipped));
        assertFalse(band.intersects(neighbour));
        assertTrue(band.fits(List.of(neighbour, previous, hovered, skipped)));
        neighbour.setPosition(56, 0);
        assertFalse(band.fits(List.of(neighbour, hovered)));
        neighbour.setHidden(true);
        assertTrue(band.fits(List.of(neighbour, hovered)));
        band.clear();
        assertFalse(band.intersects(previous));
    }

    @Test
    void verticalRepaintUsesAbsolutePositionsInTheScrolledList() {
        PlayerBarCache.Band band = new PlayerBarCache.Band(true);
        Panel parent = new Panel().setBounds(5, 30, 120, 60);
        Panel row = new Panel().setBounds(7, -10, 100, 26);
        parent.addChild(row);
        band.include(row);
        assertTrue(band.intersects(new Panel().setBounds(15, 35, 7, 5)));
        assertFalse(band.intersects(new Panel().setBounds(15, 8, 7, 5)));
    }

    @Test
    void sidebarMotionCanReuseGridButViewportEdgesAndUnknownGeometryCannot() {
        assertFalse(PlayerTransitionCachePolicy.nearViewport(60, 160, 140, 80, 480, 300));
        assertFalse(PlayerTransitionCachePolicy.nearViewport(300, 415, 140, 80, 480, 300));
        assertTrue(PlayerTransitionCachePolicy.nearViewport(142, 90, 140, 80, 480, 300));
        assertTrue(PlayerTransitionCachePolicy.nearViewport(624, 230, 140, 80, 480, 300));
        assertTrue(PlayerTransitionCachePolicy.nearViewport(Double.NaN, 0, 140, 80, 480, 300));
        assertTrue(PlayerTransitionCachePolicy.nearViewport(60, 160, 140, 80, 0, 0));
    }

    @Test
    void portableRecordingCannotBorrowGlPixelsOrReplayDeviceImages() throws Exception {
        String cache = read("core/screens/ncm/PlayerTransitionContentCache.java");
        String session = read("render/skija/DxSession.java");
        assertTrue(cache.contains("SkijaImages.recordingPortable() ? DxSession.playerContext() : SkijaGfx.context()"));
        assertTrue(cache.contains("this.context == playerContext()"));
        assertTrue(cache.contains("try (Image dxImage = DxSession.snapshotPlayer(bounds))"));
        assertTrue(session.contains("live.main().getCanvas() != SkijaGfx.canvas()"));
        assertTrue(region(session, "private static void reset()", "private static void openLive()")
                .contains("PlayerTransitionContentCache.clearAll()"));
        String close = region(session, "private static void closeLive()", "public static void close()");
        assertTrue(close.indexOf("reset();") >= 0 && close.indexOf("reset();") < close.indexOf("old.close()"));
    }

    @Test
    void stationaryReuseNeedsANewLiveCaptureAfterSettling() {
        PlayerTransitionCachePolicy policy = new PlayerTransitionCachePolicy();
        assertFalse(policy.settled(0, 1, 1, true));
        policy.captured(100);
        assertFalse(policy.settled(449_999_999L, 1, 1, true));
        assertTrue(policy.settled(450_000_000L, 1, 1, true));
        assertFalse(policy.canReuseIdle(450_000_000L));
        policy.captured(450_000_000L, true);
        assertTrue(policy.canReuseIdle(450_000_001L));
        assertFalse(policy.canReuseIdle(1_200_000_001L));
        assertFalse(policy.settled(460_000_000L, 1, 2, true));
        assertFalse(policy.canReuseIdle(460_000_000L));
        assertTrue(policy.settled(910_000_000L, 1, 2, true));
        policy.captured(910_000_000L, true);
        assertFalse(policy.settled(920_000_000L, 2, 2, true));
        assertFalse(policy.canReuseIdle(920_000_000L));
        assertFalse(policy.settled(1_500_000_000L, 2, 2, false));
        assertFalse(policy.settled(1_500_000_001L, 2, 2, true));
        policy.reset();
        assertFalse(policy.settled(2_000_000_000L, 2, 2, true));
    }

    @Test
    void captureHasPixelAndTimeBounds() {
        PlayerTransitionCachePolicy policy = new PlayerTransitionCachePolicy();
        assertTrue(policy.canCapture(1_000_000_000L, 1920, 1080));
        assertFalse(policy.canCapture(1_000_000_000L, 8192, 8192));
        assertFalse(policy.canCapture(1_000_000_000L, 0, 100));
        policy.captured(1_000_000_000L);
        assertFalse(policy.canCapture(1_100_000_000L, 1920, 1080));
        assertTrue(policy.canCapture(1_250_000_000L, 1920, 1080));
        assertTrue(policy.isFresh(1_750_000_000L));
        assertFalse(policy.isFresh(1_750_000_001L));
        assertFalse(policy.isFresh(999_999_999L));
        policy.reset();
        assertFalse(policy.isFresh(1_000_000_000L));
    }

    @Test
    void worldFrameRateAloneDoesNotStripSoftening() {
        PlayerTransitionCachePolicy policy = new PlayerTransitionCachePolicy();
        assertTrue(policy.canSoften(1_000_000L, 60.0));
        policy.observeComposite(3_000_000L);
        assertFalse(policy.canSoften(1_000_000L, 60.0));
        assertTrue(policy.canSoften(1_000_000L, 16.0));
        assertFalse(policy.canSoften(PlayerTransitionCachePolicy.MAX_PIXELS, 16.0));
    }

    @Test
    void coldOpenDoesNotBuildTheTreeBeforeStartingMotion() throws Exception {
        String screen = read("core/screens/ncm/NCMScreen.java");
        String init = region(screen, "public void initGui()", "public void markDirty()");
        assertFalse(init.contains("this.checkDirty()"));
        assertFalse(init.contains("this.layout()"));
        assertFalse(init.contains("new HomePanel()"));
        assertTrue(init.contains("PlayerIslandTransition.open(HudConfig.playerFadeSpeed)"));
        String prepare = region(screen, "private void advanceInitialLayout()", "private float initialContentReveal()");
        assertTrue(prepare.contains("++this.initialSurfaceFrames <= 1"));
        assertTrue(prepare.contains("switch (this.initialLayoutStage)"));
    }

    @Test
    void cacheOnlyCapturesSettledContentAndLeavesControlsLive() throws Exception {
        String screen = read("core/screens/ncm/NCMScreen.java");
        int draw = screen.indexOf("this.transitionContent.draw(");
        int capture = screen.indexOf("this.transitionContent.capture(");
        int controls = screen.indexOf("this.controlsBar.renderWidget(");
        assertTrue(draw >= 0 && capture > draw && controls > capture);
        assertTrue(screen.substring(draw, controls).contains("!motionRunning && this.isContentLayoutReady()"));
        assertTrue(screen.contains("((HomePanel) this.currentPanel).pumpPendingUi();"));
        assertTrue(screen.contains("this.transitionContent.clear();"));
        String cache = read("core/screens/ncm/PlayerTransitionContentCache.java");
        assertFalse(cache.contains("readPixels("));
        assertFalse(cache.contains("saveLayer("));
        assertFalse(cache.contains("renderWidget("));
        assertTrue(cache.contains("this.source.close()") && cache.contains("this.image.close()"));
        assertTrue(cache.contains("SkijaHost.snapshotContent("));
        assertTrue(cache.contains("this.effect != null"));
        assertTrue(cache.contains("this.generation == contentGeneration"));
        assertTrue(cache.contains("try (Image hostImage = SkijaHost.snapshotContent("));
        assertTrue(cache.contains("this.snapshotSurface.makeImageSnapshot()"));
        assertTrue(cache.contains("this.captureTranslateX - this.left"));
        assertTrue(screen.contains("this.currentPanel instanceof HomePanel")
                && screen.contains("isTransitionSnapshotReady()"));
        assertTrue(screen.contains("if (reopening) this.initialSurfaceFrames = 0;"));
        String prepare = region(screen, "private void advanceInitialLayout()", "private float initialContentReveal()");
        int queue = prepare.indexOf("case 4: this.layoutQueue();");
        int publish = prepare.indexOf("prewarmStage = Math.max(prewarmStage, this.initialLayoutStage)");
        assertTrue(queue >= 0 && queue < publish && publish < prepare.indexOf("++this.initialLayoutStage;"));
        assertTrue(screen.contains("this.currentPanel != null && !this.contentHitStateStale"));
    }

    private static String read(String relative) throws Exception {
        Path path = ProjectPaths.sourceFile(Paths.get("com/muoniumplayer", relative));
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String region(String text, String start, String end) {
        int begin = text.indexOf(start);
        assertTrue(begin >= 0);
        int until = text.indexOf(end, begin + start.length());
        assertTrue(until > begin);
        return text.substring(begin, until);
    }
}
