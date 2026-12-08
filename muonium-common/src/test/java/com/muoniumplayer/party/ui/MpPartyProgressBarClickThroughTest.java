package com.muoniumplayer.party.ui;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 房间进度条与底栏进度条的按压上升沿守卫：
 * 防止从「一起听」切到「服务器房间」（或关闭上层浮层）时，尚未松开的左键被进度条误吃成拖动并触发 seek。
 */
class MpPartyProgressBarClickThroughTest {

    private static final Path PARTY_OVERLAY = ProjectPaths.versionRoot()
            .getParent().resolve(Paths.get("mpparty-common", "src", "main", "java",
                    "com", "muoniumplayer", "party", "ui", "MpPartyOverlay.java"));

    /**
     * 读源码并把行尾统一成 {@code \n}。
     *
     * <p>{@code .gitattributes} 是 {@code * text=auto}，Windows 上按 {@code core.autocrlf=true}
     * 签出后工作区是 CRLF。跨行的静态断言若直接 {@code contains("…\n…")} 会只在 Linux CI 通过、
     * 本地七树 {@code :fabric:test} 变红。与 {@code PartyIdentityReportingStaticTest} 等既有守卫同一写法。</p>
     */
    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    @DisplayName("刚打开服务器房间时上层残留的左键按住不会触发拖动或 seek")
    void carriedOverMouseDownOnOpenDoesNotSeekOnRelease() {
        MpPartyOverlay overlay = new MpPartyOverlay();

        // 模拟从「一起听 → 服务器房间」按下即切层：前几帧左键仍按着且光标落在进度条命中带内
        assertEquals(-1.0, overlay.stepProgressBar(true, true, true, 0.35));
        assertFalse(overlay.isBarDragging());
        assertEquals(-1.0, overlay.stepProgressBar(true, true, true, 0.36));
        assertFalse(overlay.isBarDragging());

        // 松开完成点击：不得触发 seek
        assertEquals(-1.0, overlay.stepProgressBar(false, true, true, 0.36));
        assertFalse(overlay.isBarDragging());
    }

    @Test
    @DisplayName("松开后在进度条上新按下去拖动并松手会正常提交 seek")
    void freshPressAndReleaseOnBarCommitsSeek() {
        MpPartyOverlay overlay = new MpPartyOverlay();

        // 先放过上层带入的按压
        assertEquals(-1.0, overlay.stepProgressBar(true, true, true, 0.2));
        assertEquals(-1.0, overlay.stepProgressBar(false, true, true, 0.2));

        // 新的按下沿命中进度条 -> 开始拖动 -> 拖动到 0.64 -> 松手提交
        assertEquals(-1.0, overlay.stepProgressBar(true, true, true, 0.40));
        assertTrue(overlay.isBarDragging());
        assertEquals(-1.0, overlay.stepProgressBar(true, false, true, 0.64));
        assertTrue(overlay.isBarDragging());
        assertEquals(0.64, overlay.stepProgressBar(false, false, true, 0.64), 1e-9);
        assertFalse(overlay.isBarDragging());
    }

    @Test
    @DisplayName("在进度条外按下再拖进命中带不会误触发进度拖动")
    void draggingIntoBarFromOutsideDoesNotStartSeek() {
        MpPartyOverlay overlay = new MpPartyOverlay();

        assertEquals(-1.0, overlay.stepProgressBar(false, false, true, 0.1));
        assertEquals(-1.0, overlay.stepProgressBar(true, false, true, 0.1));
        assertFalse(overlay.isBarDragging());

        // 按着左键滑进进度条再松手，不应误起拖
        assertEquals(-1.0, overlay.stepProgressBar(true, true, true, 0.5));
        assertFalse(overlay.isBarDragging());
        assertEquals(-1.0, overlay.stepProgressBar(false, true, true, 0.5));
        assertFalse(overlay.isBarDragging());
    }

    @Test
    @DisplayName("重置拖动状态（切回房间页签/重建总览）后必须先松开左键才允许起拖")
    void resetRequiresFreshReleaseBeforeDragging() {
        MpPartyOverlay overlay = new MpPartyOverlay();

        assertEquals(-1.0, overlay.stepProgressBar(false, true, true, 0.2));
        overlay.resetProgressBarDrag();

        // 切回房间页签当帧左键仍按着：不许起拖
        assertEquals(-1.0, overlay.stepProgressBar(true, true, true, 0.7));
        assertFalse(overlay.isBarDragging());
        assertEquals(-1.0, overlay.stepProgressBar(false, true, true, 0.7));
        assertFalse(overlay.isBarDragging());
    }

    @Test
    @DisplayName("不可控或关闭中会中止拖动，恢复可控时残留按压不会重新起拖")
    void losingControlCancelsDragAndIgnoresHeldPressOnRecovery() {
        MpPartyOverlay overlay = new MpPartyOverlay();

        assertEquals(-1.0, overlay.stepProgressBar(false, true, true, 0.2));
        assertEquals(-1.0, overlay.stepProgressBar(true, true, true, 0.3));
        assertTrue(overlay.isBarDragging());

        // 失去控制权/关闭面板 -> 取消拖动
        assertEquals(-1.0, overlay.stepProgressBar(true, true, false, 0.4));
        assertFalse(overlay.isBarDragging());

        // 保持左键不松恢复控制权 -> 不应重新进入拖动
        assertEquals(-1.0, overlay.stepProgressBar(true, true, true, 0.5));
        assertFalse(overlay.isBarDragging());
        assertEquals(-1.0, overlay.stepProgressBar(false, true, true, 0.5));
    }

    @Test
    @DisplayName("房间进度条与底栏进度条均已接入上升沿闸门")
    void progressBarsWirePressEdgeGuards() throws IOException {
        String partySource = read(PARTY_OVERLAY);
        assertTrue(partySource.contains("stepProgressBar(Mouse.isButtonDown(0)"),
                "MpPartyOverlay.buildProgressBar 必须走 stepProgressBar 上升沿判定");
        assertTrue(partySource.contains("if (!inRoom || tab != Tab.ROOM) {\n                resetProgressBarDrag();"),
                "离房或离开房间页签时必须复位进度条按压态");

        String controlsSource = read(
                ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "core", "screens", "ncm", "panels", "ControlsBar.java")));
        assertTrue(controlsSource.contains("boolean pressEdge = leftDown && !this.prevLeftDown;"),
                "ControlsBar.ProgressStrip 必须按上升沿判定起拖");
        assertTrue(controlsSource.contains("if (!this.pressed && pressEdge && hovered && seekable)"),
                "ControlsBar.ProgressStrip 起拖前必须检查 pressEdge");
    }
}
