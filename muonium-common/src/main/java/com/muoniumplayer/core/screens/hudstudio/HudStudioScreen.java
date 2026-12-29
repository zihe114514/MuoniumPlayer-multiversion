package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaGfx;

/**
 * HUD 工作室：全屏的 HUD / 3D 歌词编辑界面，观感与 SPlayer 的全局设置弹层同一套（{@link StudioSkin}）。
 *
 * <h2>为什么是独立 Screen 而不是播放器里的一层</h2>
 * 灵动岛、频谱和 3D 歌词都是按真实窗口布局自绘到全局画布的（{@code RenderSystem.getLayoutWidth/Height}），
 * 在播放器弹层的局部坐标系里画不出来。只有在自己的 Screen 上、和 HUD 真实渲染同轴，预览才能和实物重合。
 * 各版本树的入口靠 {@code isHudEditorScreen} 放行真实 HUD —— 工作室在那张名单上，所以屏幕上看到的
 * 歌词、信息卡、频谱就是真实渲染的那一份，不是仿画。
 *
 * <h2>坐标轴</h2>
 * HUD 的位置是<b>布局轴</b>像素，Screen 给的鼠标坐标和宽高是 GUI 逻辑坐标，两者隔着
 * {@link WindowAdaptiveScale#correctionX()}。每帧：{@code beginForced()} 切到布局轴 → 鼠标换到布局轴 →
 * 整段绘制乘 correction。三步缺一，选中框和真正能点中的地方就会差一个因子。口径同
 * {@code onHudRenderUnguarded}。
 *
 * <h2>分工</h2>
 * 本类只管生命周期、坐标轴与输入分发。舞台的拖拽判定在 {@link StudioDrag}；界面层的矩形在
 * {@link StudioChrome}（顶栏 / 设置栏外框）与 {@link StudioPanel}（设置栏的行）；设置栏里的交互
 * （滑条、下拉、取色器、输入框）在 {@link StudioEdit}；一笔一画在 {@link StudioPainter} /
 * {@link StudioChromePainter} / {@link StudioRowPainter} / {@link StudioPopupPainter}。
 */
public class HudStudioScreen extends GuiScreen {

    /** 背景暗化到多少。SPlayer 的遮罩是 40%；编辑器要看得清游戏画面里的 3D 歌词，取淡一档。 */
    private static final double BACKDROP_ALPHA = .32;

    /**
     * 缩放基准（布局轴）：这么大的窗口下工作室是 1:1。与 SPlayer 设置弹层的参考窗口同尺寸，
     * 两屏的比例才是同一把尺子。
     */
    private static final double DESIGN_WIDTH = 1440, DESIGN_HEIGHT = 900;

    private final StudioClock clock = new StudioClock();
    private final StudioDrag drag = new StudioDrag();
    private final StudioTools tools = new StudioTools();
    private final StudioScroll rail = new StudioScroll();
    private final StudioPainter painter = new StudioPainter();
    private record Edge(boolean down, int x, int y) {}
    private final java.util.ArrayDeque<Edge> edges = new java.util.ArrayDeque<>();
    private final StudioLayoutHistory history = new StudioLayoutHistory();
    private String feedback;
    private long feedbackUntil;
    private final StudioChrome chrome = new StudioChrome(StudioSkin.PANEL_WIDTH, StudioChromePainter::designWidth);
    private final StudioPanel panel = new StudioPanel();
    private final StudioEdit edit = new StudioEdit();
    private final StudioTweens tweens = new StudioTweens();
    private final StudioChromePainter chromePainter = new StudioChromePainter();
    private boolean confirmed;
    private final Runnable onClosed;
    private final StudioPresets presets;
    private final StudioSamples samples;

    // SettingsHostAccess constructs the studio synchronously. Only that constructor consumes the
    // first-run destination. A later launch from settings must keep its ordinary parent callback.
    private static final ThreadLocal<Runnable> FIRST_RUN = new ThreadLocal<>();

    public static void openFirstRun(Runnable onDone) {
        FIRST_RUN.set(onDone);
        try {
            com.muoniumplayer.compat.mc.SettingsHostAccess.openHudStudio();
        } finally {
            FIRST_RUN.remove();
        }
    }

    /** 本帧的布局轴宽高与鼠标位置：各处都读这一份，不各自换算。 */
    private double layoutW = 1, layoutH = 1;
    private double mouseX, mouseY;
    /** 一个设计像素换到布局轴之后的大小。 */
    private double unit = 1;
    private StudioChrome.Frame frame;
    /** 设置栏这一帧的行；绘制与命中读同一份。 */
    private StudioPanel.Layout panelLayout;
    /** 上一帧设置栏展示的那块组件；换块时关浮层、滚动回顶。 */
    private HudItem lastFocus;
    private long lastInputFrame;

    /**
     * 这一按落在界面层的什么上：{@code "eye:<组件名>"}、{@code "slot:<组件名>"}、按钮 id，
     * 或者 {@code "grip"} / {@code "toggle"}。松开时指针还在同一个目标上才触发 —— 按住后拖走不算点击。
     * {@code null} 表示这一按不归界面层（归舞台）。
     */
    private String pressedTarget;

    /**
     * @param onClosed 退场动画播完后调用：回到打开工作室之前的那一屏。由各树的 compat 提供
     *                 （共享层不碰 Minecraft 的界面 API）。
     */
    public HudStudioScreen(Runnable onClosed) {
        Runnable destination = FIRST_RUN.get();
        FIRST_RUN.remove();
        this.onClosed = destination != null ? destination : onClosed;
        presets = destination == null ? null : new StudioPresets();
        samples = new StudioSamples();
        if (presets != null) chrome.firstRun();
    }

    /** 请求退出：先走退场动画，播完由 {@link #drawScreen} 真正关闭。退场途中再次调用无效果。 */
    public void requestClose() {
        clock.close();
    }

    @Override
    public void initGui() {
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void onGuiClosed() {
        // 退场动画没播完就被别的东西换掉了界面（比如一起听的跳转）：改动照常落盘，不丢。
        // 开着的输入框也先提交 —— 在数值框里敲了字还没按回车就退出，不该把这次的输入吞掉。
        boolean changed = panelLayout != null && edit.closeOverlays(panelLayout);
        if (changed || presets == null || drag.isDragging() || edit.dragging()) HudConfig.save();
        edges.clear();
        tweens.release();
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (clock.closing()) return;
        // 按键先给开着的输入框 / 浮层：它们是模态，没处理完不该漏到舞台与退场上。
        if (panelLayout != null && edit.hasOverlay()) {
            StudioEdit.KeyResult result = edit.key(keyCode, typedChar, controlDown(), GuiScreen.getClipboardString());
            if (result.consumed()) {
                if (result.save()) {
                    history.record(null, 0);
                    HudConfig.save();
                }
                return;
            }
        }
        if ((keyCode == Keyboard.KEY_Z || keyCode == Keyboard.KEY_Y) && controlDown()) {
            if (pressedTarget != null || edit.hasOverlay() || Mouse.isButtonDown(0)) return;
            boolean redo = keyCode == Keyboard.KEY_Y || Keyboard.isKeyDown(Keyboard.KEY_LSHIFT)
                    || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT);
            restoreLayout(redo);
            return;
        }
        if (pressedTarget == null && drag.selected() != null && !edit.hasOverlay() && !Mouse.isButtonDown(0)) {
            int dx = keyCode == Keyboard.KEY_LEFT ? -1 : keyCode == Keyboard.KEY_RIGHT ? 1 : 0;
            int dy = keyCode == Keyboard.KEY_UP ? -1 : keyCode == Keyboard.KEY_DOWN ? 1 : 0;
            if (dx != 0 || dy != 0) {
                if (drag.nudge(dx, dy, bounds) && history.record(drag.selected(), System.nanoTime())) {
                    HudConfig.save();
                    message("已微调  ·  Ctrl+Z 撤销");
                }
                return;
            }
        }
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (drag.cancel()) {
                edges.clear();
                pressedTarget = "cancelled";
                message("已取消本次调整");
                return;
            }
            // 有选中先取消选中，没有选中才退出：与桌面「ESC 先退选择」一致，不容易误退。
            if (drag.selected() != null && !drag.isDragging()) {
                drag.select(null);
                return;
            }
            requestClose();
        }
    }

    private void message(String text) {
        feedback = text;
        feedbackUntil = lastInputFrame + 1_300_000_000L;
    }

    private void restoreLayout(boolean redo) {
        float width = HudConfig.lyricWidth, height = HudConfig.lyricHeight;
        if (!history.restore(redo)) {
            message(redo ? "没有可重做的布局调整" : "没有可撤销的布局调整");
            return;
        }
        if (width != HudConfig.lyricWidth || height != HudConfig.lyricHeight)
            HudSettingsModel.syncLyricViewportModuleValues();
        HudConfig.save();
        message(redo ? "已重做布局调整" : "已撤销布局调整");
    }

    private static boolean controlDown() {
        return Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
    }

    // ──────────────────────────── 坐标轴 ────────────────────────────

    /**
     * 进入布局轴括号并刷新本帧的布局尺寸。每帧绘制开头调用一次，之后必须配对 {@link #endAxis}。
     *
     * <p>强制布局轴，不理会「窗口自适应缩放」开关：真实 HUD 覆盖层已经无条件按布局轴渲染，
     * 预览必须同轴，否则开关关闭时预览与实物差一个 correction 因子。</p>
     */
    private void beginAxis() {
        RenderSystem.refreshResolution();
        WindowAdaptiveScale.beginForced();
        double w = Math.max(1, RenderSystem.getLayoutWidth()), h = Math.max(1, RenderSystem.getLayoutHeight());
        if (frame != null && (w != layoutW || h != layoutH)) {
            edges.clear();
            if (drag.cancel()) pressedTarget = "cancelled";
            if (chrome.isGripping()) chrome.endGrip();
        }
        layoutW = w;
        layoutH = h;
        unit = presets == null ? scale(layoutW, layoutH) : firstRunScale(layoutW, layoutH);
        // 界面层的所有设计像素（StudioSkin）都按这一个系数换算：几何、画法、命中读同一份。
        StudioSkin.unit(unit);
        drag.viewport(layoutW, layoutH);
    }

    /**
     * 布局轴窗口 → 一个设计像素的大小。与 SPlayer 设置弹层同一把尺子：它在 1440 CSS 像素宽的
     * 参考窗口里是 1:1，工作室在同样大的窗口下也取 1。两屏是前后关系，字和卡片必须一样大 ——
     * 以前按 1024×600 算，同一个窗口里工作室比设置弹层大了将近一半。
     *
     * <p>等比缩放取宽高里缩得更多的那个（整套界面都放得下）；下限 .6 防止小窗口里字小到看不清。</p>
     */
    static double scale(double width, double height) {
        return Math.min(Math.min(width / 620, height / 285),
                Math.max(.6, Math.min(width / DESIGN_WIDTH, height / DESIGN_HEIGHT)));
    }

    static double firstRunScale(double width, double height) {
        return Math.min(scale(width, height), Math.min(width / 960, height / 495));
    }

    private void endAxis() {
        WindowAdaptiveScale.end();
    }

    /**
     * 把 Screen 给的 GUI 逻辑坐标换到布局轴。
     *
     * <p>不依赖布局轴括号：{@code correctionX/Y} 的分子是 GUI 逻辑宽高、分母是
     * {@code getLayoutWidth/Height()}，两者都不随 {@code FIXED_SCALE} 翻转。</p>
     */
    private void toLayout(double guiX, double guiY) {
        mouseX = WindowAdaptiveScale.toLayoutXForced(guiX);
        mouseY = WindowAdaptiveScale.toLayoutYForced(guiY);
    }

    /**
     * 设置栏当前展示谁的设置项：选中的那块；什么都没选中时展示歌曲信息卡（进工作室大概率先调它）。
     */
    private HudItem focusItem() {
        return drag.selected() == null ? HudItem.INFO : drag.selected();
    }

    /**
     * 舞台问「这块此刻在哪」：只有开着的组件才有矩形，关着的不参与命中。
     *
     * <p>灵动岛按渲染器自己算的紧凑锚点量（{@code getAnchorBounds}，各样式宽高不同），
     * 不是兜底的估算尺寸 —— 选中框必须压在真岛上。</p>
     */
    private double[] previewIsland;
    private final StudioDrag.Bounds bounds = item -> {
        if (!item.visible()) return null;
        double[] measured = item == HudItem.ISLAND
                ? (previewIsland != null ? previewIsland : DownloadDynamicIsland.getAnchorBounds()) : null;
        return item.bounds(layoutW, layoutH, measured);
    };

    // ──────────────────────────── 每帧 ────────────────────────────

    @Override
    public void drawScreen(int guiMouseX, int guiMouseY, float partialTicks) {
        double shown = clock.tick();
        if (clock.gone()) {
            // 退场播完才真的关：这一帧只剩一张全透明的画面，没有必要再画。
            finish();
            return;
        }
        StudioSkin.beginFrame();
        toLayout(guiMouseX, guiMouseY);
        long now = System.nanoTime();
        SkijaGfx.pushAttrib();
        SkijaGfx.pushMatrix();
        beginAxis();
        try {
            // 先用上一帧的矩形判定「这一按在不在界面层里」——按下发生在两帧之间，只有旧矩形可用；
            // 界面层静止时（没在拖设置栏、没在进出）新旧一致，所以不会判错。
            step(now);
            arrange(now);
            SkijaGfx.scale(WindowAdaptiveScale.correctionX(), WindowAdaptiveScale.correctionY());
            // The editor preview uses layout pixels and expects the same correction as its handles.
            previewIsland = null;
            if (!DownloadDynamicIsland.isDownloadActive() && HudItem.ISLAND.visible()) {
                previewIsland = DownloadDynamicIsland.renderMeasuredPreview();
            }
            paint(now, shown);
        } finally {
            endAxis();
            SkijaGfx.popMatrix();
            SkijaGfx.popAttrib();
        }
    }

    private void arrange(long now) {
        frame = chrome.animate(layoutW, layoutH, unit, clock.raw(), now, bounds.of(HudItem.ISLAND));
        if (presets != null) presets.layout(frame, layoutH, unit);
        // 换了选中的组件：上一页的浮层与输入框不再有意义，滚动回到顶上。
        HudItem focus = focusItem();
        boolean switched = lastFocus != null && lastFocus != focus;
        if (switched) {
            if (panelLayout != null && edit.closeOverlays(panelLayout)) HudConfig.save();
            panel.resetScroll();
        }
        if (lastFocus != focus) tweens.beginPage(now);
        lastFocus = focus;
        HudItem.Rect viewport = tools.layout(frame.panelBody, drag.selected());
        panelLayout = viewport != null && viewport.height > 0 ? panel.layout(focus, viewport) : null;
    }

    private void paint(long now, double shown) {
        painter.backdrop(layoutW, layoutH, BACKDROP_ALPHA * shown);
        // 舞台的边框与把手画在真实 HUD 之上；界面层最后画，压住一切。
        samples.draw(layoutW, layoutH, shown, now);
        boolean blocked = clock.closing() || edit.hasOverlay() || edit.dragging();
        int hint = blocked ? -1 : tools.hit(mouseX, mouseY);
        painter.stage(drag, bounds, layoutW, layoutH, shown, tweens, now, mouseX, mouseY,
                !blocked && !frame.overChrome(mouseX, mouseY) && !overPresets() && !chrome.isGripping(),
                hint < 0 ? feedback : StudioTools.title(hint), hint < 0 ? feedbackUntil : Long.MAX_VALUE, frame);
        if (presets != null) {
            boolean hover = !clock.closing() && !edit.hasOverlay() && !frame.overChrome(mouseX, mouseY);
            presets.paint((float) frame.barAlpha, hover ? mouseX : Double.NaN, mouseY, now);
        }
        float panelAlpha = chromePainter.paint(frame, drag.selected(), mouseX, mouseY, chrome,
                tweens, blocked, drag.isDragging(), now);
        if (panelLayout != null && panelAlpha > .003) {
            float alpha = (float) (panelAlpha * chrome.expansion());
            boolean freePointer = !blocked && !drag.isDragging() && !chrome.isGripping();
            tools.paint(history, freePointer ? mouseX : Double.NaN, mouseY, alpha, now);
            // 行裁在正文区里：滚出去的行不能画到标题或底边上。硬边裁剪，滚动边界不留残影。
            HudItem.Rect body = panelLayout.body;
            SkijaClip.scissorBegin(body.x, body.y, body.width, body.height);
            try {
                StudioRowPainter.paint(panelLayout, edit, tweens, drag.isDragging() || chrome.isGripping()
                        ? Double.NaN : mouseX, mouseY, alpha, now);
            } finally {
                SkijaClip.scissorEnd();
            }
            // 浮层（下拉、取色器）画在正文之上、不随正文裁剪：取色器可以伸到标题区上方。
            rail.paint(panelLayout, freePointer ? mouseX : Double.NaN, mouseY, "rail".equals(pressedTarget), alpha, now);
            StudioPopupPainter.paint(edit, panelLayout, tweens, mouseX, mouseY, alpha, now);
        }
    }

    /**
     * 推进舞台与界面层的状态。每帧一次，在重新布局之前 —— 判定读的是上一帧的矩形：按下发生在两帧之间，
     * 只有旧矩形可用。界面层只在被拖动或进出动画时改变矩形，而那时它不接点击，所以不会判错。
     */
    private void step(long now) {
        double x = mouseX, y = mouseY;
        drag.freeMove(Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT));
        // 短按的两条边可能都在两帧之间。先按事件顺序派发，再用实时位置接续长拖。
        while (!edges.isEmpty()) {
            Edge edge = edges.removeFirst();
            toLayout(edge.x, edge.y);
            pointer(now, edge.down, 0);
        }
        mouseX = x;
        mouseY = y;
        pointer(now, Mouse.isButtonDown(0), Mouse.getDWheel());
    }

    private void pointer(long now, boolean lmbDown, int wheel) {
        StudioChrome.Frame previous = frame;
        boolean interactive = previous != null && !clock.closing();

        // ── 拖设置栏：按住标题条期间指针走到哪，面板跟到哪 ──
        if (chrome.isGripping()) {
            if (lmbDown) chrome.dragTo(mouseX, mouseY, layoutW, layoutH, unit);
            else chrome.endGrip();
        }

        // 指针在设置栏上？在的话滚轮归行、左键归行，一样都不传给舞台。
        boolean panelShown = panelLayout != null && frame.panelAlpha > .003 && previous.panel != null;
        boolean overPanel = interactive && panelShown && previous.panel.contains(mouseX, mouseY);
        boolean overPanelBody = interactive && panelShown && (panelLayout.body.contains(mouseX, mouseY)
                || rail.hit(panelLayout, mouseX, mouseY));
        // 浮层（下拉 / 取色器 / 输入框）是模态：开着时整屏的点击都归它 —— 点浮层外要关掉它，
        // 不能漏到底下的舞台去拖动组件。
        boolean modal = interactive && panelShown && edit.hasOverlay();

        // ── 滚轮 ──
        double frameMs = lastInputFrame == 0 ? 0 : (now - lastInputFrame) / 1_000_000.0;
        lastInputFrame = now;
        // 按下即停在用户看到的那一行。弹层和输入框存续期间保持锚点不动。
        panel.advanceWheel(panelLayout, overPanelBody ? wheel : 0, frameMs,
                !interactive || !panelShown || modal || lmbDown || edit.dragging());
        if (overPanelBody) wheel = 0;
        // 指针压在顶栏或设置栏上时滚轮也不该落到舞台：顶栏正下方的灵动岛会被它顺手改大小。
        if (interactive && (previous.overChrome(mouseX, mouseY) || overPresets() || overPanel) && wheel != 0) {
            wheel = 0;
        }

        // ── 按下与松开 ──
        if ("rail".equals(pressedTarget) && panelLayout != null) rail.move(panel, panelLayout, mouseY);
        if (lmbDown) {
            if (pressedTarget == null && interactive) {
                String target = targetAt(previous, mouseX, mouseY);
                // 标题条上的两样东西要先认：折叠箭头是按钮，标题条其余部分是拖动把手。
                // 它们都落在「指针在设置栏上」的范围里，不先判就会被下面的正文分支整块吃掉。
                boolean onTitleBar = "toggle".equals(target) || "grip".equals(target);
                if (!modal) chromePainter.press(target, now);
                if (!modal && "rail".equals(target)) {
                    rail.start(panel, panelLayout, mouseY);
                } else if (!modal && target != null && target.startsWith("tool:")) {
                    tools.pressed(Integer.parseInt(target.substring(5)));
                } else if (!modal && "grip".equals(target)) {
                    chrome.beginGrip(mouseX, mouseY);
                } else if (modal || !onTitleBar && ("chrome".equals(target) || overPanel)) {
                    // 设置栏正文：这一按归行；落在行的外面也吃掉这一按 —— 面板上的空白不该穿到底下的舞台。
                    // 浮层开着时连设置栏外面也归它（点外面 = 关浮层）。
                    target = "panel";
                    if (panelLayout != null) {
                        if (!modal) {
                            var row = StudioPanel.rowAt(panelLayout, mouseX, mouseY);
                            if (row != null) tweens.press(row.entry, now);
                            else for (var locked : panelLayout.rows) {
                                if (locked.entry != null && !locked.interactive && locked.box.contains(mouseX, mouseY)
                                        && !locked.entry.lockedHint().isBlank()) message(locked.entry.lockedHint());
                            }
                        }
                        if (edit.step(panelLayout, true, mouseX, mouseY)) HudConfig.save();
                    }
                }
                // 按下时锁定归属，经过工具栏继续拖动，空白起手也不捡起途经的组件。
                if (target == null) {
                    target = drag.hit(mouseX, mouseY, bounds) == null ? "blank" : "stage";
                    if ("blank".equals(target)) drag.select(null);
                }
                pressedTarget = target;
            } else if ("panel".equals(pressedTarget) && panelLayout != null && edit.engaged()) {
                // 滑条 / 色板按住中：指针走到哪，值就到哪。
                if (edit.step(panelLayout, true, mouseX, mouseY)) HudConfig.save();
            }
        } else if (pressedTarget != null) {
            String was = pressedTarget;
            pressedTarget = null;
            tools.pressed(-1);
            if ("panel".equals(was)) {
                if (panelLayout != null && edit.step(panelLayout, false, mouseX, mouseY)) HudConfig.save();
                history.record(null, now);
            } else if (!"chrome".equals(was) && was.equals(targetAt(previous, mouseX, mouseY))) {
                // 顶栏上的目标：按下与松开落在同一处才触发（按住后拖走不算点击）。
                fire(previous, mouseX, mouseY);
            }
        }

        // ── 舞台：这一按不归界面层时才接操作 ──
        boolean stageAllowed = interactive && pressedTarget == null && !chrome.isGripping()
                && !edit.dragging() && !overPanel && !modal;
        double zoom = stageAllowed ? wheel / 120.0 : 0;
        boolean editingLyrics = drag.isPressed() && drag.selected() == HudItem.LYRICS;
        if (drag.update(interactive && "stage".equals(pressedTarget), zoom, mouseX, mouseY, bounds)
                && history.record(zoom == 0 ? null : drag.selected(), now)) {
            if (editingLyrics) HudSettingsModel.syncLyricViewportModuleValues();
            message(zoom == 0 ? "布局已更新  ·  Ctrl+Z 撤销"
                    : drag.selected() == HudItem.SPECTRUM ? "频谱高度已调整  ·  Ctrl+Z 撤销" : "滚轮缩放  ·  Ctrl+Z 撤销");
            HudConfig.save();
        }
    }

    /** 指针落在界面层的什么上（见 {@link #pressedTarget}）；不在界面层上返回 {@code null}。 */
    private boolean overPresets() {
        return presets != null && presets.contains(mouseX, mouseY);
    }

    private String targetAt(StudioChrome.Frame f, double x, double y) {
        if (!f.overChrome(x, y)) return presets != null && presets.contains(x, y) ? presets.hit(x, y) : null;
        if (rail.hit(panelLayout, x, y)) return "rail";
        int tool = tools.hit(x, y);
        if (tool >= 0) return "tool:" + tool;
        if (f.panelToggle != null && f.panelToggle.contains(x, y)) return "toggle";
        if (f.panelGrip != null && f.panelGrip.contains(x, y)) return "grip";
        StudioChrome.Button button = f.buttonAt(x, y);
        if (button != null) return button.id;
        HudItem eye = f.eyeAt(x, y);
        if (eye != null) return "eye:" + eye.name();
        HudItem slot = f.slotAt(x, y);
        if (slot != null) return "slot:" + slot.name();
        return "chrome";
    }

    /** 松开时触发：按下与松开落在同一个目标上。 */
    private void fire(StudioChrome.Frame f, double x, double y) {
        String target = targetAt(f, x, y);
        if (target == null) return;
        if (target.startsWith("tool:")) {
            int index = Integer.parseInt(target.substring(5));
            if (index >= 6) restoreLayout(index == 7);
            else {
                painter.aligned(drag.selected(), index, lastInputFrame);
                if (drag.align(index, bounds) && history.record(null, 0)) {
                    message(StudioTools.title(index) + "  ·  Ctrl+Z 撤销");
                    HudConfig.save();
                }
            }
        } else if (target.startsWith("preset")) {
            if ("preset-pad".equals(target)) return;
            feedback = presets.apply(Integer.parseInt(target.substring(6)));
            feedbackUntil = System.nanoTime() + 1_600_000_000L;
            HudConfig.save();
        } else if ("toggle".equals(target)) {
            chrome.setPanelCollapsed(!chrome.isPanelCollapsed());
        } else if (target.startsWith("eye:")) {
            // 只改内存，统一由这一帧末尾的 save 落盘；关着的组件这一帧就从不显示变成显示。
            HudItem.valueOf(target.substring(4)).setVisible(
                    !HudItem.valueOf(target.substring(4)).visible());
            HudConfig.save();
        } else if (target.startsWith("slot:")) {
            drag.select(HudItem.valueOf(target.substring(5)));
        } else {
            activate(target);
        }
    }

    private void activate(String id) {
        if ("done".equals(id)) {
            confirmed = true;
            requestClose();
        } else if ("reset".equals(id)) {
            HudSettingsModel.resetHudPlacement();
            HudConfig.dynamicIslandY = 0f;
            history.record(null, 0);
            feedback = "已恢复默认布局  ·  Ctrl+Z 撤销";
            feedbackUntil = System.nanoTime() + 1_600_000_000L;
            HudConfig.save();
        }
    }

    /** 真正关闭：交给打开它的那一屏。 */
    private void finish() {
        if (presets == null) HudConfig.save();
        if (presets != null && !confirmed) closeScreen();
        else if (onClosed != null) onClosed.run();
        else closeScreen();
    }

    // ──────────────────────────── 输入事件：只刷新鼠标位置 ────────────────────────────
    // 按下/松开/滚轮一律走每帧的 Mouse 轮询，事件回调里不做判定：
    // 判定要读本帧的矩形，而事件到达时矩形还是上一帧的。

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        if (!clock.closing() && mouseButton == 0) edges.addLast(new Edge(true, mouseX, mouseY));
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        if (!clock.closing() && state == 0) edges.addLast(new Edge(false, mouseX, mouseY));
    }
}
