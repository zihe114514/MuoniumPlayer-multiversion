package com.muoniumplayer.core.screens.ncm;

import static com.muoniumplayer.testsupport.PlayerLayerWiring.assertLayer;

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
 * 「Mu本地歌单」这条链路的离线契约测试。
 *
 * <p>本地歌单的大部分故障都不崩，只是<b>悄悄做错事</b>：跨源的歌被当成网易云的歌提交（写进别人家的
 * 歌单）、删掉的单子还在往网易云发收藏请求（动了用户的真账号）、侧栏那一栏改了名字但「＋」还开着
 * 旧面板。这些都不可能靠跑起来发现，所以把接线本身钉住。</p>
 *
 * <p>曲目的存档往返另测，见 {@code LocalPlaylistStoreTest}：那份是纯数据，能在内存里真跑。
 * 这里只读源码，因为侧栏与曲目行一加载就要建 GL 上下文。</p>
 */
class LocalPlaylistStaticTest {

    private static final Path NCM = ProjectPaths.sharedJava().resolve(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm"));
    private static final Path SCREEN = ProjectPaths.sourceFile(Paths.get("com/muoniumplayer/core/screens/ncm", "NCMScreen.java"));
    private static final Path OVERLAY = ProjectPaths.sourceFile(Paths.get("com/muoniumplayer/core/screens/ncm", "AddToPlaylistOverlay.java"));
    private static final Path CREATE_SHEET = ProjectPaths.sourceFile(Paths.get("com/muoniumplayer/core/screens/ncm", "PlaylistCreateSheet.java"));
    private static final Path PANELS = NCM.resolve("panels");
    private static final Path NAVIGATE = PANELS.resolve("SidebarSections.java");
    private static final Path PLAYLIST_PANEL = PANELS.resolve("PlaylistPanel.java");
    private static final Path MUSIC_WIDGET = PANELS.resolve("MusicWidget.java");

    private static String read(final Path path) throws IOException {
        String source = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//[^\n]*", "");
    }

    private static int indexOf(final String source, final String needle, final String where) {
        int at = source.indexOf(needle);
        assertTrue(at >= 0, where + " 里找不到「" + needle + "」");
        return at;
    }

    @Test
    @DisplayName("侧栏那一栏改名叫 Mu本地歌单，「＋」开的是建单页")
    void sidebarColumnIsTheLocalPlaylistColumn() throws IOException {
        String body = read(NAVIGATE);
        indexOf(body, "\"Mu本地歌单\"", "侧栏栏名");
        // 栏名与入口必须一起换：只改文字、点下去还是那份只能粘链接的导入面板，就是「名字承诺了做不到」。
        // 反向断言比量距离稳：侧栏不该再有任何一处直接打开导入面板。
        indexOf(body, "openPlaylistCreate()", "侧栏的「＋」");
        assertFalse(body.contains("openPlaylistImport()"),
                "侧栏里还有一处直接开导入面板：那一处的「＋」开出去的还是旧的那份，建不了单");
        // 自建单要有自己的删除路径：导入的单子断的是引用，本地单删的是曲目本身。
        indexOf(body, "removeLocalPlaylist(ready)", "本地单的右键移除");
        indexOf(body, "LocalPlaylistStore.remove(playlist)", "removeLocalPlaylist 的实现");
    }

    @Test
    @DisplayName("自建单排在导入引用之前，空栏提示指向建单页")
    void localRowsComeBeforeImportedRows() throws IOException {
        String body = read(NAVIGATE);
        int local = indexOf(body, "List<PlayList> localPlaylists", "本地单那一段");
        int imported = indexOf(body, "List<PlayList> importedPlaylists", "导入单那一段");
        assertTrue(local < imported, "侧栏里导入的引用排到了自建单前面：用户自己造的那几张应该最先看到");
        // 只有两张列表都空才提示；漏掉本地那一半的话，新建完第一张单子提示还挂在下面。
        assertTrue(body.contains("localPlaylists.isEmpty() && importedPlaylists.isEmpty()"),
                "空栏提示的条件没把本地单算进去：建完第一张单子它还会赖在列表里");
    }

    @Test
    @DisplayName("建单页在四路派发里全都接上了（画、键、鼠、模态）")
    void createSheetIsWiredIntoEveryDispatchPath() throws IOException {
        String body = read(SCREEN);
        // 两个表单都必须先处理 ESC，普通按键才交给输入框。对应的消费次数由 ModalRouterTest 验证。
        assertLayer("CREATE", "playlistCreateSheet", "PlaylistCreateSheet", "TEXT", "handleEscape",
                ".release(PlaylistCreateSheet::dispose)");
        assertLayer("CLOUD", "qishuiCloudPlaylistSheet", "QishuiCloudPlaylistSheet", "TEXT", "handleEscape",
                ".release(QishuiCloudPlaylistSheet::dispose)");
        assertTrue(body.contains("return layers.owner() != null;"));
        assertTrue(body.contains("layers.draw(input.forTarget(Target.MODAL),"));
        assertTrue(body.contains("if (layers.key(typedChar, keyCode, keyCode == Keyboard.KEY_ESCAPE)) return;"));
        int click = indexOf(body, "if (layers.click(mouseX, mouseY, mouseButton)) return;", "模态点击");
        assertTrue(click < indexOf(body, "this.basePanel.onMouseClickReceived(", "底层点击"));
    }

    @Test
    @DisplayName("加入歌单弹窗一定列出自建单，并且不给它套同源闸")
    void addToPlaylistAcceptsLocalPlaylistsAcrossSources() throws IOException {
        String body = read(OVERLAY);
        int list = indexOf(body, "private List<PlayList> playListsForSource()", "歌单来源");
        assertTrue(body.indexOf("LocalPlaylistStore.list()", list) < list + 1200,
                "弹窗没把自建单列进来：跨源的歌就没有任何地方可以加了");

        int submit = indexOf(body, "private void submitToPlaylist(", "提交分支");
        int localGate = body.indexOf("isLocalPlaylist()", submit);
        int sameSource = body.indexOf("boolean sameSource", submit);
        assertTrue(localGate > 0 && localGate < sameSource,
                "本地单走到了同源判断之后：那张闸是给「提交给某个平台云端」写的，本地单不该被它挡住");
        indexOf(body, "LocalPlaylistStore.addTrack(playlist, music)", "本地单分支");
    }

    @Test
    @DisplayName("本地单不会向任何平台写：收藏那一格对它不成立")
    void localPlaylistNeverTouchesUpstream() throws IOException {
        String body = read(PLAYLIST_PANEL);
        int guard = indexOf(body, "private boolean canToggleSubscription()", "收藏可行性");
        assertTrue(body.indexOf("isLocalPlaylist()", guard) < guard + 400
                        && body.indexOf("isLocalPlaylist()", guard)
                                < body.indexOf("getPlatform() == MusicPlatform.KUGOU", guard),
                "本地单的 platform 字段顶着 NETEASE，不做这道早退就会拿负数 id 去调网易云的订阅接口");
        // 页头按 SPlayer 重做之后，「重命名」收进了「…」的下拉菜单，搜索框在操作栏右端、按信息列的
        // 右缘对齐：与左边的按钮组各占一头，不可能再压在谁上面。这两件事钉住。
        indexOf(body, "\"重命名\"", "重命名入口");
        assertFalse(body.contains("searchAnchorX"),
                "搜索框还在按「上一颗按钮的右缘」链式定位：页头上哪一颗不成立，它就会压错位置");
        String header = read(PANELS.resolve("DetailHeader.java"));
        indexOf(header, "this.infoLeft + this.infoWidth - searchWidth", "搜索框靠右缘对齐");
    }

    @Test
    @DisplayName("曲目行按这张单是不是本地单，决定移除按钮和它占的位")
    void removeButtonTracksThePlaylistKind() throws IOException {
        String body = read(MUSIC_WIDGET);
        int row = indexOf(body, "if (canRemoveFromPlaylist(playList))", "移除按钮的条件");
        // 包内可见：歌曲行的「✕」与右键菜单的「从歌单移除」共用这一条判定，不再各自判一遍。
        int guard = indexOf(body, "static boolean canRemoveFromPlaylist(", "移除权限判断");
        assertTrue(body.indexOf("playlist.isLocalPlaylist()", guard) > 0
                        && body.indexOf("playlist.isLocalPlaylist()", guard) < guard + 500,
                "Remove permission lost its local-playlist branch");
        assertTrue(body.indexOf("MusicPlatform.BODIAN", guard) > 0
                        && body.indexOf("MusicPlatform.BODIAN", guard) < guard + 700,
                "Remove permission lost its Bodian cloud-playlist branch");
        assertTrue(body.indexOf("LocalPlaylistStore.removeTrack", row) < row + 1400,
                "这一格只是画了个叉，没接移除");
        int reserve = indexOf(body, "private double rightActionsReserve()", "右侧预留宽度");
        int removeReserve = body.indexOf("canRemoveFromPlaylist(this.playList) ? 1 : 0", reserve);
        int iconReserve = body.indexOf("iconCount * (ACTION_GAP + ACTION_ICON_SIZE)", reserve);
        assertTrue(removeReserve > reserve && removeReserve < reserve + 600
                        && iconReserve > removeReserve && iconReserve < reserve + 600,
                "右侧预留宽度必须按实际显示的移除操作计数，避免长标题滑到叉号底下");
        // 「加入歌单」那颗对任何源都该在（只要有本地单可放），否则跨源的歌根本进不来。
        int canAdd = indexOf(body, "static boolean canAddToPlaylist(", "加入歌单可行性");
        assertTrue(body.indexOf("LocalPlaylistStore.hasAny()", canAdd) > 0
                        && body.indexOf("LocalPlaylistStore.hasAny()", canAdd) < canAdd + 400,
                "「加入歌单」仍然只认网易云/酷狗：B 站、GD 那些歌没有入口加进本地单");
    }

    @Test
    @DisplayName("改名换的是当前这一页，不在历史里多压一页旧名字")
    void renameReplacesTheCurrentPanel() throws IOException {
        String body = read(CREATE_SHEET);
        int rename = indexOf(body, "private void renameTo(String name)", "改名分支");
        indexOf(body, "LocalPlaylistStore.rename(renaming, name)", "改名落盘");
        assertTrue(body.indexOf("replaceCurrentPanel", rename) > 0
                        && body.indexOf("replaceCurrentPanel", rename) < rename + 1200,
                "改名后用 setCurrentPanel 压了一页：按返回会回到那张旧名字的单子");
        // 重命名模式下「从链接导入」没有意义，那一段排位要交回给「保存」。
        assertTrue(body.contains("renaming == null ? \"新建\" : \"保存\""), "确认按钮没按模式改文案");
    }
}
