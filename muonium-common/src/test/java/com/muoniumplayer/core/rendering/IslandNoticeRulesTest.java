package com.muoniumplayer.core.rendering;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IslandNoticeRulesTest {
    @Test
    void downloadAndInferenceSuccessUseBubblesButFailureAndCoveredSurfacesDoNot() {
        assertTrue(IslandNoticeRules.completionUsesBubble(true, false));
        assertTrue(IslandNoticeRules.completionUsesBubble(false, true));
        assertTrue(IslandNoticeRules.completionUsesBubble(false, false, true));
        assertFalse(IslandNoticeRules.completionUsesBubble(false, false));
        assertFalse(IslandNoticeRules.completionUsesBubble(false, false, false));
        assertTrue(IslandNoticeRules.downloadCompletionUsesBubble(true, true, false, false, 0));
        assertTrue(IslandNoticeRules.downloadCompletionUsesBubble(true, true, false, true, 1));
        assertFalse(IslandNoticeRules.downloadCompletionUsesBubble(true, true, false, true, 2));
        assertFalse(IslandNoticeRules.downloadCompletionUsesBubble(true, false, false, false, 0));
        assertFalse(IslandNoticeRules.downloadCompletionUsesBubble(true, true, true, false, 0));
        // 播放器界面打开时，成功气泡不叠在主界面上；三种成功气泡一视同仁。
        assertFalse(IslandNoticeRules.completionUsesBubble(true, false, false, true));
        assertFalse(IslandNoticeRules.completionUsesBubble(false, true, false, true));
        assertFalse(IslandNoticeRules.completionUsesBubble(false, false, true, true));
        assertTrue(IslandNoticeRules.completionUsesBubble(true, false, false, false));
        assertTrue(IslandNoticeRules.completionUsesBubble(false, true, false, false));
        assertTrue(IslandNoticeRules.completionUsesBubble(false, false, true, false));
        assertFalse(IslandNoticeRules.completionUsesBubble(false, false, false, false));
        assertTrue(IslandNoticeRules.activityBorderActive(true, false));
        assertTrue(IslandNoticeRules.activityBorderActive(false, true));
        assertTrue(IslandNoticeRules.activityBorderActive(false, false, true));
        assertFalse(IslandNoticeRules.activityBorderActive(false, false));
        assertFalse(IslandNoticeRules.activityBorderActive(false, false, false));
        assertTrue(IslandNoticeRules.bubblePresentationReady(true, true, 1f, true));
        assertFalse(IslandNoticeRules.bubblePresentationReady(true, false, 1f, true));
        assertFalse(IslandNoticeRules.bubblePresentationReady(true, true, .5f, true));
        assertFalse(IslandNoticeRules.bubblePresentationReady(true, true, 1f, false));
        assertTrue(IslandNoticeRules.keepCapsuleRow(true, true, false, false));
        assertFalse(IslandNoticeRules.keepCapsuleRow(true, true, true, false));
        assertFalse(IslandNoticeRules.keepCapsuleRow(false, true, false, false));
    }
    @Test
    void auxiliaryNoticesDefaultQuietlyWithoutHidingActionableFeedback() {
        assertTrue(IslandNoticeRules.suppressAuxiliaryNotice("LISTENING_DURATION_SUCCESS", "时长上报", false));
        assertTrue(IslandNoticeRules.suppressAuxiliaryNotice("MODEL_INFERENCE", "模型推理中", false));
        assertTrue(IslandNoticeRules.suppressAuxiliaryNotice("MODEL_INFERENCE_SUCCESS", "模型推理完成", false));
        assertFalse(IslandNoticeRules.suppressAuxiliaryNotice("MODEL_INFERENCE", "模型推理中", false, true));
        assertFalse(IslandNoticeRules.suppressAuxiliaryNotice("MODEL_INFERENCE_SUCCESS", "模型推理完成", false, true));
        assertTrue(IslandNoticeRules.suppressAuxiliaryNotice("QUALITY", "获取音质：标准", false));
        assertTrue(IslandNoticeRules.suppressAuxiliaryNotice("AMBIENT_SCENE", "平静", false));
        assertFalse(IslandNoticeRules.suppressAuxiliaryNotice("MODEL_INFERENCE_FAILURE", "模型回退", false));
        assertFalse(IslandNoticeRules.suppressAuxiliaryNotice("QUALITY", "已切换无损", false));
        assertFalse(IslandNoticeRules.suppressAuxiliaryNotice("AMBIENT_SCENE", "环境选曲未开启", false));
        assertFalse(IslandNoticeRules.suppressAuxiliaryNotice("LISTENING_DURATION_SUCCESS", "时长上报", true));
    }

    @Test
    void lowerPrioritiesNeverPreemptHigherOnes() {
        for (int current = 1; current <= 3; current++) {
            for (int incoming = 0; incoming < current; incoming++) {
                assertFalse(IslandNoticeRules.preempts(incoming, current, true, false, true, false));
            }
        }
    }

    @Test
    void highPriorityPeersAreFifo() {
        assertFalse(IslandNoticeRules.preempts(3, 3, false, false, false, false));
        assertFalse(IslandNoticeRules.preempts(3, 3, true, false, true, false));
    }

    @Test
    void instantStateInterruptsPeerButCannotStealError() {
        assertTrue(IslandNoticeRules.preempts(2, 2, false, false, true, false));
        assertFalse(IslandNoticeRules.preempts(2, 3, false, false, true, false));
    }

    @Test
    void resumedMessageGetsLegibilityProtectionExceptAgainstErrors() {
        assertFalse(IslandNoticeRules.preempts(2, 1, false, false, true, true));
        assertTrue(IslandNoticeRules.preempts(3, 1, false, false, false, true));
    }

    @Test
    void ordinaryResultsCanInterruptLoaderButNotAnotherOrdinaryResult() {
        assertTrue(IslandNoticeRules.preempts(1, 1, true, false, false, false));
        assertFalse(IslandNoticeRules.preempts(1, 1, false, false, false, false));
        assertFalse(IslandNoticeRules.preempts(1, 1, true, true, false, false));
    }

    @Test
    void errorsAndImmediateStatesOverrideDownloadsWithoutConsumingNormalNotices() {
        for (int priority = 2; priority <= 3; priority++) {
            assertTrue(IslandNoticeRules.ownsSurface(true, priority, true, false));
            assertTrue(IslandNoticeRules.ownsSurface(true, priority, false, true));
        }
        assertFalse(IslandNoticeRules.ownsSurface(true, 1, true, false));
        assertFalse(IslandNoticeRules.ownsSurface(true, 0, false, true));
        assertTrue(IslandNoticeRules.ownsSurface(true, 1, false, false));
        assertFalse(IslandNoticeRules.ownsSurface(false, 3, false, false));
    }

    @Test
    void musicCardProtectsItsSurfaceFromEveryNoticeIncludingErrors() {
        for (int priority = 0; priority <= 3; priority++) {
            for (boolean download : new boolean[]{false, true}) {
                for (boolean completion : new boolean[]{false, true}) {
                    assertFalse(IslandNoticeRules.ownsSurface(true, priority, download, completion, true));
                }
            }
        }
        assertFalse(IslandNoticeRules.ownsSurface(false, 3, false, false, true));
    }

    @Test
    void hiddenBackendlessAndCoveredFramesNeverSpendDisplayBudget() {
        assertTrue(IslandNoticeRules.presentationReady(true, true, 1f, 1.0, 1f, 1f, 1f, false));
        assertFalse(IslandNoticeRules.presentationReady(false, true, 1f, 1.0, 1f, 1f, 1f, false));
        assertFalse(IslandNoticeRules.presentationReady(true, false, 1f, 1.0, 1f, 1f, 1f, false));
        assertFalse(IslandNoticeRules.presentationReady(true, true, .50f, 1.0, 1f, 1f, 1f, false));
        assertFalse(IslandNoticeRules.presentationReady(true, true, 1f, .50, 1f, 1f, 1f, false));
        assertFalse(IslandNoticeRules.presentationReady(true, true, 1f, 1.0, .50f, 1f, 1f, false));
        assertFalse(IslandNoticeRules.presentationReady(true, true, 1f, 1.0, 1f, .50f, 1f, false));
        assertFalse(IslandNoticeRules.presentationReady(true, true, 1f, 1.0, 1f, 1f, .50f, false));
        assertTrue(IslandNoticeRules.presentationReady(true, true, 1f, 1.0, 1f, 1f, .50f, true));
    }

    @Test
    void displayMinimumsKeepMessagesReadable() {
        assertEquals(1_800L, IslandNoticeRules.minimumVisibleMillis(3, false));
        assertEquals(500L, IslandNoticeRules.minimumVisibleMillis(2, true));
        assertEquals(1_000L, IslandNoticeRules.minimumVisibleMillis(1, false));
    }

    @Test
    void downloadProgressAndCompletionStayHiddenWhileThePlayerUiIsOpen() {
        // 下载进度与完成停留和成功气泡同属「刚才发生了什么」的告知：播放器界面里不画。
        assertFalse(IslandNoticeRules.downloadContentVisible(true),
                "播放器打开时下载内容不得成为岛的显示理由");
        // 游戏 HUD、聊天栏与其他界面照常显示下载岛。
        assertTrue(IslandNoticeRules.downloadContentVisible(false));
    }

    /**
     * 渲染器把真实下载状态与 {@code downloadContentVisible} 相与后再交给显示理由和内容归属。
     * 这里用真实的 {@code ownsSurface}/{@code shouldShow} 复算那条组合，钉住一个只门禁显示理由
     * 时会出现的缺陷：下载中排队的普通通知被下载压住内容位，岛却因那条通知点亮，内容落空。
     */
    @Test
    void queuedOrdinaryNoticeOwnsTheIslandOnceTheHiddenDownloadStopsClaimingIt() {
        int ordinary = 1; // NoticePriority.NORMAL
        boolean downloading = true;
        boolean completionHold = false;
        boolean cardOwnsSurface = false;
        boolean activeNotice = true;

        // 游戏 HUD：下载在画，普通通知按既有规则让位（不允许抢占下载）。
        boolean hudVisible = IslandNoticeRules.downloadContentVisible(false);
        assertFalse(IslandNoticeRules.ownsSurface(activeNotice, ordinary,
                downloading && hudVisible, completionHold && hudVisible, cardOwnsSurface),
                "HUD 上下载进行中时普通通知仍不得抢占表面");

        // 内容决策层：被过滤的下载不再占内容位。整块岛是否可画由外层场合门禁决定。
        boolean playerVisible = IslandNoticeRules.downloadContentVisible(true);
        assertTrue(IslandNoticeRules.ownsSurface(activeNotice, ordinary,
                downloading && playerVisible, completionHold && playerVisible, cardOwnsSurface),
                "下载被场合挡住后必须释放内容位，否则岛会因通知点亮却没有内容");
        assertTrue(IslandAmbientStatus.shouldShow(true, false,
                downloading && playerVisible, completionHold && playerVisible, activeNotice),
                "显示理由只决定可绘制表面上的内容，不绕过场合门禁");
        assertFalse(IslandAmbientStatus.shouldShow(true, false,
                downloading && playerVisible, true && playerVisible, false),
                "只有下载（进行中或完成停留）时，播放器里岛不显示");
    }

    @Test
    void rendererFeedsThePlayerUiFlagIntoTheCompletionBubbleGate() throws Exception {
        java.nio.file.Path source = com.muoniumplayer.testsupport.ProjectPaths.sharedJava().resolve(
                java.nio.file.Paths.get("com", "muoniumplayer", "core", "rendering",
                        "DownloadDynamicIsland.java"));
        String renderer = java.nio.file.Files.readString(source, java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(renderer.contains("inferenceSuccessBubble, transcodeSuccessBubble, scene.playerUiOpen);"),
                "成功气泡的门禁必须读 scene.playerUiOpen，否则播放器打开时气泡会压住主界面");
    }

    @Test
    void liveDrawRechecksTheOverlayGateBeforeSelectingAnyContent() throws Exception {
        var source = com.muoniumplayer.testsupport.ProjectPaths.sharedJava().resolve(
                "com/muoniumplayer/core/rendering/DownloadDynamicIsland.java");
        String renderer = java.nio.file.Files.readString(source);
        int liveDraw = renderer.indexOf("private void renderInternal()");
        int gate = renderer.indexOf("if (!allowLiveSurface(scene))", liveDraw);
        int chooseContent = renderer.indexOf("boolean activeNotice =", liveDraw);
        assertTrue(liveDraw >= 0 && gate > liveDraw && chooseContent > gate,
                "实际绘制必须重新检查场合，不能依赖合成前的调度判定");
    }

    /**
     * 钉住的缺陷：成功气泡读了 {@code scene.playerUiOpen}，但下载进度/完成停留是另一条独立的显示
     * 理由（{@code shouldShow}），没有经过任何场合门禁，于是播放器里照样展开一整块「下载完成」岛。
     *
     * <p>同时锁住修复方式本身：从下载派生出一对「本帧对岛生效」的标志，显示理由<b>和</b>内容归属
     * 必须一起消费它。只门禁显示理由的话，下载中排队的普通通知仍被它压住内容位（{@code ownsSurface}
     * 为 false），岛却因那条通知点亮，内容落进下载兜底文案。</p>
     */
    @Test
    void rendererGatesDownloadShowReasonsAndSurfaceOwnershipOnThePlayerUi() throws Exception {
        java.nio.file.Path source = com.muoniumplayer.testsupport.ProjectPaths.sharedJava().resolve(
                java.nio.file.Paths.get("com", "muoniumplayer", "core", "rendering",
                        "DownloadDynamicIsland.java"));
        String renderer = java.nio.file.Files.readString(source, java.nio.charset.StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertTrue(renderer.contains("final boolean downloadContentVisible = "
                        + "IslandNoticeRules.downloadContentVisible(scene.playerUiOpen);"),
                "下载内容的场合门禁必须读 scene.playerUiOpen");
        assertTrue(renderer.contains("final boolean frameActiveDownload = !playbackOnly && activeDownload && downloadContentVisible;")
                        && renderer.contains("final boolean frameHoldingCompletion = !playbackOnly && holdingCompletion "
                        + "&& downloadContentVisible;"),
                "下载内容必须同时通过样式和场合门禁");
        assertTrue(renderer.contains("IslandAmbientStatus.shouldShow(enabled, alwaysOn,\n"
                        + "                frameActiveDownload, frameHoldingCompletion, activeNotice);"),
                "shouldShow 是岛的显示理由，必须消费经过场合门禁的下载标志");
        assertTrue(renderer.contains("sourceNoticePriority, frameActiveDownload, frameHoldingCompletion, cardOwnsFrame);"),
                "ownsSurface 是内容归属，必须同样消费门禁后的标志，否则下载会在播放器里压住通知的内容位");
        assertTrue(renderer.contains("final boolean renderedHoldingCompletion = !cardOwnsFrame && frameHoldingCompletion;"),
                "传给绘制与计时回执的完成停留标志必须是门禁后的值");
        // 门禁后的标志只能从「本帧对岛生效」的派生点起出现。renderInternal 里的下载生命周期段
        // （进度插值、完成判定、入场动画状态机）在它之前，必须整体读真实状态，否则开关播放器
        // 会重置下载入场动画。范围取方法体而非文件头，避免把别处 javadoc 的引用算成代码。
        int lifecycleStart = renderer.indexOf("private void renderInternal()");
        int lifecycleEnd = renderer.indexOf("boolean holdingCompletion=completing;", lifecycleStart);
        int derivation = renderer.indexOf("final boolean downloadContentVisible = ", lifecycleEnd);
        assertTrue(lifecycleStart > 0 && lifecycleEnd > lifecycleStart && derivation > lifecycleEnd,
                "派生点必须位于 renderInternal 的生命周期段之后");
        String lifecycle = renderer.substring(lifecycleStart, lifecycleEnd);
        assertTrue(lifecycle.contains("previousDownloading = activeDownload;"),
                "下载生命周期状态机必须读真实状态");
        assertEquals(0, countOf(lifecycle, "frameActiveDownload") + countOf(lifecycle, "frameHoldingCompletion")
                        + countOf(lifecycle, "downloadContentVisible"),
                "下载生命周期段不得引用场合门禁后的标志");
        assertTrue(renderer.contains("} else if (holdingCompletion) completionVisibleClock.pause();"),
                "被场合挡住的完成停留必须显式暂停时钟：只停止打点会让回到 HUD 后的首帧偷算间隔");
        int overlay = renderer.indexOf("public static boolean needsScreenOverlay()");
        assertTrue(overlay >= 0, "宿主顶层通道入口必须存在");
        int overlayEnd = renderer.indexOf("public static void beginPlayerSurfaceTransition()", overlay);
        assertTrue(overlayEnd > overlay, "needsScreenOverlay 方法体必须能定位");
        String body = renderer.substring(overlay, overlayEnd);
        assertFalse(body.contains("isDownloadActive()"),
                "needsScreenOverlay 只在播放器屏幕之上调用，不得再为下载内容打开空顶层通道");
    }

    /** 不重叠的出现次数；只用 indexOf 循环，不依赖高于共享 Java 17 基线的字符串 API。 */
    private static int countOf(String text, String token) {
        int count = 0;
        for (int at = text.indexOf(token); at >= 0; at = text.indexOf(token, at + token.length())) count++;
        return count;
    }
}
