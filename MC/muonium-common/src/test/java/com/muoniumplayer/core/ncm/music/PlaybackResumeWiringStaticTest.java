package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 播放记忆的接线断言：源码级钉住「谁在什么时机调了谁」。
 *
 * <p>这一功能最怕的就是接线悄悄断掉：捕获点少一个，快照就停在旧位置；
 * restore 挂错位置（在 onStop 之前），恢复结果会被登录链路整个清掉——
 * 编译器对这两类错误都无感，只有源码断言能钉。断言粒度刻意保守：
 * 只钉「存在 + 相对顺序」，不钉行号与措辞。</p>
 */
class PlaybackResumeWiringStaticTest {
    @Test
    void clientSeesAlignedLyricsOnlyAfterOffsetAndPlaybackPositionAreRestored() throws IOException {
        String cloud = shared("com.muoniumplayer.core.ncm.music", "CloudMusic.java");
        int install = cloud.indexOf("long revision = installLyrics(rawLyricData, current, parsedLyrics)");
        int offset = cloud.indexOf("restoreLyricOffsetFor(current)", install);
        int position = cloud.indexOf("updateCurrentLyric(p.getCurrentTimeMillis())", offset);
        int notify = cloud.indexOf("notifyLyrics(current, revision)", install);
        assertTrue(install >= 0 && offset > install && position > offset && notify > position);
        assertTrue(cloud.contains("lyricsRevision == revision && currentlyPlaying == music"));
        assertFalse(cloud.contains("NCMScreen.getInstance()"));
        assertFalse(cloud.contains("MusicLyricsPanel.updateLyricPositionsImmediate"));
    }


    private static String shared(String packageName, String fileName) throws IOException {
        String[] parts = packageName.split("\\.");
        String[] relative = new String[parts.length + 1];
        System.arraycopy(parts, 0, relative, 0, parts.length);
        relative[parts.length] = fileName;
        Path path = ProjectPaths.sourceFile(Paths.get("", relative));
        assertTrue(Files.exists(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
    }

    @Test
    @DisplayName("本地账号准备和播放恢复均早于远端资料加载")
    void restoreHookComesAfterLoginCleanup() throws Exception {
        String cloud = shared("com.muoniumplayer.core.ncm.music", "CloudMusic.java");
        int warm = cloud.indexOf("KuGouMusicService.warmLikedSongsAsync();");
        int restore = cloud.indexOf("restoreLastSession();");
        assertTrue(warm >= 0, "找不到 warmLikedSongsAsync 锚点（initNCM 重构过？同步本测试）");
        assertTrue(restore > warm);
        assertTrue(cloud.contains("NeteaseAccountSession.loadNCM(cookie, CloudMusic::restoreLocalPlayback)"));
        String session = shared("com.muoniumplayer.core.ncm.netease", "NeteaseAccountSession.java");
        int callback = session.indexOf("localReady.run();");
        int cleanup = session.indexOf("clearAccount();");
        assertTrue(cleanup >= 0 && callback > cleanup && callback < session.indexOf("NeteaseAccountRepository.getUserProfile()"));
    }

    @Test
    @DisplayName("六处捕获点全部接线：切歌、推进、暂停/恢复、seek 去抖、心跳、关闭钩子")
    void capturePointsWired() throws Exception {
        String cloud = shared("com.muoniumplayer.core.ncm.music", "CloudMusic.java");
        assertTrue(cloud.contains("PlaybackResumeStore.noteTrackEvent("),
                "终态事件（切歌/暂停/关闭钩子）要经 noteTrackEvent 落盘");
        String controls = shared("com.muoniumplayer.core.ncm.music", "PlaybackControls.java");
        int seek = cloud.indexOf("static void noteSeekForResume()");
        int heartbeat = cloud.indexOf("private static void noteHeartbeatForResume()", seek);
        assertTrue(controls.contains("CloudMusic.noteSeekForResume();") && seek >= 0 && heartbeat > seek);
        String save = cloud.substring(seek, heartbeat);
        assertTrue(save.contains("PlaybackResumeStore.requestSave(")
                && save.contains("PlaybackResumeStore.MIN_INTERVAL_MILLIS"), "seek 要有去抖落盘入口");
        assertTrue(controls.contains("CloudMusic.notePlaybackEvent();"), "暂停与恢复也要捕获位置");
        assertTrue(cloud.contains("CloudMusic.noteHeartbeatForResume();")
                        && cloud.contains("noteHeartbeatForResume()"),
                "播放线程 tick 里要有 15s 心跳");
        int shutdown = cloud.indexOf("addShutdownHook");
        int saveInHook = cloud.indexOf("currentPlaybackPositionMillis()", shutdown);
        assertTrue(shutdown >= 0 && saveInHook > shutdown,
                "关闭钩子里要在收尾播放器之前补最后一次位置快照");
        assertTrue(cloud.contains("PlaybackResumeStore.requestClear();"),
                "stopPlaybackAndClear 必须联动清快照——不复活用户亲手清掉的队列");
    }

    @Test
    @DisplayName("续播偏移绑定曲目与意图，一次性转交；起播前再次校验身份")
    void resumeOffsetConsumedExactlyOnce() throws Exception {
        String cloud = shared("com.muoniumplayer.core.ncm.music", "CloudMusic.java");
        int restoreWrite = cloud.indexOf("pendingResume.set(resume);");
        int transfer = cloud.indexOf("PlayThread next = new PlayThread(songs, startIdx, Math.max(0L, resumeOffset));");
        int consume = cloud.indexOf("activePlayer.playFrom(target);");
        assertTrue(restoreWrite >= 0, "restore 必须写入带曲目身份的续播位置");
        assertTrue(transfer > restoreWrite, "startNewPlayThread 必须把偏移一次性转交给 PlayThread");
        int install = cloud.indexOf("installQueue(songs, startIdx);", transfer);
        int publish = cloud.indexOf("playThread = next;", install);
        int launch = cloud.indexOf("next.start();", publish);
        assertTrue(install > transfer && publish > install && launch > publish && launch < consume);
        assertTrue(consume > transfer, "startPlayback 必须用 playFrom 消费偏移（automix 同款路径）");
        assertTrue(cloud.contains("startPlaybackList(songs, startIdx, false);"), "普通点歌不能隐式续播");
        assertTrue(cloud.contains("startPlaybackList(playList, curIdx, true);"), "恢复态播放按钮才请求续播");
        assertTrue(cloud.contains("takeResumeOffset(safeSongList.get(startIdx), resumeLastSession)"),
                "必须在最终选曲确定后校验偏移归属");
        assertTrue(cloud.contains("pendingResume.getAndSet(null)"), "转交必须是原子的一次性消费");
        assertTrue(cloud.contains("song.getStableKey().equals(startTrackKey)"), "相同槽位的换源替身不能继承偏移");
        assertTrue(cloud.contains("discardResumeOffset();"), "prev/next/重启选歌要作废续播偏移");
        assertTrue(cloud.contains("Math.min((float) offset"), "起播偏移必须 clamp 到曲长");
    }

    @Test
    void restoredProgressIsDisplayableWithoutMakingTheAudioClockSeekable() throws Exception {
        String controls = shared("com.muoniumplayer.core.screens.ncm.panels", "ControlsBar.java");
        // 进度条只有「能不能拖」问音频时钟；画出来的比例与时间标签都直接读进度/时长快照。
        int start = controls.indexOf("double position = total > 0f ? playback.positionMs() / total : 0.0;");
        int end = controls.indexOf("SPlayerStyle.fill(x, lineY - track * .5, width, track, 0,", start);
        assertTrue(start >= 0 && end > start);
        String display = controls.substring(start, end);
        assertFalse(display.contains("hasPlaybackClock()") || display.contains("seekable"),
                "恢复态的进度不能被音频时钟闸清零");
        assertTrue(display.contains("playback.positionMs()"));
        assertTrue(display.contains("double fraction = this.pressed ? this.dragFraction : Math.max(0.0, Math.min(1.0, position))"),
                "只有拖动中可以用指针位置覆盖恢复态快照");
        assertTrue(controls.contains("boolean seekable = playback.seekable();"));
        assertTrue(controls.contains("playback = PlaybackBarFrame.sample(presentation);"));
        String frame = shared("com.muoniumplayer.core.screens.ncm.panels", "PlaybackBarFrame.java");
        assertTrue(frame.contains("CloudMusic.getSnapshot(), CloudMusic.hasPlaybackClock()"));
        assertTrue(frame.contains("!live && running && clock.music != null && clock.durationMs > 0"));
        int timeStart = controls.indexOf("private final class TimeChip");
        int timeEnd = controls.indexOf("double preferredWidth()", timeStart);
        assertTrue(timeStart >= 0 && timeEnd > timeStart);
        String time = controls.substring(timeStart, timeEnd);
        assertFalse(time.contains("hasPlaybackClock()"), "恢复态的时间标不能被音频时钟闸清零");
        assertTrue(time.contains("playback.positionMs()"));
        assertTrue(time.contains("playback.durationMs()"));
        String lyrics = shared("com.muoniumplayer.core.screens.ncm", "MusicLyricsPanel.java");
        assertTrue(lyrics.contains("double perc = presentation.preparing || totalTimeMillis <= 0.0 ? 0"),
                "歌词页恢复态也要显示冻结进度");
        assertTrue(lyrics.contains("if (clockReady && hoveringProgressBar && lmbDown && lmbPressEdge)"),
                "展示记忆不能绕过拖动 seek 的音频时钟守卫");
    }

    @Test
    @DisplayName("restore 不起播、不解析音频 URL，快照只读不写")
    void restoreIsSideEffectFree() throws Exception {
        String cloud = shared("com.muoniumplayer.core.ncm.music", "CloudMusic.java");
        int start = cloud.indexOf("private static void restoreLastSession()");
        int end = cloud.indexOf("private static String getCookieFromFileOrOptions()", start);
        if (end < 0) end = Math.min(cloud.length(), start + 5000);
        String body = start >= 0 ? cloud.substring(start, end) : "";
        assertTrue(start >= 0, "找不到 restoreLastSession 方法");
        assertFalse(body.contains("startNewPlayThread") || body.contains("startPlaybackList"),
                "恢复绝不起播——那是「自动续播出声」的边界，v1 明确不做");
        assertFalse(body.contains("getPlayUrl()"), "恢复绝不解析 URL——直链每次播放现取，快照里也不存");
    }

    @Test
    @DisplayName("定位接线：PlaylistPanel 按行高亮同一条判据找行，自动滚有只一次闸")
    void locateWired() throws Exception {
        String panel = shared("com.muoniumplayer.core.screens.ncm.panels", "PlaylistPanel.java");
        assertTrue(panel.contains("CloudMusic.playbackPresentation()"),
                "定位必须用 playbackPresentation 的展示键——与行高亮同一条判据，跨源替身才不脱队");
        assertTrue(panel.contains("scrollToOffsetImmediately("),
                "定位滚动走 ScrollPanel 现成的立即定位（NcmSheet 同款）");
        assertTrue(panel.contains("autoScrolledToPlaying"),
                "打开时自动滚必须有「只一次」闸，不能每帧都拽用户的滚动位置");
        assertTrue(panel.contains("currentPlaylistContext"),
                "自动滚只在「打开的就是当前队列来源那张单」时触发");
    }

    @Test
    @DisplayName("store 自身防御：save 里有 FM/房间两道闸，全 catch")
    void storeDefenses() throws Exception {
        String store = shared("com.muoniumplayer.core.ncm.music", "PlaybackResumeStore.java");
        int save = store.indexOf("private static void save(");
        assertTrue(save >= 0);
        String saveBody = store.substring(save, Math.min(store.length(), save + 3000));
        assertTrue(saveBody.contains("personalFmActive()") && saveBody.contains("MpPartyClient.inRoom()"),
                "save 内部必须自带 FM 与一起听房间两道拒写闸——不能依赖调用点记得判");
        assertTrue(saveBody.contains("catch (Throwable"), "save 必须 catch Throwable，写失败不上抛");
        assertTrue(store.contains("UserStorage.clearResume(ConfigPaths.PLAYBACK_RESUME.toPath())"));
        String storage = shared("com.muoniumplayer.core.settings", "UserStorage.java");
        String clear = storage.substring(storage.indexOf("void clearResume("), storage.indexOf("static void write("));
        assertTrue(clear.contains("locked(path") && clear.contains("known.equals")
                && clear.lastIndexOf("Files.deleteIfExists(path)") > clear.indexOf("known.equals"),
                "共享播放记录只能在持锁且仍是已读版本时删除");
    }
}
