package com.muoniumplayer.core.settings;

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
 * 配置与运行时数据的落盘位置不变量。
 *
 * <p>这里只读源码，不加载 {@link ConfigPaths}：它的静态迁移逻辑会真的移动工作目录里的
 * 旧文件，单元测试不能产生这种副作用。</p>
 */
class ConfigPathLayoutStaticTest {

    private static final Path SHARED_JAVA = ProjectPaths.sharedJava();

    @Test
    @DisplayName("共享偏好、凭据、实例运行资产分别归属专用目录")
    void modFilesUseUnifiedConfigDirectory() throws IOException {
        String source = read(shared("ConfigPaths.java"));

        assertTrue(source.contains("CONFIG_DIRECTORY = new File(\"config\", \"muonium\")"),
                "必须有一个唯一的 config/muonium 根目录");
        assertTrue(source.contains("HUD = UserStorage.file(\"config\", \"hud.json\")"),
                "HUD 配置必须由共享目录管理：hud.json");
        assertTrue(source.contains("PLAYER = UserStorage.file(\"config\", \"player.json\")"),
                "播放器配置必须由共享目录管理：player.json");
        assertTrue(source.contains("THEME = UserStorage.file(\"config\", \"theme.json\")"),
                "主题配置必须由共享目录管理：theme.json");
        assertTrue(source.contains("NETEASE_COOKIE = new File(AUTH_ROOT, \"netease_cookie.txt\")"),
                "旧版网易云 Cookie 兜底必须进入 MuoniumPlayer/auth 凭据目录（issue #11：不能被整合包打包）");
        assertTrue(source.contains("MUSIC_CACHE = new File(CACHE_DIR, \"music\")"),
                "音频缓存必须在 mod 私有 cache 目录下，不能留在游戏根目录");
        assertTrue(source.contains("SKIJA_NATIVE_ROOT = UserStorage.runtime(\"skija\", new File(CONFIG_DIRECTORY, \"native/skija\")"),
                "Skija 原生库兜底解压目录不能留在游戏根目录");
    }

    @Test
    @DisplayName("账号与媒体缓存分离，保留安卓及实例目录兼容")
    void dataRootSplitMatchesIssueEleven() throws IOException {
        String source = read(shared("ConfigPaths.java"));

        assertTrue(source.contains("DATA_ROOT = new File(\"MuoniumPlayer\")"),
                "必须有游戏根 MuoniumPlayer/ 数据根（issue #11）");
        assertTrue(source.contains("LOCAL_AUTH_ROOT = new File(DATA_ROOT, \"auth\")")
                        && source.contains("OLD_AUTH = AccountStorage.directory(LOCAL_AUTH_ROOT)")
                        && source.contains("AUTH_ROOT = AccountStorage.vault(OLD_AUTH)"),
                "系统账号和实例回退必须与配置目录隔离");
        assertTrue(source.contains("CACHE_DIR = CACHE_ROOT"),
                "CACHE_DIR 必须指向 MuoniumPlayer/cache：1.7GB 级音频缓存不能进导出包");
        // 运行资产刻意留在 config：整合包作者自取舍，带了用户装机即用省下载
        assertTrue(source.contains("BIN_DIR = new File(CONFIG_DIRECTORY, \"bin\")"),
                "伴生工具运行资产留在 config（整合包作者自取舍）");
        assertTrue(source.contains("SKIJA_NATIVE_ROOT = UserStorage.runtime(\"skija\", new File(CONFIG_DIRECTORY, \"native/skija\")"),
                "Skija 原生库留在 config（同上）");
        // 迁移代码存在且参数化可测
        assertTrue(source.contains("static void migrateDataOut("),
                "issue #11 迁移必须抽成可测方法");
        assertTrue(source.contains("migrateDataOut(CONFIG_DIRECTORY, DEFAULT_CACHE, AUTH_ROOT, AUTH_MIGRATION_TARGET)"),
                "静态块必须真的调用迁移");
    }

    @Test
    @DisplayName("旧版根目录文件首次启动时迁移且不覆盖新文件")
    void legacyRootArtifactsAreMigrated() throws IOException {
        String source = read(shared("ConfigPaths.java"));

        assertTrue(source.contains("migrate(new File(\"muoniumplayer_hud.json\"), HUD)"));
        assertTrue(source.contains("migrate(new File(\"muoniumplayer_config.json\"), PLAYER)"));
        assertTrue(source.contains("migrate(new File(\"muoniumplayer_theme.json\"), THEME)"));
        assertTrue(source.contains("AccountStorage.importOnce(target, old, entry.getKey().toPath(), Path.of(\"NCMCookie.txt\"))"));
        assertTrue(source.contains("migrateDirectory(new File(\"MusicCache\"), MUSIC_CACHE)"));
        assertTrue(source.contains("target.exists()"),
                "已有新文件必须胜出，不能被旧备份覆盖");
    }

    @Test
    @DisplayName("调用方不直接拼游戏根目录路径")
    void callersUseCentralRegistry() throws IOException {
        String cloud = stripComments(read(cloudSource()) + read(cloudSource().resolveSibling("PlaybackDeckFactory.java"))
                + read(cloudSource().getParent().resolveSibling("netease").resolve("NeteaseAccountSession.java")));
        assertTrue(cloud.contains("ConfigPaths.NETEASE_COOKIE"));
        assertTrue(cloud.contains("MusicAudioCache.directory()"));
        assertFalse(cloud.contains("new File(\"NCMCookie.txt\")"));
        assertFalse(cloud.contains("new File(\"MusicCache\")"));

        String cache = stripComments(read(cacheSource()));
        assertTrue(cache.contains("ConfigPaths.MUSIC_CACHE"));
        assertFalse(cache.contains("new File(\"MusicCache\")"));

        String ffmpegNative = stripComments(read(ffmpegNativeSource()));
        assertTrue(ffmpegNative.contains("ConfigPaths.FFMPEG_NATIVE_ROOT"));

        String skija = stripComments(read(skijaSource()));
        assertTrue(skija.contains("ConfigPaths.SKIJA_NATIVE_ROOT"));

        String jsonStorage = read(shared("JsonConfigStorage.java"));
        assertTrue(jsonStorage.contains("Files.createDirectories(parent.toPath())"),
                "写嵌套配置文件前必须创建父目录");
    }

    private static Path shared(String fileName) {
        return ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "settings", fileName));
    }

    private static Path cloudSource() {
        return ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "ncm", "music", "CloudMusic.java"));
    }

    private static Path cacheSource() {
        return ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "ncm", "music", "MusicAudioCache.java"));
    }

    private static Path ffmpegNativeSource() {
        return ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "ffmpeg", "bridge", "FfmpegNativeAssetsImpl.java"));
    }
    private static Path skijaSource() {
        return ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "render", "skija", "SkijaNatives.java"));
    }

    private static String read(Path path) throws IOException {
        assertTrue(Files.exists(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }
}
