package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「首次打开播放器会卡一下」的预热链路离线契约测试。
 *
 * <p>本测试保护类加载/首次构造、冷图标解码上传和主页回调错峰的源码契约；这些是候选成本，
 * 不能单凭测试认定本次实机卡顿根因。预热把部分工作挪进 HUD 空闲期，
 * 而「预热不得提前请求推荐或同步解码」是这整条链路的安全前提。
 * 一旦有人往里加了网络请求或同步解码，受害的不只是帧率，还有本来不该发生的流量。
 * 渲染类一加载就要 GL 上下文，跑不起来，所以按本项目惯例钉源码契约。</p>
 */
class FirstOpenPrewarmStaticTest {

    private static final Path HOME = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "HomePanel.java"));
    private static final Path ICONS = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "PlayerIconAssets.java"));
    private static final Path LOADER = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "rendering", "texture", "IconTextureLoader.java"));
    private static final Path SCREEN = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "NCMScreen.java"));

    @Test
    @DisplayName("主页预热走固定结果页分支，不发任何网络请求且自身容错")
    void homePanelPrewarmIsSideEffectFree() throws IOException {
        String body = read(HOME);
        String prewarm = between(body, "public static void prewarm()", "private static String welcomeTextFor");
        assertTrue(prewarm.contains("new HomePanel(") && prewarm.contains(".onInit()"),
                "预热没有真的构造并初始化主页实例：类加载与控件构造仍然落在首开第一帧");
        assertTrue(prewarm.contains(".layoutPlaceholder("),
                "预热漏了占位转子：冷缓存首开最先看到的就是它，PanelLoadingWidget 是首开才加载的类");
        assertTrue(prewarm.contains("catch (Throwable"),
                "预热没有整体容错：HUD 帧里的异常会顺着 prewarmLayout 影响游戏本体");
        for (String forbidden : new String[]{"loadRecommendations", "HomeRecommendations.subscribe", "loadNeteaseHome", "loadQQHome", "loadKuGouHome",
                "loadQishuiHome", "loadBilibiliHome", "CloudMusicApi", "runAsync", "downloadTexture"}) {
            assertTrue(!prewarm.contains(forbidden),
                    "预热里出现了 " + forbidden + "：预热每局自动执行一次，任何网络副作用都不允许");
        }
    }

    @Test
    @DisplayName("onInit 的固定结果页分支仍然先 return——预热的无网络保证依赖这个结构")
    void homePanelFixedBranchStaysNetworkFree() throws IOException {
        String body = read(HOME);
        String onInit = between(body, "public void onInit()", "public static void prewarm()");
        int fixed = onInit.indexOf("fixedPlaylists != null");
        assertTrue(fixed >= 0, "onInit 找不到固定结果页分支");
        int firstDispatch = indexOfAny(onInit, "loadRecommendations()", "loadQQHome()", "loadKuGouHome()", "loadNeteaseHome()");
        assertTrue(firstDispatch >= 0 && onInit.indexOf("return;", fixed) >= 0 && onInit.indexOf("return;", fixed) < firstDispatch,
                "固定结果页分支不再提前 return：prewarm 会顺着推荐加载发出网络请求");
    }

    @Test
    @DisplayName("图标预热在后台线程解码、限额队列上传，失败只放弃收益")
    void iconPrewarmStaysOffTheRenderThread() throws IOException {
        String body = read(ICONS);
        String prewarm = between(body, "public static void prewarm()", "private static void prewarmIcon");
        for (String icon : new String[]{"FAVORITE", "PLAYLIST", "HISTORY", "PERSONAL_FM",
                "PLAY_MODE_SEQUENTIAL", "PLAY_MODE_RANDOM", "PLAY_MODE_SINGLE_LOOP"}) {
            assertTrue(prewarm.contains("prewarmIcon(" + icon + ")"),
                    "prewarmIcon(" + icon + ") 没被调用：这枚图标仍会走首帧同步解码");
        }
        assertTrue(body.contains("IconTextureLoader.requestLoad(icon)"));
        String worker = read(LOADER);
        assertTrue(worker.contains("MultiThreadingUtil.runAsync"),
                "图标预热没有走后台线程：jar 读取 + ImageIO 解码又回到了渲染线程");
        assertTrue(worker.contains("Textures.loadTextureAsyncly"),
                "预热没有走限额上传队列：一批解码完的图标可以吃满一整帧");
        assertTrue(!worker.contains("new DynamicTexture("),
                "预热里出现了同步构造 DynamicTexture 的写法：这正是要把渲染线程解放出来的那件事");
        assertTrue(worker.contains("PENDING_PREWARM.remove"),
                "失败没有解除排队闸门：一张缺失的图标会永远占着去重位，后续重试全部失效");
        assertTrue(worker.contains("catch (Throwable"),
                "单张图标失败没有容错：缺一张资源会中断其余图标的预热");
    }

    @Test
    @DisplayName("两段预热都挂在 prewarmLayout 里，且保持一次性闸门")
    void screenPrewarmWiresBothStages() throws IOException {
        String body = read(SCREEN);
        String prewarm = between(body, "public static void prewarmLayout()", "public void checkDirty()");
        assertTrue(prewarm.contains("if (layoutPrewarmed) return;"),
                "一次性闸门没了：每帧 HUD 都会重复整套预热");
        assertTrue(prewarm.contains("HomePanel.prewarm();") && prewarm.contains("PlayerIconAssets.prewarm();"),
                "prewarmLayout 没有同时接入主页预热与图标预热");
        assertTrue(prewarm.contains("screen.layoutSurface();") && prewarm.contains("screen.layoutNavigation();")
                        && prewarm.contains("screen.layoutControls();") && prewarm.contains("screen.layoutQueue();"),
                "基础预热必须分阶段，不能在一个 HUD 帧重建整棵树");
        assertTrue(prewarm.indexOf("screen.layoutQueue();") < prewarm.indexOf("HomePanel.prewarm();"),
                "主页预热只能在基础树准备后进行");
        assertTrue(prewarm.indexOf("++prewarmStage;") > prewarm.indexOf("PlayerIconAssets.prewarm();"),
                "阶段必须成功执行后才标记完成");
    }

    @Test
    @DisplayName("预热清单里的七张图标都必须真实存在于打包资源")
    void prewarmedIconsExistInResources() {
        for (String icon : new String[]{"favorite", "playlist", "history", "personal-fm",
                "play-mode-sequential", "play-mode-random", "play-mode-single-loop"}) {
            Path png = ProjectPaths.resourceFile(Paths.get(
                    "muonium", "textures", "player", "icons", icon + ".png"));
            assertTrue(Files.exists(png), "图标资源缺失：" + png
                    + "——预热会静默失败，控件每帧退字体兜底（正是类注释里钉过的那类回归）");
        }
    }

    @Test
    @DisplayName("首开早于预热时图标按需异步加载，渲染不触发同步 PNG 兜底")
    void coldIconRenderRequestsBackgroundLoadBeforeBinding() throws IOException {
        String widget = read(ProjectPaths.sourceFile(Paths.get(
                "com", "muoniumplayer", "core", "rendering", "ui", "widgets", "ThemedTextureIconWidget.java")));
        String render = widget.substring(widget.indexOf("public void onRender("));
        assertTrue(render.contains("manager.getTexture(iconLocation)"));
        assertTrue(render.indexOf("manager.getTexture(iconLocation)") < render.indexOf("manager.bindTexture(iconLocation)"));
        assertTrue(render.contains("if (texture == null)") && render.contains("IconTextureLoader.requestLoad(iconLocation)"));
        assertTrue(render.contains("drawFallback(fallbackFont, fallbackIconSupplier)"));
        assertTrue(read(LOADER).contains("RETRY_AFTER"), "缺失资源必须节流，不能每帧重排后台任务");
    }

    @Test
    void firstVisibleFrameDoesNotConsumeInitializationTime() {
        PlayerIslandTransition.FrameClock clock = new PlayerIslandTransition.FrameClock();
        org.junit.jupiter.api.Assertions.assertEquals(0.0, clock.step(5_000_000_000L, 880.0 / 3.0));
        org.junit.jupiter.api.Assertions.assertEquals(8.0, clock.step(5_008_000_000L, 880.0 / 3.0));
        clock.reset();
        org.junit.jupiter.api.Assertions.assertEquals(0.0, clock.step(9_000_000_000L, 650.0 / 3.0));
    }

    @Test
    void normalFramesKeepRealTimeAndLongInterruptionsHaveNoCatchUpDebt() {
        for (double duration : new double[]{880.0 / .3, 880.0, 880.0 / 3.0, 650.0 / 3.0, 88.0}) {
            PlayerIslandTransition.FrameClock clock = new PlayerIslandTransition.FrameClock();
            long now = 1_000_000_000L;
            clock.step(now, duration);
            now += 33_333_333L;
            org.junit.jupiter.api.Assertions.assertEquals(33.333333, clock.step(now, duration), 1e-8,
                    "正常30Hz不能按时长/12强制减速");
            now += 300_000_000L;
            double recovery = clock.step(now, duration);
            assertTrue(recovery <= 1000.0 / 30.0 && recovery / duration <= .25 + 1e-10,
                    "严重阻塞不应吃完整个新转场");
            now += 8_000_000L;
            org.junit.jupiter.api.Assertions.assertEquals(8.0, clock.step(now, duration),
                    "阻塞超额必须丢弃，不能积压到下一帧");
        }
    }

    @Test
    void settleGraceObservesEveryFrameAndWaitsForMaterialHandoff() throws IOException {
        String screen = read(SCREEN);
        String check = between(screen, "public void checkDirty()", "private static boolean settleGraceElapsed()");
        assertTrue(check.indexOf("boolean settled = settleGraceElapsed();")
                < check.indexOf("if ((this.dirty || libraryDirty) &&"), "没有 dirty 或库变更的动画帧也必须复位落定时间");
        String grace = between(screen, "private static boolean settleGraceElapsed()", "public void onGuiClosed()");
        assertTrue(grace.contains("settledAtNanos = 0L") && grace.contains("System.nanoTime()"));
        assertTrue(grace.contains("surfaceHandoff() >= 0.999"));
        String transition = read(SCREEN.resolveSibling("PlayerIslandTransition.java"));
        String handoff = between(transition, "private static void advanceSurfaceHandoff(", "public static double surfaceHandoff()");
        assertTrue(!handoff.contains("System.nanoTime()"), "材质交接必须复用同帧 delta");
    }

    private static int indexOfAny(String source, String... needles) {
        int best = -1;
        for (String needle : needles) {
            int at = source.indexOf(needle);
            if (at >= 0 && (best < 0 || at < best)) {
                best = at;
            }
        }
        return best;
    }

    private static String between(final String source, final String from, final String until) {
        return between(source, from, until, true);
    }

    /** {@code requireEnd=false} 用于「到文件里下一个方法声明为止」的截取，终点可以不存在。 */
    private static String between(final String source, final String from, final String until,
                                  boolean requireEnd) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, "找不到起点 " + from);
        int end = source.indexOf(until, start + from.length());
        assertTrue(!requireEnd || end > start, "找不到终点 " + until);
        return end > start ? source.substring(start, end) : source.substring(start);
    }

    /** 读源码并<b>剥掉注释</b>：实现自己的注释里就写着被禁的写法，不剥会自己把自己钉红。 */
    private static String read(final Path path) throws IOException {
        String source = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//[^\n]*", "");
    }
}
