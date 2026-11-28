package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 播放速度与输出信息两个入口的接线守卫。读源码，证明仓库当前这样写。 */
class PlaybackSpeedEntryStaticTest {

    private static final Path NCM = ProjectPaths.sharedJava().resolve(
            "com/muoniumplayer/core/screens/ncm");
    private static final Path PANELS = ProjectPaths.sharedJava().resolve(
            "com/muoniumplayer/core/screens/ncm/panels");

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("播放栏「…」菜单里有输出信息与播放速度两项")
    void trackMenuHasBothEntries() throws IOException {
        String menu = read(PANELS.resolve("TrackMenu.java"));
        assertTrue(menu.contains("\"输出信息\""), "播放栏菜单少了输出信息");
        assertTrue(menu.contains("openOutputInfo()"), "输出信息没接 openOutputInfo");
        assertTrue(menu.contains("\"播放速度\""), "播放栏菜单少了播放速度");
        assertTrue(menu.contains("openPlaybackSpeed()"), "播放速度没接 openPlaybackSpeed");
        // 两项都在播放栏专属那一段里（不出现在列表菜单）
        assertTrue(menu.indexOf("\"播放速度\"") < menu.indexOf("\"同名搜索\""),
                "播放速度应排在同名搜索之前");
    }

    @Test
    @DisplayName("时间下方有可点的速度小标签，点了打开速度对话框")
    void controlsBarShowsSpeedChip() throws IOException {
        String bar = read(PANELS.resolve("ControlsBar.java"));
        assertTrue(bar.contains("class SpeedChip"), "没有速度小标签控件");
        assertTrue(bar.contains("openPlaybackSpeed()"), "速度小标签没接 openPlaybackSpeed");
        assertTrue(bar.contains("speedChip.setHidden(!speedActive)"), "速度标签没有按速度是否非 1 显隐");
    }

    @Test
    @DisplayName("NCMScreen 挂了两个对话框：打开、渲染、ESC、点击分发")
    void screenWiresBothDialogs() throws IOException {
        String screen = read(NCM.resolve("NCMScreen.java"));
        assertTrue(screen.contains("public void openPlaybackSpeed()"), "没有打开播放速度的方法");
        assertTrue(screen.contains("public void openOutputInfo()"), "没有打开输出信息的方法");
        assertTrue(screen.contains("playbackSpeedOverlay = new PlaybackSpeedOverlay()"), "播放速度对话框没挂上");
        assertTrue(screen.contains("outputInfoOverlay = new OutputInfoOverlay()"), "输出信息对话框没挂上");
        // 渲染、ESC、点击分发三处都要有
        assertTrue(screen.contains("playbackSpeedOverlay.renderWidget"), "播放速度对话框没渲染");
        assertTrue(screen.contains("outputInfoOverlay.renderWidget"), "输出信息对话框没渲染");
        assertTrue(screen.contains("playbackSpeedOverlay.requestClose()"), "播放速度对话框没接 ESC");
        assertTrue(screen.contains("outputInfoOverlay.requestClose()"), "输出信息对话框没接 ESC");
        assertTrue(screen.contains("playbackSpeedOverlay.onMouseClickReceived"), "播放速度对话框没接点击");
        assertTrue(screen.contains("outputInfoOverlay.onMouseClickReceived"), "输出信息对话框没接点击");
    }

    /**
     * 两张名单必须登记这两个对话框。
     *
     * <p>只接「渲染 / ESC / 点击」是不够的：进度条与音量条是<b>原始鼠标轮询</b>，不走点击分发，
     * 它们只靠 {@code isModalOverlayActive()} 把拖动关掉。速度对话框的主交互就是按住拖滑块，
     * 没登记的话拖速度会同时拖动底下的进度条。</p>
     */
    @Test
    @DisplayName("两个对话框登记进了模态名单：进度条、音量条在它开着时不响应原始鼠标轮询")
    void dialogsAreRegisteredAsModal() throws IOException {
        String screen = read(NCM.resolve("NCMScreen.java"));
        for (String roster : new String[] {"public boolean isModalOverlayActive()", "private boolean effectsWorkbenchOwnsInput()"}) {
            String body = body(screen, roster);
            boolean wantsNull = roster.contains("effectsWorkbenchOwnsInput");
            for (String field : new String[] {"playbackSpeedOverlay", "outputInfoOverlay"}) {
                String expected = "this." + field + (wantsNull ? " == null" : " != null");
                assertTrue(body.contains(expected), roster + " 没登记 " + field);
            }
        }
    }

    /**
     * 宿主关闭时必须把对话框摘掉。登记进模态名单之后这一条从「无害」变成了「必须」：
     * 留着字段不清，{@code isModalOverlayActive()} 会跨一次打开永久为 true，进度条从此拖不动。
     */
    @Test
    @DisplayName("关闭播放器时收掉两个对话框，并把拖到一半的速度结算掉")
    void hostCloseRemovesDialogsAndSettlesDrag() throws IOException {
        String screen = read(NCM.resolve("NCMScreen.java"));
        String closed = body(screen, "public void onGuiClosed()");
        assertTrue(closed.contains("this.playbackSpeedOverlay.onHostClosed()"), "宿主关闭没结算速度对话框");
        assertTrue(closed.contains("this.playbackSpeedOverlay = null"), "宿主关闭没摘掉速度对话框");
        assertTrue(closed.contains("this.outputInfoOverlay = null"), "宿主关闭没摘掉输出信息对话框");
        // 结算必须发生在摘除之前：反过来的话 onHostClosed 作用在一个已经被丢掉引用的层上。
        assertTrue(closed.indexOf("this.playbackSpeedOverlay.onHostClosed()")
                < closed.indexOf("this.playbackSpeedOverlay = null"), "先结算、后摘除");

        String dialog = read(NCM.resolve("SPlayerDialog.java"));
        assertTrue(body(dialog, "public void onHostClosed()").contains("onCloseRequested()"),
                "宿主关闭也要走 onCloseRequested，拖动中的值不能因为换了一种关法就被丢掉");

        String speed = read(NCM.resolve("PlaybackSpeedOverlay.java"));
        String settle = body(speed, "protected void onCloseRequested()");
        assertTrue(settle.contains("PlaybackSpeed.setSpeed(this.localSpeed)"), "关闭时没结算速度滑块");
        assertTrue(settle.contains("PlaybackSpeed.setSemitones(this.localSemis)"), "关闭时没结算音调滑块");
    }

    /** 两张都是盖住整个播放器的对话框，叠着开会有两层遮罩，而点击只分发给排在前面的那一层。 */
    @Test
    @DisplayName("两个对话框互斥：换开之前先结算并摘掉另一张")
    void dialogsAreMutuallyExclusive() throws IOException {
        String screen = read(NCM.resolve("NCMScreen.java"));
        String openInfo = body(screen, "public void openOutputInfo()");
        assertTrue(openInfo.contains("this.playbackSpeedOverlay.onHostClosed()"), "开输出信息前没结算速度对话框");
        assertTrue(openInfo.contains("this.playbackSpeedOverlay = null"), "开输出信息前没摘掉速度对话框");
        String openSpeed = body(screen, "public void openPlaybackSpeed()");
        assertTrue(openSpeed.contains("this.outputInfoOverlay = null"), "开速度对话框前没摘掉输出信息");
    }

    /**
     * 界面线程只能走 JSyn 的命令队列。
     *
     * <p>{@code setRateNow} 是音频回调专用的直写：音频线程正在读那个端口时从别的线程写它不安全。
     * 同步关掉（磁带式）时用户拖速度滑块正好走这条分支。</p>
     */
    @Test
    @DisplayName("界面线程不直写音频线程的端口：非音频路径只用走命令队列的 rate()")
    void uiThreadNeverUsesAudioThreadPortWrite() throws IOException {
        Path music = ProjectPaths.sharedJava().resolve("com/muoniumplayer/core/ncm/music");
        String player = Files.readString(music.resolve("AudioPlayer.java"), StandardCharsets.UTF_8);
        String composed = body(player, "private void applyComposed(boolean immediate)");
        int immediateBranch = composed.indexOf("if (immediate) {");
        int queuedBranch = composed.indexOf("} else if (engine.pitchPreserved) {");
        int tapeBranch = composed.indexOf("} else {");
        assertTrue(immediateBranch >= 0 && queuedBranch > immediateBranch && tapeBranch > queuedBranch,
                "applyComposed 的三分支结构变了，这条守卫要跟着改");
        // 音频线程分支之后、不再有 immediate 判断的那两段里，不允许出现直写端口的调用。
        String queuedAndTape = composed.substring(queuedBranch);
        assertTrue(!queuedAndTape.contains("setRateNow("), "界面线程路径里出现了 setRateNow（音频线程专用直写）");
        assertTrue(!queuedAndTape.contains("setRateAndStretchNow("), "界面线程路径里出现了 setRateAndStretchNow（音频线程专用直写）");
        assertTrue(queuedAndTape.contains("deck.rate(engine.readRate)"), "界面线程的读头必须走命令队列的 rate()");

        // 音频线程分支必须仍然是直写：在那里排队会让曲线晚一块生效。
        String immediateOnly = composed.substring(immediateBranch, queuedBranch);
        assertTrue(immediateOnly.contains("deck.setRateAndStretchNow(engine.readRate, engine.stretch)"),
                "音频线程分支必须直写端口");

        // AUTOMIX（用户值为默认）必须走原路径：一首没在变速的歌不能因为对不上拍就走调。
        assertTrue(composed.contains("PlaybackSpeedMath.composeForMix("), "交接曲线没走 composeForMix");
        assertTrue(composed.contains("boolean userActive = !PlaybackSpeedMath.isIdentity("),
                "没按「用户值是不是默认」来选合成入口");
        // 选入口的那个三元表达式：条件是 userActive，「走原路径」的那一支必须是 composeForMix。
        int choose = composed.indexOf("? PlaybackSpeedMath.compose(");
        int mixCall = composed.indexOf(": PlaybackSpeedMath.composeForMix(");
        assertTrue(choose >= 0 && mixCall > choose, "三元表达式里 composeForMix 必须是「用户值为默认」的那一支");
    }

    /** 播放条的速度标签只看速度本身：只调了音调时不出一枚写着「1x」的标签。 */
    @Test
    @DisplayName("播放条速度标签只看速度，不看音调")
    void speedChipOnlyLooksAtSpeed() throws IOException {
        String bar = read(PANELS.resolve("ControlsBar.java"));
        // 这是一行语句而不是带花括号的方法，不能用 body()；直接钉这一行赋值。
        String line = "boolean speedActive = timeFits && !PlaybackSpeedMath.isNaturalSpeed(PlaybackSpeed.speed());";
        assertTrue(bar.contains(line), "速度标签的显隐要只看速度（SPlayer 的 isSpeedActive = speed !== 1.0）");
        int at = bar.indexOf(line);
        assertTrue(at >= 0 && !bar.substring(at, at + line.length()).contains("isIdentity()"),
                "速度标签的显隐不该看音调：只调音调时会出「1x」");
    }

    /** 音高只能近似时，对话框要说清楚实际落在哪——不说的话用户选「降 12」听到别的，只能以为功能坏了。 */
    @Test
    @DisplayName("音高只能近似时，速度对话框说明实际音调")
    void dialogExplainsApproximatedPitch() throws IOException {
        String speed = read(NCM.resolve("PlaybackSpeedOverlay.java"));
        String approx = body(speed, "private Integer approximatedSemis()");
        assertTrue(approx.contains("engine.pitchApproximated"), "没按 pitchApproximated 判定");
        assertTrue(approx.contains("PlaybackSpeedMath.ratioToSemitones(engine.pitchRatio)"), "没把实际音高换算成半音");
        // 高度与绘制都要带上这一行，否则说明会压到重置按钮上。
        assertTrue(body(speed, "protected double measureHeight()").contains("approximatedSemis()"), "高度没算上说明行");
        assertTrue(speed.contains("实际音调 "), "对话框里没有说明文字");
    }

    /**
     * 播放栏下拉菜单浮在内容区上方，而 {@code dispatchClick} 对 basePanel / currentPanel /
     * controlsBar 是三段独立派发、没有消费跟踪：菜单开着时同一次点击会先落到菜单下面的歌曲行、
     * 再落到菜单条目上，动作双发。必须在面板树之前前置消费（与搜索联想、顶栏菜单同一模式）。
     */
    @Test
    @DisplayName("播放栏菜单开着时整颗消费点击，不穿透到内容行")
    void playerBarMenuConsumesClicksWhileOpen() throws IOException {
        String bar = read(PANELS.resolve("ControlsBar.java"));
        String consume = body(bar, "public boolean consumeOpenMenuClick(");
        assertTrue(consume.contains("!menu.isOpen()"), "菜单没开时必须直接放行");
        assertTrue(consume.contains("menu.onMouseClicked(mouseX - menu.getX(), mouseY - menu.getY(), mouseButton)"),
                "开着时要把点击转发给菜单（相对坐标与组件树同一口径）");

        String screen = read(NCM.resolve("NCMScreen.java"));
        String dispatch = body(screen, "private void dispatchClick(double mouseX");
        int menu = dispatch.indexOf("consumeOpenMenuClick(mouseX, mouseY, mouseButton)");
        int base = dispatch.indexOf("this.basePanel.onMouseClickReceived(mouseX, mouseY, mouseButton)");
        assertTrue(menu >= 0, "派发链没有前置消费播放栏菜单");
        assertTrue(base >= 0 && menu < base, "播放栏菜单必须在 basePanel/currentPanel 派发之前消费");
    }

    /**
     * 对话框内容用宿主相对坐标书写，绘制前必须把画布平移到宿主原点，否则内容整体偏移一个
     * 宿主原点——容器画在 hostX+dialogX、内容却在 dialogX，「标题压着容器左沿」就是这条缝。
     */
    @Test
    @DisplayName("对话框内容在宿主原点的画布平移里绘制")
    void dialogContentDrawsInsideHostTranslate() throws IOException {
        String dialog = read(NCM.resolve("SPlayerDialog.java"));
        String render = body(dialog, "public void onRender(double mouseX, double mouseY)");
        assertTrue(render.contains("SkijaGfx.translate(hostX, hostY)"), "渲染内容前没有平移到宿主原点");
        assertTrue(render.contains("SkijaGfx.translate(-hostX, -hostY)"), "平移没有回退（会带偏后续绘制）");
        assertTrue(render.indexOf("SkijaGfx.translate(hostX, hostY)")
                < render.indexOf("renderDialog(now, alpha)"), "平移必须包住 renderDialog");
    }

    private static String body(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "找不到方法: " + signature);
        int open = source.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return source.substring(open + 1, i);
        }
        throw new AssertionError("方法体没有闭合: " + signature);
    }
}
