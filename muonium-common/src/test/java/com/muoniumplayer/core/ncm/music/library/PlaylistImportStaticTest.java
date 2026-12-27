package com.muoniumplayer.core.ncm.music.library;

import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全渠道「导入歌单」的离线回归测试：自动识别平台、只存引用的持久化、侧栏分区与导入面板接线。
 *
 * <p>钉住的三条不变量：<b>识别</b>——各平台分享文案必须落到唯一正确的渠道，裸数字 ID 的长度
 * 启发式不许漂（网易云 8-9 位 / 汽水 10-12 位 / QQ 13+ 位这三档区间重叠，是整套自动识别里
 * 唯一没有域名可依据的环节）；<b>存储</b>——引用往返后仍带平台与原 ID，且键必须含平台名，
 * 否则不同平台的同号歌单会互相覆盖；<b>接线</b>——侧栏「导入歌单」在「我的账号歌单」之上、
 * 全渠道都有「＋」入口，且整条导入链不读写任何账号凭据。</p>
 *
 * <p>不启动 Minecraft、不联网、不写真实配置文件。</p>
 */
class PlaylistImportStaticTest {

    private static String read(Path dir, String fileName) throws IOException {
        return new String(Files.readAllBytes(dir.resolve(fileName)), StandardCharsets.UTF_8);
    }

    private static Path musicDir() {
        return ProjectPaths.sharedJava().resolve(Path.of("com", "muoniumplayer", "core", "ncm", "music", "library"));
    }

    // ──────────────────────────── 平台识别（纯逻辑） ────────────────────────────

    @Test
    @DisplayName("五个渠道的分享文案各自识别到唯一平台")
    void detectsEveryWiredPlatform() {
        assertEquals(MusicPlatform.NETEASE,
                PlaylistImportService.detect("看看这个歌单 https://music.163.com/playlist?id=88776655&csrc= 复制打开")
                        .platform);
        assertEquals(MusicPlatform.QQ,
                PlaylistImportService.detect("https://y.qq.com/n/ryqq/playlist/detail?id=7048155802")
                        .platform);
        assertEquals(MusicPlatform.KUGOU,
                PlaylistImportService.detect("https://www.kugou.com/yy/special/single/546903.html")
                        .platform);
        assertEquals(MusicPlatform.BILIBILI,
                PlaylistImportService.detect("【歌单合集】https://www.bilibili.com/video/BV1xx411c7mD/?p=1")
                        .platform);
        assertEquals(MusicPlatform.QISHUI,
                PlaylistImportService.detect("https://music.douyin.com/qishui/playlist/7398123456789012345")
                        .platform);
    }

    @Test
    @DisplayName("酷狗扩展分享形态识别：collection、移动端 songlist 和短链")
    void detectsExtendedKugouShareShapes() {
        assertEquals(MusicPlatform.KUGOU,
                PlaylistImportService.detect(
                        "https://www.kugou.com/yy/special/single/546903.html?global_collection_id=collection_3_1_2_0")
                        .platform);
        assertEquals(MusicPlatform.KUGOU,
                PlaylistImportService.detect("https://m.kugou.com/songlist/gcid_zyIxYzJm/").platform);
        assertEquals(MusicPlatform.KUGOU,
                PlaylistImportService.detect("https://t1.kugou.com/short-share-code").platform);
    }

    @Test
    @DisplayName("YouTube 明确拒绝，而不是误判成别的平台")
    void youtubeIsRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> PlaylistImportService.detect("https://music.youtube.com/playlist?list=RDMMabc"));
        assertTrue(error.getMessage().contains("YouTube"), "拒因要写清是 YouTube 不支持：" + error.getMessage());
    }

    @Test
    @DisplayName("认不出的链接与空文本给出可操作提示")
    void rejectsUnidentifiableInput() {
        assertThrows(IllegalArgumentException.class, () -> PlaylistImportService.detect(""));
        assertThrows(IllegalArgumentException.class,
                () -> PlaylistImportService.detect("https://example.com/playlist?id=7048155802"));
    }

    @Test
    @DisplayName("裸数字按长度分档：网易云 8-9 位、汽水 10-12 位、QQ 13 位以上")
    void bareDigitsAreBucketedByLength() {
        assertEquals(MusicPlatform.NETEASE, PlaylistImportService.detect("88776655").platform);
        assertEquals(MusicPlatform.QISHUI, PlaylistImportService.detect("739812345678").platform);
        assertEquals(MusicPlatform.QQ, PlaylistImportService.detect("7048155802123").platform);
    }

    @Test
    @DisplayName("猜错平台时按长度就近换源重试")
    void retryPicksTheNeighbourPlatform() {
        assertEquals(MusicPlatform.QISHUI,
                PlaylistImportService.retryPlatform(MusicPlatform.NETEASE, "739812345678"));
        assertEquals(MusicPlatform.QISHUI,
                PlaylistImportService.retryPlatform(MusicPlatform.QQ, "739812345678"));
        assertEquals(MusicPlatform.NETEASE,
                PlaylistImportService.retryPlatform(MusicPlatform.QISHUI, "739812345678"));
        assertEquals(MusicPlatform.NETEASE,
                PlaylistImportService.retryPlatform(MusicPlatform.QQ, "88776655"));
    }

    @Test
    @DisplayName("酷狗 songlist(gcid_) 链接仍归酷狗，不会被当成网易云数字")
    void kugouCloudListLinkRoutesToKugou() {
        assertEquals(MusicPlatform.KUGOU,
                PlaylistImportService.detect("https://www.kugou.com/songlist/gcid_zyIxYzJm/")
                        .platform);
    }

    // ──────────────────────────── 引用持久化 ────────────────────────────

    @Test
    @DisplayName("引用经 serialize→deserialize 往返后仍带着平台与原歌单 ID")
    void referenceRoundTripsWithPlatform() throws Exception {
        PlayList original = new PlayList(987654321L, "深夜华语 · 收藏向", "https://p3-luna.douyinpic.com/img/x.png",
                42, 0L, null, "", 0L);
        original.setPlatform(MusicPlatform.QISHUI);
        original.setPlatformPlaylistId("7398123456789012345");

        JsonObject json = serialize(original);
        assertTrue(json.has("playlistId"), "落盘必须带平台侧歌单 ID，才能匿名再拉");
        assertEquals("qishui", json.get("platform").getAsString(), "落盘必须带平台，否则无从路由");

        PlayList restored = deserialize(json);
        assertEquals(987654321L, restored.getId(), "派生 long id 必须原样回来，否则封面纹理路径漂移");
        assertEquals("深夜华语 · 收藏向", restored.getName());
        assertEquals(42, restored.getCount());
        assertEquals(MusicPlatform.QISHUI, restored.getPlatform());
        assertEquals("7398123456789012345", restored.getPlatformPlaylistId());
    }

    @Test
    @DisplayName("旧汽水存档缺 platform 字段时归到 QISHUI，迁移不丢历史导入")
    void legacyQishuiEntryDefaultsToQishui() throws Exception {
        JsonObject legacy = new JsonObject();
        legacy.addProperty("id", 1234567890L);
        legacy.addProperty("playlistId", "7398123456789012345");
        legacy.addProperty("name", "旧版导入的汽水歌单");
        legacy.addProperty("cover", "");
        legacy.addProperty("count", 7);

        PlayList restored = deserialize(legacy);
        assertEquals(MusicPlatform.QISHUI, restored.getPlatform());
        assertEquals("7398123456789012345", restored.getPlatformPlaylistId());
    }

    @Test
    @DisplayName("存储键含平台名：不同平台的同号歌单不会互相覆盖")
    void keyIncludesPlatform() {
        String shared = "7048155802123";
        PlayList qq = new PlayList(1L, "QQ 号", "", 0, 0L, null, "", 0L);
        qq.setPlatform(MusicPlatform.QQ);
        qq.setPlatformPlaylistId(shared);
        PlayList netease = new PlayList(2L, "网易云号", "", 0, 0L, null, "", 0L);
        netease.setPlatform(MusicPlatform.NETEASE);
        netease.setPlatformPlaylistId(shared);

        assertEquals("qq:" + shared, ImportedPlaylistStore.keyOf(qq));
        assertEquals("netease:" + shared, ImportedPlaylistStore.keyOf(netease));
        assertFalse(ImportedPlaylistStore.keyOf(qq).equals(ImportedPlaylistStore.keyOf(netease)),
                "两平台同号必须落成两条不同记录");
    }

    private static JsonObject serialize(PlayList playlist) throws Exception {
        return ImportedPlaylistStore.serialize(playlist);
    }

    private static PlayList deserialize(JsonObject item) throws Exception {
        return ImportedPlaylistStore.deserialize(item);
    }

    // ──────────────────────────── 侧栏分区与面板接线 ────────────────────────────

    @Test
    @DisplayName("侧栏：资料库在账号歌单之上，且账号栏已改名")
    void sidebarSectionsAreOrdered() throws IOException {
        String source = read(ProjectPaths.sharedJava()
                .resolve(Path.of("com", "muoniumplayer", "core", "screens", "ncm", "panels")),
                "SidebarSections.java");
        int library = source.indexOf("addHomeAndStats();");
        int account = source.indexOf("addAccountPlaylists(platform);");
        assertTrue(library >= 0 && account > library);
        assertTrue(source.contains("nav:library") && source.contains("我的账号歌单"));
        assertFalse(source.contains("section:local"));
        assertTrue(source.indexOf("我的账号歌单") < source.indexOf("SidebarLibrary library = SidebarLibrary.load(platform,"));
        Path panels = ProjectPaths.sharedJava().resolve("com/muoniumplayer/core/screens/ncm/panels");
        String page = read(panels, "LibraryPanel.java");
        assertTrue(page.contains("SPlayerIcons.PLUS") && page.contains("openPlaylistCreate()"));
        assertTrue(page.contains("openPlaylistImport()") && page.contains("ImportedPlaylistStore.remove(list)"));
        assertTrue(read(panels, "LibraryRows.java").contains("button == 1"));
        assertTrue(read(panels, "LibraryQuery.java").contains("ImportedPlaylistStore.list()"));
        assertFalse(source.contains("\"加\""), "旧的整行「加」导入条目还留在侧栏里");
        // 栏名与「＋」共用同一条行中线：栏名按墨迹居中画在 rowTop + 20，按钮在 40 高的行里垂直居中。
        String header = read(ProjectPaths.sharedJava()
                .resolve(Path.of("com", "muoniumplayer", "core", "screens", "ncm", "panels")), "NavigateBar.java");
        assertTrue(header.contains("rowTop + SPlayerStyle.px(20)"), "分组标题没有按行中线居中");
        assertTrue(header.contains("rowTop + (SPlayerStyle.px(40) - size) * .5"), "「＋」没有居中到栏名那条中心线上");
        assertFalse((source + header).contains("PartyIcons.ADD"), "「＋」又换回了 15 像素的实心圆盘");
    }

    @Test
    @DisplayName("导入面板：走自动识别入口、可输入可粘贴，且不碰账号凭据")
    void importPanelIsAnonymousAndAutoDetecting() throws IOException {
        String source = read(ProjectPaths.sharedJava()
                .resolve(Path.of("com", "muoniumplayer", "core", "screens", "ncm")),
                "PlaylistImportOverlay.java");
        assertTrue(source.contains("PlaylistImportService.importPlaylist"), "面板没有走自动识别导入入口");
        assertTrue(source.contains("ImportedPlaylistStore.add"), "面板没有把引用存进本地库");
        assertTrue(source.contains("fillFromClipboard"), "缺少「粘贴」按钮逻辑");
        assertTrue(source.contains("Keyboard.KEY_RETURN"), "输入框回车没有接导入");
        assertTrue(source.contains("YouTube"), "面板里没写 YouTube 不支持");
        assertFalse(source.contains("getCookieHeader"), "面板不得携带登录 Cookie —— 需求是匿名、不进账号");
        assertFalse(source.contains("QISHUI_AUTH"), "面板不得触碰账号凭据文件");
    }

    @Test
    @DisplayName("除汽水外的四个渠道导入实现都不读写账号凭据")
    void otherChannelsImportAnonymously() throws IOException {
        String source = read(musicDir(), "PlaylistImportService.java");
        assertTrue(source.contains("fcg_ucc_getcdinfo_byids_cp"), "QQ 缺少匿名歌单详情端点");
        assertTrue(source.contains("special/song"), "酷狗缺少精选歌单详情端点");
        assertTrue(source.contains("playlistsOfVideo"), "B 站缺少复用稿件合集/分 P 的导入路径");
        assertTrue(source.contains("/api/v6/playlist/detail"), "网易云缺少匿名歌单详情端点");
        assertFalse(source.contains("getCookieHeader"), "导入服务不得携带登录 Cookie");
        assertFalse(source.contains("QISHUI_AUTH"), "导入服务不得触碰账号凭据文件");
    }

    @Test
    @DisplayName("ConfigPaths 注册了跨平台导入存档，与旧文件隔离")
    void configPathsRegistered() throws IOException {
        String source = read(ProjectPaths.sharedJava()
                .resolve(Path.of("com", "muoniumplayer", "core", "settings")), "ConfigPaths.java");
        assertTrue(source.contains("IMPORTED_PLAYLISTS"), "未注册跨平台导入歌单路径常量");
        assertTrue(source.contains("library_imported_playlists.json"), "导入歌单文件名不符");
        assertTrue(source.contains("library_local_playlists.json"));
    }
}
