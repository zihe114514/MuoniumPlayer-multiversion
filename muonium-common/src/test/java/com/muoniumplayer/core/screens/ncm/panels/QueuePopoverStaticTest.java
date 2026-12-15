package com.muoniumplayer.core.screens.ncm.panels;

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
 * SPlayer 风格「播放列表」弹层的离线契约测试。
 *
 * <p>弹层只是一层壳：底板、表头与三颗圆形按钮是它自己的，行、拖动与房间模式仍是
 * {@code PlayQueuePanel} 的。这些类一加载就要建 GL 上下文，跑不起来，所以按本项目静态测试的
 * 惯例钉源码契约，防的是四件最容易悄悄回归的事：</p>
 *
 * <ul>
 *   <li>清空绕过确认框直接清——那一下不可撤销；</li>
 *   <li>确认之后只清了本地、漏了房间（或反过来）——房间里那颗按钮会变成「按了没反应」；</li>
 *   <li>队列为空时定位/清空还能点——点下去什么都不发生，读起来像卡住了；</li>
 *   <li>弹层贴成 PLATE 那一档玻璃——它浮在我们自己画的内容区之上，贴真背景会变成透着晴天的窗。</li>
 * </ul>
 */
class QueuePopoverStaticTest {

    private static final Path POPOVER = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "QueuePopover.java"));
    private static final Path PANEL = ProjectPaths.sourceFile(Paths.get(
            "com", "muoniumplayer", "core", "screens", "ncm", "panels", "PlayQueuePanel.java"));

    @Test
    @DisplayName("清空先过确认框，确认之后本地与房间两条路径都在")
    void clearAsksFirstAndClearsBothModes() throws IOException {
        String popover = read(POPOVER);
        // 按钮那一路只负责开确认框：不许在点击回调里直接清。
        String click = between(popover, "this.clear.setOnClickCallback", "this.clear.setTooltip");
        assertTrue(click.contains("this.requestClear()"), "清空按钮没有走确认入口");
        assertFalse(click.contains("CloudMusic.clearQueuedNextSongs") || click.contains(".clear()"),
                "清空按钮直接清了：这一下不可撤销，必须先过确认框");

        String request = between(popover, "private void requestClear()", "public boolean isOpen()");
        assertTrue(request.contains("NCMScreen.getInstance().openConfirmation("),
                "没有开确认框");
        assertTrue(request.contains("CLEAR_TITLE, CLEAR_MESSAGE, \"确认\""),
                "确认框的标题、正文或按钮文字没有接到那两条文案上");
        // 文案本身与 SPlayer 的 zh-CN 逐字对应：playlist.clearConfirmTitle / clearConfirmContent / common.confirm。
        assertTrue(popover.contains("CLEAR_TITLE = \"清空播放列表\""), "确认框标题变了");
        assertTrue(popover.contains("CLEAR_MESSAGE = \"确认清空全部播放列表吗？此操作不可撤销！\""), "确认框正文变了");
        // 确认框的「确认」才落到真正清空的那一步。
        assertTrue(request.contains("this.content::clearConfirmed"),
                "确认之后没有接到真正清空的那一步");

        // 真正清空的那一步：房间与本地两条路径都在，房间在前（进房后本地段永远为空）。
        String panel = read(PANEL);
        String confirmed = between(panel, "void clearConfirmed()", "public int getItemCount()");
        assertTrue(confirmed.contains("this.room.clear()") && confirmed.contains("CloudMusic.clearQueuedNextSongs()"),
                "确认之后只清了一种模式：房间里那颗按钮会变成「按了没反应」");
        assertTrue(confirmed.indexOf("this.room.clear()") < confirmed.indexOf("CloudMusic.clearQueuedNextSongs()"),
                "本地路径排在了房间前面：进房后清的会是永远为空的本地段");
        assertTrue(confirmed.contains("this.cancelDrag()"),
                "清空之前没有松手：拖到一半清空，松手会按旧下标再搬一次");
    }

    @Test
    @DisplayName("队列为空时定位与清空都禁用")
    void locateAndClearAreDisabledWhileEmpty() throws IOException {
        String popover = read(POPOVER);
        String locate = between(popover, "this.locate = SPlayerButton.icon", "this.locate.setOnClickCallback");
        assertTrue(locate.contains(".disabled(() -> this.content.getItemCount() == 0)"),
                "空队列时定位按钮还能点：待播段里没有「当前播放项」，空的时候它无处可去");
        String clear = between(popover, "this.clear = SPlayerButton.icon", "this.clear.setOnClickCallback");
        assertTrue(clear.contains(".disabled(() -> !this.canClear())"),
                "清空按钮没有接禁用条件");
        String canClear = between(popover, "private boolean canClear()", "private void requestClear()");
        assertTrue(canClear.contains("this.content.getItemCount() > 0") && canClear.contains("this.content.canClearForEmbed()"),
                "清空的禁用判据少了「队列为空」或「房间里没有控制权」中的一条");

        // 点击回调里再查一次：禁用是画出来的状态，回调这一关不能只靠它。
        String click = between(popover, "this.clear.setOnClickCallback", "this.clear.setTooltip");
        assertTrue(click.contains("!this.canClear()"), "清空的点击回调没有复核对禁用条件");
    }

    @Test
    @DisplayName("弹层是浮在内容区之上的那一档玻璃（SHEET），不是 PLATE")
    void popoverIsASheetNotAPlate() throws IOException {
        String popover = read(POPOVER);
        assertTrue(popover.contains("this.surface.setGlassSheet(GlassLook.Surface.PLAYER);"),
                "弹层没接 SHEET 玻璃：它还是盖在内容区上的一块实心板");
        assertFalse(popover.contains("setGlassPlate"),
                "弹层背后是我们自己画的内容区，不在采集里 —— 贴真背景会变成透着晴天的窗");
        assertTrue(popover.contains("setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f))"),
                "底色没压薄：玻璃主题下贴上去的背景会被自己的实心色挡回去");
        assertTrue(read(PANEL).contains("this.addChild(this.list);"));
        assertFalse(read(PANEL).contains("this.drawer"));
    }

    @Test
    @DisplayName("开关动画按时间推进，从触发按钮的方向长出来")
    void openAndCloseRunOnARealClock() throws IOException {
        String popover = read(POPOVER);
        String ticking = between(popover, "public void onRender(double mouseX, double mouseY)",
                "boolean visible = this.isVisible();");
        assertTrue(ticking.contains("long clockNow = SPlayerStyle.frameNanos();"), "队列与歌曲行必须共享单调帧时钟");
        assertTrue(ticking.contains("MAX_FRAME_MS"),
                "没有单帧上限：切后台回来一帧跨过整条曲线，展开过程直接被跳过");
        assertTrue(ticking.contains("SheetClock.speed()"), "时长没有过「界面切换动画速度」倍率");
        assertFalse(ticking.contains("Interpolations.interpolate"),
                "开关动画又回到帧耦合指数：没有时长也没有终点");
        // 线性推进到端点再套曲线：中途反悔（连点按钮）才能从当前位置原路折回。
        assertTrue(ticking.contains("this.open ? frameMs : -frameMs"),
                "退场不是从当前位置往回走：进场没播完就关，会先跳回全开再重来");
        // SPlayer：popover-in 200ms / popover-out 150ms，退场比进场短。
        assertTrue(constant(popover, "OPEN_MS") > constant(popover, "CLOSE_MS"),
                "退场比进场还磨蹭：关闭应当比打开果断");
        // 从触发按钮的方向长出来：收起时往下沉，而不是缩放（缩放会把表头与列表一起压扁）。
        assertTrue(popover.contains("(1.0 - eased) * TRAVEL"), "弹层不是从触发按钮的方向长出来的");
        assertFalse(popover.contains("scaleAtPos"), "弹层用了缩放：子组件不会跟着缩，半路上内容会溢出圆角");
    }

    @Test
    @DisplayName("定位按钮的语义是滚回列表顶部")
    void locateScrollsBackToTheTop() throws IOException {
        String popover = read(POPOVER);
        String click = between(popover, "this.locate.setOnClickCallback", "this.locate.setTooltip");
        assertTrue(click.contains("this.content.scrollToTop()"), "定位按钮没有滚回列表顶部");
        String panel = read(PANEL);
        String scroll = between(panel, "public void scrollToTop()", "void measureEmbedded(");
        assertTrue(scroll.contains("this.list.scrollTarget = 0.0") && scroll.contains("this.list.scrollActual = 0.0"),
                "scrollToTop 没有把目标与当前滚动都归零：只会慢慢滚回去，连点没有即时反馈");
    }

    @Test
    @DisplayName("弹层范围内的点击与滚轮由它自己吃掉，不穿透到下面的歌曲列表")
    void popoverConsumesClicksAndWheelInsideItself() throws IOException {
        String popover = read(POPOVER);
        String click = between(popover, "public boolean consumeClick(", "public boolean capturesWheel(");
        assertTrue(click.contains("this.onMouseClickReceived(mouseX, mouseY, mouseButton)"),
                "弹层范围内的点击没有交给控件树：表头三颗按钮点不动");
        assertTrue(click.contains("return true"), "命中之后没有吃掉点击：会穿透触发下面的歌曲");
        String wheel = between(popover, "public boolean capturesWheel(", "private final class EmptyIcon");
        assertTrue(wheel.contains("this.surface.getX()") && wheel.contains("this.surface.getWidth()"),
                "滚轮命中没有按弹层自己的框算");
        // 底板自己吃掉空白处的点击：表头与列表之外那一圈不能穿透。
        String surface = between(popover, "this.surface.setOnClickCallback", "this.surface.setBeforeRenderCallback");
        assertTrue(surface.contains("-> true"), "底板没有吃掉落在空白处的点击");
    }

    @Test
    @DisplayName("嵌入只换外壳：数据、拖动与房间逻辑仍只有 PlayQueuePanel 一份")
    void embeddingKeepsTheQueueLogicInOnePlace() throws IOException {
        String popover = read(POPOVER);
        // 弹层里不许再出现第二份队列读写：否则拖动/房间那几条守卫钉的就不是真正在跑的代码。
        assertFalse(popover.contains("CloudMusic.getQueuedNextSongs"),
                "弹层自己又读了一份队列：与 PlayQueuePanel 的快照会对不上");
        assertFalse(popover.contains("moveQueuedNext") || popover.contains("removeQueuedNext"),
                "弹层自己写了一份换位/移除：拖动排序会出现第二套实现");
        assertFalse(popover.contains("PlayQueueRoomBridge.roomActive"),
                "弹层自己判了一次房间模式：与列表那一帧的判定可能差一帧");
        assertTrue(popover.contains("new PlayQueuePanel()"), "弹层没有复用 PlayQueuePanel");

        String panel = read(PANEL);
        String branch = between(panel, "public void onRender(double mouseX, double mouseY)", "private void layoutRows(");
        assertTrue(branch.contains("this.list.setBounds(this.embeddedListWidth, this.embeddedListHeight)"));
        assertTrue(branch.contains("this.layoutRows(mouseX, mouseY, frameMs)"));
        assertFalse(branch.contains("syncRows()"));
        assertTrue(popover.contains("this.content.measureEmbedded(maxListHeight)"));
        assertTrue(popover.contains("this.flowSort.setHidden(!showSort)") && popover.contains("this.content.canSort()"));
        assertTrue(popover.contains("this.content.toggleSort();") && popover.contains("this.content.status()"));
    }

    private static double constant(final String source, final String name) {
        int at = source.indexOf(name + " = ");
        assertTrue(at >= 0, "找不到常量 " + name);
        int end = source.indexOf(';', at);
        return Double.parseDouble(source.substring(at + name.length() + 3, end).trim());
    }

    private static String between(final String source, final String from, final String until) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, "找不到起点 " + from);
        int end = source.indexOf(until, start);
        assertTrue(end > start, "找不到终点 " + until);
        return source.substring(start, end);
    }

    /** 读源码并<b>剥掉注释</b>：实现自己的注释里就写着被禁的写法，不剥会自己把自己钉红。 */
    private static String read(final Path path) throws IOException {
        String source = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//[^\n]*", "");
    }
}
