package com.muoniumplayer.core.utils.network;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.muoniumplayer.testsupport.ProjectPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link HttpDownloadRace} 的结构不变量。竞速本身要联网，静态测试只钉源码层
 * 「改不得」的规则；行为层由真联网冒烟验证（见 docs/实现约定-渲染原生库自动下载.md）。
 */
class HttpDownloadRaceStaticTest {

    private static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    private static String raceSource() throws Exception {
        Path path = ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "core",
                "utils", "network", "HttpDownloadRace.java"));
        assertTrue(Files.exists(path), "文件不存在: " + path.toAbsolutePath());
        return stripComments(new String(Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8)
                .replace("\r\n", "\n"));
    }

    @Test
    void transfersAreSerialAndCancelable() throws Exception {
        String race = raceSource();
        assertFalse(race.contains("new Thread("));
        assertTrue(race.contains("for (String url : unique)"));
        assertTrue(race.contains("Thread.currentThread().isInterrupted()"));
        assertTrue(race.contains("Thread.currentThread().interrupt()"));
    }

    @Test
    @DisplayName("校验规则与旧 download() 同一套：超时、2xx、Content-Length、越界、sha256")
    void validationRulesPinned() throws Exception {
        String race = raceSource();
        assertEquals(HttpDownloadRace.CONNECT_TIMEOUT_MILLIS, 20_000, "连接超时 20 秒");
        assertEquals(HttpDownloadRace.READ_TIMEOUT_MILLIS, 60_000, "读空闲超时 60 秒");
        assertEquals(HttpDownloadRace.PART_SUFFIX, ".race", "临时文件后缀");
        assertTrue(race.contains("HTTP \" + code"), "非 2xx 必须拒收");
        assertTrue(race.contains("Content-Length 不符"), "Content-Length 与钉死值不符必须拒收");
        assertTrue(race.contains("下超了"), "下载中越界必须立刻抛");
        assertTrue(race.contains("digest.update(buffer, 0, read)"),
                "sha256 必须在接收时就地计算，不是收完再读一遍文件");
        assertTrue(race.contains("sha256 不符"), "收完必须做 sha256 终验");
        assertTrue(race.contains("ATOMIC_MOVE"), "冠军落点必须原子改名，不能出现半份正式文件");
    }

    @Test
    @DisplayName("进度只报全局领先路：leaderBytes 只增不减，落后路不推回调")
    void progressIsMonotonicFromLeader() throws Exception {
        String race = raceSource();
        assertTrue(race.contains("AtomicLong leaderBytes"), "全局领先字节数必须是共享原子量");
        assertTrue(race.contains("done > current") && race.contains("compareAndSet"),
                "进度刷新必须走 CAS：只有超过全局最大值才生效");
        // 回调在 CAS 成功分支里，天然只有领先路能到达。
        int casIndex = race.indexOf("compareAndSet(current, done)");
        int acceptIndex = race.indexOf("onProgress.accept", casIndex);
        assertTrue(casIndex >= 0 && acceptIndex > casIndex && acceptIndex - casIndex < 200,
                "onProgress 必须只在 CAS 成功（本路领先）分支里调用");
    }

    @Test
    void mirrorsShareOnlyOnePartial() throws Exception {
        String race = raceSource();
        assertTrue(race.contains("File part = partFile(target, 0)"));
        assertTrue(race.contains("downloadOne(url, part, bytes, sha, leader, progress)"));
        assertTrue(race.contains("Files.move(part.toPath(), target.toPath()"));
    }

    @Test
    @DisplayName("断点续传：重定向携带 Range，206 与 Content-Range 校验；200/416 不拼接异版本")
    void resumeSemanticsPinned() throws Exception {
        String race = raceSource();
        assertTrue(race.contains("\"Range\", \"bytes=\" + rangeFrom + \"-\""),
                "续传必须挂 Range 头（bytes=<已收>-）");
        assertTrue(race.contains("already > 0L && code != 206") && race.contains("续传未生效"),
                "续传必须核对服务端回 206");
        assertTrue(race.contains("validateContentRange(connection.getHeaderField(\"Content-Range\"), already, expectedBytes)"),
                "续传必须核对响应起点和完整对象总大小");
        assertTrue(race.contains("HTTP 200") || race.contains("already > 0L && code == 200"),
                "Range 被忽略并返回全量响应时必须清残片重下");
        assertTrue(race.contains("already > 0L && code == 416"),
                "416 时要先校验本地完整文件，不能盲目失败或追加");
        assertTrue(race.contains("resumeBytes(part, expectedBytes)"),
                "开跑前必须检查残片长度");
        assertTrue(race.contains("new FileOutputStream(part, already > 0L)"),
                "续传必须以追加模式写残片");
        assertTrue(race.contains("updateDigestFromFile(digest, part)"),
                "整包 SHA-256 必须覆盖已收前缀");
        assertTrue(race.contains("openFollowing(new URL(url, location), depth + 1, rangeFrom)"),
                "重定向后 Range 起点必须不变");
    }

    @Test
    void boundedBackoffPreservesDownloadOnNetworkLoss() throws Exception {
        String race = raceSource();
        assertTrue(race.contains("retry >= 2"));
        assertTrue(race.contains("retryDelayMillis(retry++)"));
        assertFalse(race.contains("fetchRound("));
        assertTrue(race.contains("PROP_ENABLED = \"muonium.downloadRace\""));
    }
}
