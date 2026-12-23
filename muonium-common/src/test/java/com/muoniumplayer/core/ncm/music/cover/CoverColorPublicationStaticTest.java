package com.muoniumplayer.core.ncm.music.cover;

import com.muoniumplayer.testsupport.AutomixSources;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「这一首开始播」必须发布封面色板：五条起播路径全部经
 * {@code CoverColors#publishCoverColors(Music)}，一处漏发 = 整首沿用上一首的取色。
 *
 * <p>钉住 2.7.1 的那个缺陷：普通起播有发布、无缝交接（主动切歌/点歌走的那条）没有，
 * 而下一首的封面多半已被 {@code preloadNextCover} 提过（纹理在、色板也在），
 * {@code loadMusicCover} 于是整条跳过，歌词渐变与频谱就停在上一首的颜色上，直到
 * 自动切下一首被普通起播纠正。</p>
 */
class CoverColorPublicationStaticTest {

    @Test
    void everyNowPlayingTransitionPublishesThePalette() throws IOException {
        String cloud = read(AutomixSources.music("CloudMusic.java"));

        String publish = read(AutomixSources.music("cover/CoverColors.java"));
        assertEquals(1, occurrences(publish, "void publishCoverColors(Music song)"));
        assertTrue(cloud.contains("import static com.muoniumplayer.core.ncm.music.cover.CoverColors.publishCoverColors;"));
        assertTrue(cloud.contains("publishCoverColors(queue.get(index))"), "恢复上次播放也要发布");
        assertTrue(publish.contains("if (song != CloudMusic.currentlyPlaying) return;"));
        assertTrue(publish.contains("CoverThemePalette.set(themePalette)"),
                "有主题色板就要发布主题");
        assertTrue(publish.contains("CoverGradientColors.set(gradient)"),
                "有代表色就要发布歌词渐变端点");
        assertTrue(publish.contains("CoverGradientColors.clear()"),
                "没有代表色时必须清空快照：空色板发布不了，留着就是上一首的颜色");

        // 五条「正在播放」迁移，外加镜像清场。
        assertTrue(region(cloud, "private boolean prepareAndPlaySong(Music song)",
                        "private boolean tryApplePreviewFallback")
                        .contains("publishCoverColors(song)"),
                "普通起播必须发布：预加载过的歌切过去这一刻才换色");
        assertTrue(region(cloud, "private boolean performAutomixHandover(AudioPlayer outgoing, ArmedTrack track,",
                        "loadMusicCover(track.song)")
                        .contains("publishCoverColors(track.song)"),
                "无缝交接是独立起播路径，不经过普通起播：主动切歌/点歌走的就是这里");
        assertTrue(region(cloud, "private boolean adoptCrossSourceReplacement",
                        "loadMusicCover(replacement.music)")
                        .contains("publishCoverColors(replacement.music)"),
                "自动换源的替身上台同样是「这一首开始播」");
        assertTrue(region(cloud, "public static void adoptExternalMirrorTrack(Music music)",
                        "loadLyric(music, session)")
                        .contains("publishCoverColors(music)"),
                "外部镜像接管后不能继续显示内部播放那首的取色");
        assertTrue(region(cloud, "public static void adoptLiveStreamNowPlaying",
                        "installQueue(new ArrayList<>(), 0)")
                        .contains("publishCoverColors(standIn)"),
                "直播接管没有可取色的封面，渐变必须回到底色");
        assertTrue(region(cloud, "public static void clearExternalMirrorState()",
                        "currentSession = null;")
                        .contains("publishCoverColors(null)"),
                "让出播放态要连快照一起收尾");
    }

    @Test
    void paletteWritesLiveOnlyInTheSinglePublicationPoint() throws IOException {
        String colors = read(AutomixSources.music("cover/CoverColors.java"));
        String external = read(AutomixSources.music("ExternalArtwork.java"));
        String publishers = colors + external + read(AutomixSources.music("CloudMusic.java"))
                + read(AutomixSources.music("cover/MusicCoverService.java"));
        assertEquals(1, occurrences(publishers, "CoverThemePalette.set("),
                "主题色板只允许发布口写：散在各起播点就会漏");
        assertEquals(1, occurrences(publishers, "CoverGradientColors.set("),
                "歌词渐变端点同理");
        assertEquals(1, occurrences(publishers, "CoverGradientColors.clear()"),
                "清空也是发布口的一部分");

        String cover = read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "ncm", "music", "cover", "MusicCoverService.java")));
        assertTrue(region(cover, "private static void loadCoverTextures(",
                        "Textures.loadTexture(musicCover, coverImage);")
                        .contains("colors.applyTo(music)"),
                "内部取色必须经过共用发布口");
        assertTrue(external.contains("colors.applyTo(target)"), "外部播放器必须经过共用发布口");
        assertTrue(region(colors, "public void applyTo(", "public static synchronized void publishCoverColors(")
                .contains("publishCoverColors(music)"));
    }

    @Test
    void coverRequestsCannotInstallThePlayingTextureWithoutAPalette() throws IOException {
        String cover = read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "ncm", "music", "cover", "MusicCoverService.java")));
        assertTrue(region(cover, "static void loadMusicCover(Music music, boolean forceReload)",
                        "if (shouldLoadCover(textureManager, musicCoverSmall, forceReload))")
                        .contains("needsPaletteExtraction(music)"),
                "纹理已在、色板不在时必须补一次提取：旁路装图不会取色，只判纹理会整首没有封面色");
        assertTrue(cover.contains("return PALETTE_REFRESH_ATTEMPTS.add(music.getStableKey())"),
                "补提取要记账，否则一首没有封面的歌会被反复重下");

        String home = read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "screens", "ncm", "panels", "HomeSections.java")));
        String request = tail(home, "static void requestCover(Music music, boolean large)");
        assertTrue(request.contains("CloudMusic.loadMusicCover(music)"),
                "大图就是正在播放那张纹理，必须交给封面服务把纹理与色板一起落地");
        assertEquals(1, occurrences(request, "Textures.downloadTextureAndLoadAsync(url, location)"),
                "只有小图（缩略图键位）可以直连下载");
    }

    // ════════════════════════ 共用工具 ════════════════════════

    private static String read(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static String region(String source, String from, String to) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, "找不到起点：" + from);
        int end = source.indexOf(to, start);
        assertTrue(end > start, "找不到终点：" + to + "（起点之后）");
        return source.substring(start, end);
    }

    /** 从终点标记到文件末尾（用于文件里最后一个方法）。 */
    private static String tail(String source, String from) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, "找不到起点：" + from);
        return source.substring(start);
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        int at = source.indexOf(needle);
        while (at >= 0) {
            count++;
            at = source.indexOf(needle, at + needle.length());
        }
        return count;
    }
}
