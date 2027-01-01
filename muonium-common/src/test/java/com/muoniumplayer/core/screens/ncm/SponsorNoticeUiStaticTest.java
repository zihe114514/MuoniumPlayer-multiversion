package com.muoniumplayer.core.screens.ncm;

import static com.muoniumplayer.testsupport.PlayerLayerWiring.assertLayer;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SponsorNoticeUiStaticTest {
    private static final Path JAVA = ProjectPaths.sharedJava();
    private static final Path NCM = JAVA.resolve("com/muoniumplayer/core/screens/ncm");

    @Test
    void startupCountsOnceThroughSharedExtensionNotPlayerOpenOrRender() throws IOException {
        String extension = Files.readString(JAVA.resolve("com/muoniumplayer/core/MuoniumPlayerExtension.java"));
        String screen = read("NCMScreen.java");
        assertTrue(body(extension, "public void init(OpenAPI api)").contains("SponsorNotice.beginSession()"));
        assertFalse(screen.contains("SponsorNotice.beginSession()"));
        assertFalse(body(screen, "public void initGui()").contains("new SponsorNoticeOverlay"));
    }

    @Test
    void modelPromptWinsAndSponsorWaitsForFullySettledIdlePlayer() throws IOException {
        String screen = read("NCMScreen.java");
        assertTrue(screen.indexOf("this.maybeShowModelNotice();") < screen.indexOf("this.maybeShowSponsorNotice();"));
        assertTrue(body(screen, "private void maybeShowModelNotice()").contains("this.sponsorDeferredForHost = true"));
        String mount = body(screen, "private void maybeShowSponsorNotice()");
        for (String gate : new String[]{"this.sponsorDeferredForHost", "isContentLayoutReady()", "this.dirty", "this.closing",
                "this.musicLyricsPanel != null", "isModalOverlayActive()", "this.prevAnimatingPanel != null",
                "this.panelSoloFadeActive", "this.isContentPageLoading()", "this.themeTransitionRenderer.isActive()",
                "this.playQueuePanel.isVisible()", "this.pendingClickActive", "controls().buttonDown(0)", "SponsorNotice.shouldShow()"}) {
            assertTrue(mount.contains(gate), "missing sponsor presentation gate: " + gate);
        }
        // 2026-11-27 加载不再是盖在旧页上的遮罩，而是当前页（DeferredPanel）自己的加载态。
        // 「用户正盯着加载中的页面时别弹赞助卡」这条意图不变，判据换成当前页是否在等数据。
        String loadingGate = body(screen, "private boolean isContentPageLoading()");
        assertTrue(loadingGate.contains("this.currentPanel instanceof DeferredPanel"));
        assertTrue(loadingGate.contains("((DeferredPanel) this.currentPanel).isLoading()"));
        assertTrue(mount.indexOf("SponsorNotice.snapshot()") < mount.indexOf("SponsorNotice.markShownThisSession()"));
        assertTrue(mount.indexOf("overlay.onInit()") < mount.indexOf("SponsorNotice.markShownThisSession()"));
        assertTrue(mount.contains("snapshot.canHideForever()"));
    }

    @Test
    void sponsorOwnsAllModalInputAndIsReleasedOnlyAfterExitOrHostRemoval() throws IOException {
        String screen = read("NCMScreen.java");
        assertLayer("SPONSOR", "sponsorNoticeOverlay", "SponsorNoticeOverlay", "ESCAPE_ONLY", "handleEscape",
                ".release(SponsorNoticeOverlay::releaseResources)", ".onHostClose(SponsorNoticeOverlay::onHostClosed)");
        assertLayer("DOWNLOAD", "downloadManagerOverlay", "DownloadManagerOverlay", "ESCAPE_ONLY", "handleEscape",
                ".onHostClose(DownloadManagerOverlay::handleEscape)");
        assertTrue(ModalRouter.Id.DOWNLOAD.ordinal() < ModalRouter.Id.SPONSOR.ordinal());
        assertTrue(body(screen, "public boolean isModalOverlayActive()").contains("layers.owner() != null"));
        assertTrue(body(screen, "public void mouseReleased(").contains("pointer.release(pointerOwner(), ScreenInput.focusStamp())"));
        assertTrue(body(screen, "private void cancelPointer(").contains("pendingClickActive = false"));
        assertTrue(body(screen, "public void onGuiClosed()").contains("layers.closeHost()"));
        assertFalse(body(screen, "public void onGuiClosed()").contains("SponsorNotice.beginSession()"));
    }

    @Test
    void popupUsesSharedMotionAndPairedLayoutAndSafeScrollHitRegions() throws IOException {
        String overlay = read("SponsorNoticeOverlay.java");
        for (String contract : new String[]{"extends NCMPanel", "SheetClock.cascade()", "clock.isGone()", "clock.requestDismiss()",
                "NcmExpressive.shell(", "layout.render(", "layout.dispatch(", "insideViewport(x, y)",
                "return acceptsInput() && testHovered(x, y)", "if (!acceptsInput()) return;", "readReserve()"}) {
            assertTrue(overlay.contains(contract), "missing popup contract: " + contract);
        }
        assertTrue(overlay.contains("if (resolved || (never && !repeat)) return"));
        assertTrue(overlay.contains("neverButton.setHidden(!repeat)"));
        assertTrue(overlay.replace("\r\n", "\n").contains("if (never) forever.run();\n        else later.run();"));
    }

    @Test
    void imagesAreBundledContainAndLinksUseTheExistingWhitelistAndExplicitActions() throws IOException {
        String overlay = read("SponsorNoticeOverlay.java");
        assertTrue(overlay.contains("https://afdian.com/a/xinshibaobao"));
        assertTrue(overlay.contains("https://melodifymc.cc.cd/sponsor.html#wechat"));
        assertTrue(overlay.contains("images.requestResource(channel.resource)"));
        assertTrue(overlay.contains("images.drawResource(channel.resource"));
        assertTrue(overlay.contains("6, true, getAlpha() * reveal"));
        assertTrue(overlay.contains("AnnouncementChecker.isLinkAllowed(url)"));
        assertTrue(overlay.contains("BrowserUtils.open(url)"));
        assertTrue(overlay.contains("KeyboardUtils.setClipboardString(url)"));
        assertFalse(overlay.contains("images.prime("));
        assertFalse(overlay.contains("images.request("));
        assertFalse(overlay.contains("已付款"));
    }

    private static String read(String file) throws IOException { return Files.readString(NCM.resolve(file)); }
    private static String body(String source, String signature) {
        int signatureAt = source.indexOf(signature);
        assertTrue(signatureAt >= 0, "missing " + signature);
        int start = source.indexOf('{', signatureAt), depth = 1;
        for (int i = start + 1; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            if (source.charAt(i) == '}' && --depth == 0) return source.substring(start + 1, i);
        }
        throw new AssertionError("unbalanced " + signature);
    }
}
