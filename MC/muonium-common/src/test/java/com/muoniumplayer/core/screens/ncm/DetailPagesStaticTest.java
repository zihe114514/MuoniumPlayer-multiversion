package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 歌单详情、播放历史、歌手详情三个页面的页头按 SPlayer 重做之后的接线守卫。
 *
 * <p>钉三件事：页头只有 {@code DetailHeader} 一份，折叠口径与 SPlayer 的
 * {@code Collection.vue} / {@code Artist.vue} 相同；纯歌曲列表页不再套歌单的大封面头；
 * 以及 <b>歌曲条目自己一行代码都没动</b> —— 行高、封面、序号、间距仍是本仓原来那一套。</p>
 *
 * <p>读源码的守卫：证明「仓库当前这样写」，不证明游戏里显示正确。</p>
 */
class DetailPagesStaticTest {
    private static final Path PANELS = ProjectPaths.sharedJava().resolve(
            "com/muoniumplayer/core/screens/ncm/panels");

    @Test
    @DisplayName("折叠口径与 SPlayer 相同：滚过 10px 收起、回到顶上展开、300ms 走 CSS 那条默认曲线")
    void headerCollapsesOnTheSameTermsAsSPlayer() throws IOException {
        String header = read("DetailHeader.java");
        // scrollTop > 10 折叠；scrollTop === 0 才展开。两头之间是滞回区，临界点上不来回抖。
        assertTrue(header.contains("COLLAPSE_AT = SPlayerStyle.px(10)"), "折叠阈值不再是 10px");
        assertTrue(header.contains("if (!this.collapsed && offset > COLLAPSE_AT) want = true;"));
        assertTrue(header.contains("else if (this.collapsed && offset <= EXPAND_AT) want = false;"));
        // transition-[...] duration-300：时长 300ms，缓动是 UnoCSS 主题的默认值
        // cubic-bezier(0.4, 0, 0.2, 1)，也就是曲线缓存里的 MOTION_LAGGING。
        assertTrue(header.contains("TRANSITION_MS = 300.0"), "折叠不再是 300ms");
        assertTrue(header.contains("new CssTransition(TRANSITION_MS, TransitionCurveCache.MOTION_LAGGING)"),
                "折叠没有走 CSS transition 的默认缓动曲线");
        // size-40 → size-20。
        assertTrue(header.contains("COVER_EXPANDED = SPlayerStyle.px(160)"));
        assertTrue(header.contains("COVER_COLLAPSED = SPlayerStyle.px(80)"));
        // 页标题从 28 到 24 连续缩放，普通页和加载页使用同一字体。
        String line = read("DetailTextLine.java");
        assertTrue(header.contains("CFontRenderer titleFont = SPlayerStyle.pageTitle()")
                && read("DeferredPanel.java").contains("SPlayerStyle.pageTitle()")
                && header.contains("TITLE_FONT_EXPANDED = 28.0") && header.contains("TITLE_FONT_COLLAPSED = 24.0")
                && header.contains("titleLine.draw(titleFont, rawTitle")
                && header.contains("LINE_EXPANDED * scale, scale,")
                && line.contains("SPlayerStyle.textScaled(font, preview, x, centerY, width, color, scale)")
                && line.contains("SPlayerStyle.textScaled(font, line, x - shift, centerY, 0, color, scale)"),
                "省略和悬停滚动时都要保留标题的连续缩放");
        // 可折叠区 overflow-hidden：收起途中从底部裁掉，不是整块一起淡掉。
        String clip = body(header, "protected void beforeRenderChildren(double mouseX, double mouseY)");
        assertTrue(clip.contains("SkijaClip.scissorBegin("), "收起的那一段没有裁切，会盖到下面的操作栏上");
        // 页头在滚动区外面：它只读滚动位置，自己不是滚动区的内容。
        assertTrue(header.contains("this.watched.actualScrollOffset"));
        assertFalse(header.contains("scrollToOffsetImmediately"), "页头不许改滚动位置：它只看着列表");
    }

    @Test
    @DisplayName("歌单详情：页头走 DetailHeader，列表按页头高度让位，页面内不再有返回键")
    void playlistPageUsesTheSharedHeader() throws IOException {
        String panel = read("PlaylistPanel.java");
        String init = body(panel, "public void onInit()");
        assertTrue(panel.contains("final DetailHeader header = searchLayout ? null : this.buildHeader();"));
        assertTrue(panel.contains("header.cover(cover, false)"), "歌单页头的封面是方的，没有接进页头");
        assertTrue(panel.contains(".collapsible(new PlaylistFacts(() -> this.playList), PlaylistFacts.HEIGHT)"), "简介与元信息没有接进页头");
        // 页头盯着歌曲列表的滚动位置。
        assertTrue(panel.contains("if (header != null) header.watch(musicsPanel);"));
        // 列表容器读页头此刻的高度：页头在两个档位之间连续变化，列表跟着让位。
        assertTrue(panel.contains("double offsetY = searchLayout ? 18.0 : header.height();"));
        // 右下角的浮动按钮（回到顶部 + 定位到正在播放）挂在内容槽内，随内容区一起淡入淡出。
        assertTrue(panel.contains("this.contentSlot.contentHost().addChild(floating);"));
        assertTrue(panel.contains("floating.state("));
        // 列表末尾给浮动按钮让位。
        assertTrue(panel.contains("} else if (total > 0) {"), "行建完之后没有补尾部空白");
        assertTrue(body(panel, "private void buildPendingMusicWidgets()").contains("addListTailSpacer();"));
        // SPlayer 的返回在全局顶栏；页面里右上角那枚返回键去掉了（顶栏的后退键与封面接力走的同一条路）。
        assertFalse(panel.contains("FontelloIcons.BACK"), "歌单页里又出现了页面内的返回键");
        assertTrue(panel.contains("begin(this, null, this.playList"), "封面接力的回程起点丢了");
    }

    @Test
    @DisplayName("歌曲条目不变：歌单页仍是紧凑口径的那一行，歌手页仍是它原来的那一行")
    void songRowsAreUntouched() throws IOException {
        String playlist = read("PlaylistPanel.java");
        // 歌单页与搜索单曲共享紧凑行首，歌单保持行高 30、间距 0。
        assertTrue(playlist.contains("musicsPanel.setSpacing(0)"));
        assertTrue(playlist.contains(".setUniformVerticalItemHeight(30.0);"));
        assertTrue(playlist.contains("MusicWidget.RowLayout.COMPACT"));
        assertTrue(playlist.contains("new MusicWidget(this.pendingMusicBuild.get(index), this.playList, index,"));
        assertTrue(playlist.contains("musicsPanel.setGlassFusion(GlassLook.Surface.PLAYER)"));
        // 歌手页：还是三参的那一行，没有换成别的列口径。
        String artist = read("ArtistPanel.java");
        assertTrue(artist.contains("new MusicWidget(this.page.songs.get(index), this.songList, index)"));
        assertTrue(artist.contains("private static final double SONG_GAP = SPlayerStyle.px(3);"));
        for (String page : new String[]{"PlaylistPanel.java", "ArtistPanel.java", "DetailHeader.java"}) {
            String source = read(page);
            assertFalse(source.contains("MusicWidget(") && source.contains("SPLAYER_"),
                    page + " 的歌曲行换了列口径");
        }
        // 行高与封面尺寸保持原值。
        String row = read("MusicWidget.java");
        assertTrue(row.contains("this.setBounds(this.getParentWidth(), 30);"));
        assertTrue(row.contains("cover.setBounds(24, 24);"));
    }

    @Test
    @DisplayName("播放历史那一类纯歌曲列表页：两行的简洁页头，不再套歌单的大封面头")
    void plainSongListsGetTheTwoLineHeader() throws IOException {
        String discovery = read("NeteaseDiscoveryPanel.java");
        // 工厂把标题交给页面：页头是「标题 + 歌曲数 / 播放全部 + … / 搜索框」两行，没有封面。
        assertTrue(discovery.contains("return new PlaylistPanel(buildSongsPlayList(songs), title);"),
                "纯歌曲列表页又回到了不带标题的构造器：页头会变成一张空白的大封面");
        assertFalse(discovery.contains("buildSongsPanel(songs, false)"), "还有页面没把自己的标题交给页头");
        assertFalse(discovery.contains("buildSongsPanel(songs, true)"));
        // 标题与侧栏入口、加载页用的是同一句：数据到达换成真页面时，标题在同一位置、不会跳字。
        for (String[] pair : new String[][]{
                {"loadRecentSongsPanel", "最近播放"},
                {"loadKuGouRecentSongsPanel", "最近播放"},
                {"loadQishuiRecentSongsPanel", "最近播放"},
                {"loadKuGouDailyPanel", "每日推荐"},
                {"loadKuGouFreeListenPanel", "酷狗免费听"},
                {"loadCloudSongsPanel", "音乐云盘"},
        }) {
            String loader = body(discovery, "public static NCMPanel " + pair[0] + "() {");
            assertTrue(loader.contains("buildSongsPanel(songs, \"" + pair[1] + "\");"),
                    pair[0] + " 的页头标题不是「" + pair[1] + "」");
        }
        String panel = read("PlaylistPanel.java");
        String build = body(panel, "private DetailHeader buildHeader()");
        // 没有封面：简洁档不调 cover；标题旁是「♪ 共 N 首」，一首都没有时这句不出现。
        String plain = body(build, "if (plain) {");
        assertFalse(plain.contains("header.cover("), "简洁页头不该有封面");
        assertTrue(plain.contains(".titleNote("), "简洁页头少了标题旁的歌曲数");
        assertTrue(plain.contains("this.songCount() == 0 ? \"\""));
        // 带封面的那一档才有封面、简介与来源/类型图标。
        String withCover = body(build, "} else {");
        assertTrue(withCover.contains("header.cover(cover, false)"));
        assertTrue(withCover.contains(".collapsible("));
        assertTrue(withCover.contains(".titleIcons("));
        // 简洁页头不建「收藏」：这些虚拟单没有可收藏的上游。
        String subscribe = body(build, "if (!plain) {");
        assertTrue(subscribe.contains("SPlayerButton btnSubscribe"));
        // 标题的尺寸也要与加载页一致：没有封面的页头钉在折叠那一档（t = 1），字号缩放比例只能
        // 跟「有没有封面」走。跟着 t 缩会把 text-3xl 画成 70%，而加载页（DeferredPanel）画的是全尺寸，
        // 数据一到标题就瞬间小一截。SPlayer 的 Liked / History / Favorites 标题写的都是 text-3xl。
        String headerSource = read("DetailHeader.java");
        String render = body(headerSource, "public void onRender(double mouseX, double mouseY) {");
        assertTrue(render.contains("double scale = this.cover != null"),
                "无封面页头的标题缩放比例要按「有没有封面」分支，不能跟着折叠比例 t 缩");
        assertTrue(render.contains("TITLE_FONT_COLLAPSED / TITLE_FONT_EXPANDED, this.t) : 1.0;"),
                "有封面时按 t 在两档字号之间缩放，没有封面时固定 1.0（全尺寸）");
    }

    @Test
    @DisplayName("歌手详情：圆形头像、Tab、三种整页状态、触底自动接下一页")
    void artistPageFollowsSPlayer() throws IOException {
        String artist = read("ArtistPanel.java");
        assertTrue(artist.contains("new DetailHeader().artistStyle()"));
        assertTrue(artist.contains(".cover(avatar, true)"), "歌手的头像应该是圆的");
        assertTrue(artist.contains("header.tabs(this.tabs);"));
        assertTrue(artist.contains("new SPlayerTabs()"));
        // 切到「专辑」页头收起（SPlayer：watch(activeTab) → collapsed = true），搜索框禁用。
        assertTrue(artist.contains("this.header.forceCollapse(albums);"));
        assertTrue(artist.contains("this.search.setEnabled(!albums);"));
        // 加载 / 失败带重试 / 空，都走同一份状态控件，不再是一行字。
        String state = body(artist, "private void syncState()");
        assertTrue(state.contains("this.state.loading("));
        assertTrue(state.contains("this.state.error(PanelStateWidget.failureDetail(this.failure), this::retry);"));
        assertTrue(state.contains("this.state.empty(SPlayerIcons.MUSIC, \"暂无歌曲\")"));
        // 触底自动接下一页：在 super.onRender 之后判断，不再有手动的「加载更多」按钮。
        String render = body(artist, "public void onRender(double mouseX, double mouseY)");
        assertTrue(render.indexOf("super.onRender(mouseX, mouseY)") < render.indexOf("this.maybeLoadMore();"));
        String more = body(artist, "private void maybeLoadMore()");
        assertTrue(more.contains("if (!this.list.isScrolledToEnd()) return;"));
        assertTrue(more.contains("this.loadPage(this.page.songs.size(), false);"));
        assertFalse(artist.contains("MoreRow"), "歌手页又出现了手动的「加载更多」按钮");
        assertFalse(artist.contains("加载更多歌曲"));
        // 往后接一页只追加新行，不整表重建（否则滚动位置会被弹回顶部）。
        assertFalse(body(artist, "private void appendSongs(int fromIndex)").contains("getChildren().clear()"));
        // 专辑是网格而不是一列行（SPlayer CoverList：minSize 140、gap 20）。
        assertTrue(artist.contains("GRID_MIN_CARD = SPlayerStyle.px(140)"));
        assertTrue(artist.contains("GRID_GAP = SPlayerStyle.px(20)"));
        assertTrue(artist.contains("new AlbumCard("));
        assertFalse(artist.contains("AlbumRow"), "专辑又变回了纵向列表");
    }

    @Test
    @DisplayName("下拉菜单：是宿主的最后一个子控件，打开时盖住一切并吃掉点击")
    void dropdownMenuIsTheLastChildAndSwallowsClicks() throws IOException {
        String panel = read("PlaylistPanel.java");
        String init = body(panel, "public void onInit()");
        int menu = init.lastIndexOf("this.addChild(");
        assertTrue(init.substring(menu).startsWith("this.addChild(this.menu);"),
                "菜单必须是 onInit 里最后一个加进面板的控件：后加的画在上层、也先收到点击");
        // 建页之后才挂上来的控件（本地单的空状态）会排到它后面，所以每帧把它放回最后。
        assertTrue(body(panel, "public void onRender(double mouseX, double mouseY)")
                        .contains("if (this.menu != null) this.menu.toFront(this);"),
                "菜单不再每帧置顶：空状态会画在它上面");
        String menuSource = read("DropdownMenu.java");
        // 铺满宿主、打开时任何点击都不落到下面的控件上。
        assertTrue(menuSource.contains("this.setBounds(0, 0, this.getParentWidth(), this.getParentHeight());"));
        String click = body(menuSource, "public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton)");
        assertTrue(click.trim().endsWith("return true;"), "菜单开着时点击被放行了：会触发被它盖住的按钮");
        assertTrue(menuSource.contains("if (this.open && keyCode == Keyboard.KEY_ESCAPE) {"), "ESC 关不掉菜单");
        // 页面外面的点击（侧栏、底栏）到不了控件树，只能每帧看鼠标。
        assertTrue(menuSource.contains("private void watchOutsidePress("));
    }

    private static String read(String fileName) throws IOException {
        return new String(Files.readAllBytes(PANELS.resolve(fileName)), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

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
