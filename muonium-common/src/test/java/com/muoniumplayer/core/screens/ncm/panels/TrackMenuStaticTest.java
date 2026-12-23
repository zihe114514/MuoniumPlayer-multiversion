package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 歌曲右键菜单按 SPlayer 的 {@code useTrackMenu} 重排之后的接线守卫。
 *
 * <p>钉的是会悄悄退回去的那几件事：右键又变回「直接换源」；中键选词被菜单抢走；列表菜单与播放栏
 * 菜单分化成两份；播放栏冒出「播放 / 下一首播放 / 从歌单移除 / 换源」这些只对列表里的某一行才有
 * 意义的项；「更多操作」又被平铺成三项；点一下子菜单项没关菜单，或者点一下父项菜单就没了。</p>
 *
 * <p>{@link #shareUrl} 那一组是<b>真跑</b>：它是纯函数，不碰任何全局状态。其余是读源码的守卫 ——
 * 证明「仓库当前这样写」，不证明游戏里弹出位置对、也点得中。</p>
 */
class TrackMenuStaticTest {
    private static final Path PANELS = ProjectPaths.sharedJava().resolve(
            "com/muoniumplayer/core/screens/ncm/panels");

    @Test
    @DisplayName("分享链接：网易 / QQ / 酷狗各拼各的网页地址，其余平台与本地歌曲没有链接")
    void shareUrlFollowsTheThreePlatformsThatHaveAKnownFormat() {
        Music netease = track(185811L);
        assertEquals("https://music.163.com/#/song?id=185811", TrackMenu.shareUrl(netease),
                "网易的歌用歌曲数字 id");

        Music qq = track(4L);
        qq.setSource(MusicPlatform.QQ);
        qq.setSourceId("003OUlho2HcRHC");
        assertEquals("https://y.qq.com/n/ryqq_v2/songDetail/003OUlho2HcRHC", TrackMenu.shareUrl(qq),
                "QQ 的歌用 songmid");

        Music kugou = track(9L);
        kugou.setSource(MusicPlatform.KUGOU);
        kugou.setSourceId("A1B2C3D4E5F6");
        assertEquals("https://www.kugou.com/mixsong/A1B2C3D4E5F6.html", TrackMenu.shareUrl(kugou),
                "酷狗的歌用 hash");

        assertNull(TrackMenu.shareUrl(null));

        Music local = track(7L);
        local.setSource(MusicPlatform.LOCAL);
        assertNull(TrackMenu.shareUrl(local), "本地歌曲没有网页地址");

        for (MusicPlatform platform : new MusicPlatform[]{
                MusicPlatform.BODIAN, MusicPlatform.QISHUI, MusicPlatform.BILIBILI, MusicPlatform.KUWO}) {
            Music other = track(5L);
            other.setSource(platform);
            assertNull(TrackMenu.shareUrl(other), platform + " 没有可核实的链接格式，不该凭空拼一个");
        }
    }

    @Test
    @DisplayName("分享链接绝不拿 getId() 去拼：非网易平台的 id 只是本地的哈希")
    void shareUrlNeverUsesTheLocalHashIdForOtherPlatforms() {
        Music qq = track(123456789L);
        qq.setSource(MusicPlatform.QQ);
        qq.setSourceId("SONGMIDXX");
        String url = TrackMenu.shareUrl(qq);
        assertFalse(url.contains("123456789"), "QQ 链接里出现了本地哈希 id：" + url);
        assertTrue(url.endsWith("/songDetail/SONGMIDXX"));
    }

    @Test
    @DisplayName("换源整合进了菜单；有菜单的页面里右键不再直接换源，中键仍是选词")
    void manualSwitchLivesInTheMenuAndMiddleClickStillPicksLyrics() throws IOException {
        String widget = read("MusicWidget.java");
        String click = body(widget, "this.setOnClickCallback((x, y, i) -> {");
        int right = click.indexOf("} else if (i == 1) {");
        int middle = click.indexOf("} else if (i == 2) {");
        assertTrue(right >= 0 && middle > right, "行点击回调里找不到右键 / 中键分支");
        String rightBranch = click.substring(right, middle);
        assertTrue(rightBranch.contains("TrackMenu.showOnRow(this.contextMenuHost, this.music, playList, index, this, x, y)"),
                "右键不再弹歌曲菜单");
        assertTrue(rightBranch.contains("CrossSourceSwitcher.requestManualSwitch(this.music, playList, index)"),
                "没有菜单宿主的页面（灵动岛搜索等）右键应退回直接换源");
        int menuCall = rightBranch.indexOf("TrackMenu.showOnRow(");
        int directSwitch = rightBranch.indexOf("CrossSourceSwitcher.requestManualSwitch(");
        assertTrue(menuCall < directSwitch, "右键应先试菜单，退路才是直接换源");
        assertTrue(click.substring(middle).contains("NCMScreen.getInstance().openLyricSearch(this.music);"),
                "中键不再是给这一行手动选词");

        String menu = read("TrackMenu.java");
        String items = body(menu, "public static List<DropdownMenu.Item> items(Music music, Where where, PlayList playlist, int index)");
        assertTrue(items.contains("\"换源\""), "换源不在菜单里");
        assertTrue(items.contains("CrossSourceSwitcher.requestManualSwitch(music, playlist, index)"),
                "菜单里的「换源」没有接到原来的换源流水线");
    }

    @Test
    @DisplayName("列表菜单与播放栏菜单是同一份：只对列表里的某一行有意义的项不出现在播放栏")
    void playerBarMenuHidesActionsThatOnlyMakeSenseForAListRow() throws IOException {
        String menu = read("TrackMenu.java");
        // 两个入口都走 items(...)，只是 Where 不同。
        assertTrue(menu.contains("List<DropdownMenu.Item> items = items(music, Where.LIST, playlist, index);"),
                "列表右键不再走 items(...)");
        assertTrue(menu.contains("TrackMenu.items(music, TrackMenu.Where.PLAYER_BAR, null, 0)")
                        || read("ControlsBar.java").contains(
                        "TrackMenu.items(music, TrackMenu.Where.PLAYER_BAR, null, 0)"),
                "播放栏的「…」不再走 items(...)");

        String items = body(menu,
                "public static List<DropdownMenu.Item> items(Music music, Where where, PlayList playlist, int index)");
        assertTrue(items.contains("boolean playActions = where == Where.LIST;"), "找不到播放类动作的开关");
        // 播放 / 下一首播放 / 换源 / 从歌单移除 都包在 playActions 里。
        for (String label : new String[]{"\"播放\"", "\"下一首播放\"", "\"换源\"", "\"从歌单移除\""}) {
            assertTrue(items.contains(label), "列表菜单少了 " + label);
        }
        String guarded = items.replaceFirst("(?s)if \\(playActions\\) \\{.*?\\n\\s*\\}", "")
                .replaceFirst("(?s)if \\(playActions\\) \\{.*?\\n\\s*\\}", "");
        for (String label : new String[]{"\"播放\"", "\"下一首播放\"", "\"换源\"", "\"从歌单移除\""}) {
            assertFalse(guarded.contains(label), label + " 跑到了播放栏菜单里（SPlayer 的 hidePlayActions）");
        }
        // 输出信息是播放栏专属。
        assertTrue(items.contains("if (!playActions) {"), "找不到播放栏专属的那一段");
        int playerOnly = items.indexOf("if (!playActions) {");
        int search = items.indexOf("\"同名搜索\"");
        assertTrue(playerOnly < search && items.substring(playerOnly, search).contains("\"输出信息\""),
                "「输出信息」应在播放栏专属的那一段里");
    }

    @Test
    @DisplayName("「更多操作」是子菜单：复制歌曲名称 / 复制歌曲 ID / 分享歌曲链接，不平铺")
    void moreIsASubmenuWithTheCopyActions() throws IOException {
        String items = body(read("TrackMenu.java"),
                "public static List<DropdownMenu.Item> items(Music music, Where where, PlayList playlist, int index)");
        assertTrue(items.contains("DropdownMenu.Item.submenu(SPlayerIcons.ELLIPSIS, \"更多操作\","), "「更多操作」不再是子菜单");
        assertTrue(items.contains("\"复制歌曲名称\""));
        assertTrue(items.contains("\"复制歌曲 ID\""));
        assertTrue(items.contains("\"分享歌曲链接\""));
        // 复制 ID 用的是平台自己的键，不是本地哈希。
        assertTrue(items.contains("copy(music.getSourceId(), \"已复制歌曲 ID\")"), "复制歌曲 ID 不该复制本地哈希");
        // 复制类图标在图标表里真的有数据，否则菜单上是一个空位。
        for (String icon : new String[]{SPlayerIcons.COPY, SPlayerIcons.ELLIPSIS, SPlayerIcons.CHEVRON_RIGHT,
                SPlayerIcons.LIST_PLUS, SPlayerIcons.MINUS, SPlayerIcons.SHUFFLE, SPlayerIcons.SEARCH,
                SPlayerIcons.AUDIO_LINES, SPlayerIcons.LIST_MUSIC, SPlayerIcons.PLAY}) {
            assertTrue(SPlayerIcons.has(icon), "菜单用到的图标不在表里：" + icon);
        }
    }

    @Test
    @DisplayName("子菜单：点子项关掉整棵菜单并执行；点父项只展开不关；开着时任何点击都不落到下层控件")
    void submenuClicksCloseTheWholeMenuAndParentClicksOnlyExpand() throws IOException {
        String menu = read("DropdownMenu.java");
        String click = body(menu, "public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton)");
        assertTrue(click.trim().endsWith("return true;"), "菜单开着时点击被放行了");
        int childBranch = click.indexOf("int child = this.submenuAt(relativeX, relativeY);");
        int parentBranch = click.indexOf("if (index >= 0 && this.items.get(index).isSubmenu()) {");
        assertTrue(childBranch >= 0 && parentBranch > childBranch, "找不到「点子项 / 点父项」两个分支");
        String child = click.substring(childBranch, parentBranch);
        assertTrue(child.contains("this.close();"), "点了子项没关菜单");
        assertTrue(child.contains("if (action != null) action.run();"), "点了子项没执行");
        String parent = click.substring(parentBranch, click.indexOf("this.close();", parentBranch));
        assertFalse(parent.contains("this.close();"), "点父项把菜单关掉了：子菜单根本来不及点");
        assertTrue(parent.contains("this.setSubmenu(index, SPlayerStyle.frameNanos());"), "点父项没有展开子菜单");
        // 父项分支自己就 return 了，不会落到下面那句「关菜单再执行」上。
        assertTrue(parent.contains("return true;"), "点父项的这一下落到了下层控件上");

        // 开着的每一条返回路径都必须吃掉点击：把方法体里的 return 逐个看过去。
        for (String line : click.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("return ")) {
                assertEquals("return true;", trimmed, "菜单开着时有一条路径把点击放出去了：" + trimmed);
            }
        }
        // 没开的时候不拦，这一条在方法第一行。
        assertTrue(click.contains("if (!this.open) return false;"));
    }

    @Test
    @DisplayName("子菜单的位置在命中判定之前就算好，不依赖上一帧画过")
    void submenuLayoutRunsBeforeHitTesting() throws IOException {
        String render = body(read("DropdownMenu.java"), "public void onRender(double mouseX, double mouseY)");
        int set = render.indexOf("this.setSubmenu(");
        int layout = render.indexOf("if (this.submenuIndex >= 0) this.layoutSubmenu();");
        int outside = render.indexOf("this.watchOutsidePress(localX, localY);");
        int draw = render.lastIndexOf("this.drawSubmenu(");
        assertTrue(set >= 0 && layout > set, "子菜单开合之后没有紧跟布局");
        assertTrue(outside > layout, "外点关闭的判定跑在子菜单布局之前：用到的是上一帧的位置");
        assertTrue(draw > outside, "绘制应排在最后");
        // 布局方法只量不画：可以用 SPlayerStyle 取字号与尺寸（px / textSm），但不能有任何绘制调用。
        String layoutMethod = body(read("DropdownMenu.java"), "private void layoutSubmenu()");
        for (String paint : new String[]{"SPlayerStyle.fill(", "SPlayerStyle.stroke(", "SPlayerStyle.text(",
                "SPlayerStyle.shadowLg(", "SPlayerStyle.circle(", "SPlayerIcons.draw(", "SkijaGfx."}) {
            assertFalse(layoutMethod.contains(paint), "layoutSubmenu 里出现了绘制调用 " + paint + "：布局与绘制又混在一起了");
        }
    }

    @Test
    @DisplayName("指针停在主面板的普通项上就收起子菜单，哪怕这一点也盖在子面板的范围里")
    void hoveringAPlainItemClosesTheSubmenuEvenWhenItOverlapsTheSubmenuPanel() throws IOException {
        String render = body(read("DropdownMenu.java"), "public void onRender(double mouseX, double mouseY)");
        assertTrue(render.contains("boolean onSubmenuRow = this.hovered >= 0 && this.items.get(this.hovered).isSubmenu();"));
        assertTrue(render.contains("this.hovered < 0 && this.pointerInSubmenu(localX, localY)"),
                "只有离开了主面板的全部项、又停在子面板里，才该保持子菜单展开");
        // 指针不在任何子面板上时，子菜单关掉后这个判定必须立刻为假。
        String inSubmenu = body(read("DropdownMenu.java"), "private boolean pointerInSubmenu(double localX, double localY)");
        assertTrue(inSubmenu.contains("if (this.submenuIndex < 0) return false;"),
                "子菜单关掉后 pointerInSubmenu 还会拿旧的矩形说指针在里面");
    }

    @Test
    @DisplayName("一个可见子项都没有的子菜单整项不出")
    void submenuWithNoVisibleChildrenIsDropped() throws IOException {
        DropdownMenu.Item empty = DropdownMenu.Item.submenu(SPlayerIcons.ELLIPSIS, "更多操作");
        DropdownMenu.Item onlyNull = DropdownMenu.Item.submenu(SPlayerIcons.ELLIPSIS, "更多操作", null, null);
        DropdownMenu.Item real = DropdownMenu.Item.submenu(SPlayerIcons.ELLIPSIS, "更多操作",
                DropdownMenu.Item.item(SPlayerIcons.COPY, "复制歌曲名称", () -> { }));
        assertFalse(empty.isSubmenu());
        assertFalse(onlyNull.isSubmenu());
        assertTrue(real.isSubmenu());

        String open = body(read("DropdownMenu.java"), "private boolean open0(Items source, AbstractWidget<?> anchor)");
        assertTrue(open.contains("if (item == null || (item.isSubmenu() && visibleChildren(item).isEmpty())) continue;"),
                "空的子菜单项没有被过滤掉：会剩一行点了没反应的「更多操作」");
    }

    @Test
    @DisplayName("页面先建好菜单再建行：行在构造时认领菜单，晚一步建的行右键会退回直接换源")
    void panelsCreateTheMenuBeforeAnyRowIsBuilt() throws IOException {
        // PlaylistPanel 曾把 new DropdownMenu() 放在 loadMusicsWithCallback 之后：曲目有缓存时回调在
        // onInit 返回前就同步建完了行，行拿到的是 null 宿主。没缓存时回调晚到，右键又是好的 ——
        // 所以它第一次打开正常、再打开就坏，源码审查和编译都发现不了。
        // 只看 onInit 方法体内的先后：onRender 里每帧也会调 buildPendingMusicWidgets()，但那时
        // pendingMusicBuild 还是 null（它只在加载回调里赋值），建不出行。
        String playlist = read("PlaylistPanel.java");
        String playlistInit = body(playlist, "public void onInit()");
        String binding = body(playlist, "private void bindTracks(PlayList source, boolean snapImmediately, long generation)");
        assertTrue(binding.contains("source.loadMusicsWithCallback("));
        assertTrue(binding.contains("this.deliverLoadedTracks(musics, snapImmediately)"));
        assertCreatedBefore(playlistInit, "this.menu = new DropdownMenu();",
                "bindTracks(this.playList, cachedSync, this.asyncLoadGeneration);", "PlaylistPanel");
        assertCreatedBefore(playlistInit, "this.trackBatch = new TrackBatch(this.playList);",
                "bindTracks(this.playList, cachedSync, this.asyncLoadGeneration);", "PlaylistPanel");
        assertCreatedBefore(read("ArtistPanel.java"), "this.trackMenu = new DropdownMenu();",
                "this.loadPage(0, true);", "ArtistPanel");
        assertCreatedBefore(read("MusicSearchResultsPanel.java"), "this.trackMenu = new DropdownMenu();",
                "this.load(true);", "MusicSearchResultsPanel");

        // 菜单仍然是 onInit 的最后一个子控件（DetailPagesStaticTest 钉的那条），创建提前不等于加入提前。
        int lastAdd = playlistInit.lastIndexOf("this.addChild(");
        assertTrue(playlistInit.substring(lastAdd).startsWith("this.addChild(this.menu);"),
                "菜单必须是 onInit 里最后一个加进面板的控件");
    }

    /** {@code earlier} 这一行在源码里必须排在 {@code later} 之前，否则行拿到的宿主是 null。 */
    private static void assertCreatedBefore(String source, String earlier, String later, String panel) {
        int at = source.indexOf(earlier), after = source.indexOf(later);
        assertTrue(at >= 0, panel + " 里找不到 " + earlier.trim());
        assertTrue(after >= 0, panel + " 里找不到 " + later.trim());
        assertTrue(at < after, panel + "：「" + earlier.trim() + "」排在了「" + later.trim() + "」之后："
                + "先建出来的行认领到的是 null，右键退回直接换源");
    }

    private static Music track(long id) {
        return new Music("测试曲 " + id, "测试曲 " + id, "", id, Collections.emptyList(),
                Collections.emptyList(), null, 240_000L, 0L, 0L, Collections.emptyList());
    }

    private static String read(String fileName) throws IOException {
        return new String(Files.readAllBytes(PANELS.resolve(fileName)), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** {@code signature} 之后第一个 {@code {} 到与它配对的 {@code }} 之间的内容。 */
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
