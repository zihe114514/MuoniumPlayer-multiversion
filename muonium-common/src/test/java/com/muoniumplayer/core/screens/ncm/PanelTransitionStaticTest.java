package com.muoniumplayer.core.screens.ncm;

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

/** 单一布局的换页、封面接力与首屏入场契约。 */
class PanelTransitionStaticTest {

    private static final Path JAVA = ProjectPaths.sharedJava();
    private static final Path NCM = JAVA.resolve(Paths.get("com", "muoniumplayer", "core", "screens", "ncm"));
    private static final Path PANELS = NCM.resolve("panels");

    private static String transitionRegion(String screen) {
        int start = screen.indexOf("this.splayerRouteTransition.step(");
        int end = screen.indexOf("if (this.playQueuePanel != null && this.playQueuePanel.isVisible())", start);
        assertTrue(start >= 0 && end > start);
        return screen.substring(start, end);
    }

    @Test
    void routeClockAndClipsFollowTheContentViewport() throws IOException {
        String screen = read(NCM.resolve("NCMScreen.java"));
        String region = transitionRegion(screen);
        assertTrue(region.contains("step(Math.min(40.0, SPlayerStyle.frameMillis()), HudConfig.playerUiSwitchSpeed)"));
        assertTrue(region.contains("consumeCompletedLeave()"));
        assertTrue(region.contains("this.prevAnimatingPanel.renderWidget(-1000000.0, -1000000.0, 0)"));
        assertTrue(region.contains("if (oldAlpha > PANEL_OLD_PAGE_RENDER_CUTOFF)"));
        assertTrue(screen.contains("this.pendingNavigationBackward = true"));
        String viewport = body(screen, "private void renderCurrentPanelViewport(");
        for (String section : new String[]{region, viewport}) {
            assertTrue(section.contains("StencilClipManager.beginClip(() -> Rect.draw(this.currentPanelBg.getX()"));
            assertTrue(section.contains("StencilClipManager.endClip();"));
        }
    }

    @Test
    void interruptedNavigationContinuesWhereItWas() throws IOException {
        String screen = read(NCM.resolve("NCMScreen.java"));
        String switchBody = body(screen, "private void innerSetCurrentPanel(NCMPanel panel, boolean shouldCallInit)");
        assertTrue(switchBody.contains("this.currentPanel.getAlpha()"));
        assertTrue(switchBody.contains("this.splayerRouteTransition.begin(true, this.prevAnimatingPanelAlpha, false, false)"));
        assertTrue(switchBody.contains("this.splayerRouteTransition.begin(false, 0f, soloFade, PlaylistCoverHero.isActive())"));
        assertTrue(switchBody.contains("this.prevAnimatingPanel = null"));
        SPlayerRouteTransition route = new SPlayerRouteTransition();
        route.begin(true, .65f, false, false);
        route.step(30, 3);
        float before = route.oldAlpha();
        assertTrue(before > 0 && before < .65f);
        route.begin(true, 1, false, false);
        assertTrue(route.oldAlpha() == before && route.newAlpha() == 0f);
        route.begin(true, 1, true, false);
        assertTrue(!route.isLeaving() && route.oldAlpha() == 0f);
        route.begin(true, .01f, false, false);
        assertTrue(!route.isLeaving());
    }
    @Test
    @DisplayName("封面接力双向：去程点名落点面板，回程按歌单认领卡片，没人认领就整趟收手")
    void coverHeroRelayRunsBothWaysOnTheNavigationClock() throws IOException {
        String screen = read(NCM.resolve("NCMScreen.java"));
        String home = read(PANELS.resolve("PlaylistWidget.java"));
        String playlist = read(PANELS.resolve("PlaylistPanel.java"));
        String heroSource = read(NCM.resolve("PlaylistCoverHero.java"));

        // 去程：起点必须在换页之前交出（那一刻卡片还在自己的位置上），落点则当场点名。
        String click = body(home, "this.setOnClickCallback((relativeX, relativeY, mouseButton) -> {");
        int begin = click.indexOf("PlaylistCoverHero.begin(");
        int navigate = click.indexOf("setCurrentPanel(");
        assertTrue(begin >= 0 && navigate > begin,
                "去程的起点必须在 setCurrentPanel 之前交出，否则矩形是上一帧的");
        assertTrue(click.substring(begin, navigate).contains("begin(this, panel, playList"),
                "去程的落点没有被点名：让先回报的一方算赢，上一页的卡片会抢下落点");

        // 回程：起点是详情页那张大封面，落点还没排版，只能按歌单身份认领。
        assertTrue(body(playlist, "public void handCoverBack()").contains("begin(this, null, this.playList"),
                "回程必须把落点留空、用歌单身份认领，否则永远等不到落点");
        assertTrue(body(screen, "private void handCoverBackIfNeeded(NCMPanel from)")
                        .contains("from instanceof PlaylistPanel && this.currentPanel instanceof HomePanel"),
                "回程只在「详情页 → 主页」这一趟才交起点，别的组合没有落点可飞");

        // 两侧都要每帧回报落点、并在飞行期间让出自己的封面。
        assertTrue(playlist.contains("PlaylistCoverHero.setTarget(this, this.playList"),
                "详情页不再回报落点，飞行封面会朝上一个位置飞去");
        assertTrue(home.contains("PlaylistCoverHero.setTarget(this, this.playList"),
                "主页卡片不再回报落点，回程就没有人认领");
        for (String panelFile : new String[]{"PlaylistWidget.java", "PlaylistPanel.java"}) {
            String source = read(PANELS.resolve(panelFile));
            assertTrue(source.contains("PlaylistCoverHero.coversYield(this) ? null"),
                    panelFile + " 不再用「纹理供给换成 null」让位");
        }

        // 起点那一侧自己不许认领落点，否则飞出去的那张封面会把自己当成落点。
        assertTrue(heroSource.contains("owner == sourceOwner"),
                "setTarget 没排除起点：飞行封面会朝自己飞去");
        // 一帧都没人认领就收手 —— 起点已经让位了，再留着就是一个透明的洞。
        assertTrue(heroSource.contains("if (!hasTarget)") && heroSource.contains("if (eased >= 1.0)"),
                "没有落点时接力没有立刻收手，起点那侧会留下一个空洞");
        assertTrue(heroSource.contains("double m = Math.min(1.0, Math.max(0.0, eased));"),
                "进度已经由页面缓动过，绘制层再次缓动会让封面在前几帧跳到终点");
        assertFalse(heroSource.contains("getFrameDeltaTime"),
                "接力自己起了一条时钟：它必须和换页同源，否则落地时对不上");
        assertTrue(transitionRegion(screen).contains("PlaylistCoverHero.render(heroProgress)"),
                "飞行封面没有跟着转场进度走，它和落点会差一帧");
        assertTrue(transitionRegion(screen).indexOf("this.renderCurrentPanelViewport(")
                < transitionRegion(screen).indexOf("PlaylistCoverHero.render"), "飞行封面没有压在两页之上");
    }

    @Test
    @DisplayName("首屏可见条目依次入场，滚动和复用不重复排队")
    void entranceRevealsOnFirstRenderNotAtBuildTime() throws IOException {
        String entrance = read(PANELS.resolve("PanelItemEntrance.java"));
        assertTrue(entrance.contains("1.0 - Math.pow(1.0 - progress, 3.0)"),
                "进场曲线不再是三次缓出：线性收尾会「啪」地停住");
        assertTrue(entrance.contains("DROP_DISTANCE") && !entrance.contains(".scale("),
                "入场保留平移，字号保持稳定");

        // 首批错峰有上限，后续滚入的行直接可用。
        assertTrue(entrance.contains("class RevealQueue"), "错峰发号器不见了");
        assertTrue(entrance.contains("if (this.revealedThisFrame > 0) this.firstBatch = false"),
                "首屏那一档必须只给第一批，否则滚进来的行会先空 90ms");
        assertTrue(entrance.contains("Math.min(batchCount++, 8)"),
                "错峰没有上限，长列表会永远在排队");

        // 行自己等第一次被渲染才起算。
        for (String panelFile : new String[]{"MusicWidget.java", "PlaylistWidget.java"}) {
            String source = read(PANELS.resolve(panelFile));
            assertTrue(source.contains("entrance.isStarted()") && source.contains("nextDelayMillis()"),
                    panelFile + " 不再在第一次被渲染时起算进场");
        }

        // 面板每帧开头把头一批重新计数：onRender 跑在子控件之前。
        assertTrue(read(PANELS.resolve("PlaylistPanel.java")).contains("revealQueue.beginFrame()"),
                "歌单页不再每帧重排错峰号");
        assertTrue(read(PANELS.resolve("HomePanel.java")).contains("revealQueue.beginFrame()"),
                "主页不再每帧重排错峰号");

        // 整套机制的前提：ScrollPanel 不渲染视口外的行。它要是改成全都渲染，
        // 「第一次被渲染」就不再等于「滚进视口」，这里会先红给你看。
        String scroll = read(ProjectPaths.sourceFile(Paths.get("com", "muoniumplayer", "core", "rendering",
                "ui", "container", "ScrollPanel.java")));
        String cull = body(scroll, "protected boolean shouldRenderChildren(AbstractWidget<?> child");
        assertTrue(cull.contains("return false"), "ScrollPanel 不再跳过视口外的行，滚动进场会失效");
    }

    @Test
    @DisplayName("起落点必须完整落在裁剪自己的视口里：卡片滚出一半就不飞，别把封面漏到页眉上")
    void relayRefusesEndpointsOutsideTheirClipViewport() throws IOException {
        String hero = read(NCM.resolve("PlaylistCoverHero.java"));
        String home = read(PANELS.resolve("PlaylistWidget.java"));
        String playlist = read(PANELS.resolve("PlaylistPanel.java"));

        // 闸门装在接力内部，不装在调用点：卡片这一侧的矩形是绝对坐标，ScrollPanel 的裁剪对它
        // 毫无影响 —— 半张卡片滚出视口时，接力照那个矩形起飞，就会画出一条盖住页眉、被内容区
        // 上沿齐根切平的巨型封面。
        assertTrue(body(hero, "public static void begin(").contains("fullyInside(viewport"),
                "begin 不再检查起点是否完整可见，滚出一半的卡片还会起飞");
        assertTrue(body(hero, "public static void setTarget(").contains("fullyInside(viewport"),
                "setTarget 不再检查落点：回程会把封面飞回一张半出视口的卡片上");

        // 判据落在接力内部，所以「谁被什么裁住」必须由调用点交进来。
        assertTrue(call(home, "PlaylistCoverHero.begin(").contains("getParent()"),
                "主页卡片没把网格交给接力，去程的可见性检查形同虚设");
        assertTrue(call(home, "PlaylistCoverHero.setTarget(").contains("getParent()"),
                "主页卡片回报落点时没带视口，回程的可见性检查形同虚设");
        // getParent() 就是那块网格 —— 卡片是直接被 add 进 ScrollPanel 的。
        // 卡片改成按帧分批挂上去之后，调用点从字面的 scrollPanel.addChild(card) 变成
        // 「待建队列 + cardsPanel.addChild(batch)」，所以这里钉的是那条实质约束：
        // 承接这批卡片的容器必须就是那块网格本身（HomePanel#buildPendingCards）。
        assertTrue(read(PANELS.resolve("HomePanel.java")).contains("this.cardsPanel.addChild(batch)"),
                "卡片不再被挂到网格上，getParent() 已经不是裁剪它的那层视口了");
        assertTrue(read(PANELS.resolve("HomePanel.java")).contains("this.cardsPanel = scrollPanel;"),
                "分批构建的落点必须就是那块 ScrollPanel，否则接力拿到的视口是错的");

        // 不被任何视口裁的那一侧（详情页大封面直接挂在面板上）必须照飞不误。
        assertTrue(hero.contains("if (viewport == null) return true"),
                "视口为空不再等于「不受裁剪」，详情页那趟接力会被自己判死");
        assertTrue(call(playlist, "PlaylistCoverHero.setTarget(").endsWith(", null"),
                "详情页回报落点时没显式传空视口");
        assertTrue(call(playlist, "PlaylistCoverHero.begin(").endsWith(", null"),
                "详情页交起点时没显式传空视口");
        // 悬停时封面会向四周胀出一点，那点溢出是设计如此，不该把接力判死。
        assertTrue(hero.contains("VISIBILITY_TOLERANCE"),
                "可见性判据没有容差了：悬停胀出的半个像素会把接力判死");
    }

    @Test
    @DisplayName("SPlayer 路由转场走 out-in 纵向淡切换，封面接力直传 hero 进度")
    void splayerLayoutUsesOutInFadeWithoutHorizontalSlide() throws IOException {
        String screen = read(NCM.resolve("NCMScreen.java"));
        String splayerBranch = transitionRegion(screen);
        assertTrue(splayerBranch.contains("this.splayerRouteTransition.step("),
                "SPlayer 路由未使用 SPlayerRouteTransition 状态机");
        assertTrue(splayerBranch.contains("this.splayerRouteTransition.isLeaving()"),
                "SPlayer 路由未严格按 out-in 顺序渲染离场/进场阶段");
        assertTrue(screen.contains("this.splayerRouteTransition.enterOffset(this.panelTransitionBackward)")
                && splayerBranch.contains("this.splayerRouteTransition.leaveOffset()"));
        assertFalse(screen.contains("double translateX"));
        assertFalse(splayerBranch.contains("slideDistance"),
                "SPlayer 路由不应出现 Classic 的横向 slideDistance 推拉");
        assertTrue(splayerBranch.contains("PlaylistCoverHero.render(heroProgress)"),
                "SPlayer 封面接力应接收 coverEased 进度");
    }

    /** 从调用点取到语句结尾，用来看实参 —— 只看「有没有出现」会被后面的注释糊过去。 */
    private static String call(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "源码里找不到调用: " + signature);
        int end = source.indexOf(");", start);
        assertTrue(end > start, "调用没有闭合: " + signature);
        return source.substring(start, end);
    }

    private static String body(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "源码里找不到: " + signature);
        int open = source.indexOf('{', start);
        assertTrue(open > start, "签名后面没有方法体: " + signature);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return source.substring(open, i + 1);
            }
        }
        throw new AssertionError("方法体没有闭合: " + signature);
    }

    private static String read(Path path) throws IOException {
        assertTrue(Files.isRegularFile(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
