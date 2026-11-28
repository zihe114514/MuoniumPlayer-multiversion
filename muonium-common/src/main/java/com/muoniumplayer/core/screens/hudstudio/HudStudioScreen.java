package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.render.skija.SkijaGfx;

/**
 * HUD 工作室：全屏的 HUD / 3D 歌词编辑界面（SPlayer 风格）。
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
 * {@code GuiHudEditorPro.drawScreen}。
 *
 * <h2>分工</h2>
 * 本类只管生命周期、坐标轴与输入；拖拽判定在 {@link StudioDrag}，界面层的矩形在 {@link StudioChrome}，
 * 一笔一画在 {@link StudioPainter}。
 */
public class HudStudioScreen extends GuiScreen {

    /** 背景暗化到多少。SPlayer 的遮罩是 40%；编辑器要看得清游戏画面里的 3D 歌词，取淡一档。 */
    private static final double BACKDROP_ALPHA = .32;

    private final StudioClock clock = new StudioClock();
    private final StudioDrag drag = new StudioDrag();
    private final StudioChrome chrome = new StudioChrome(StudioPainter.PANEL_WIDTH);
    private final StudioPanel panel = new StudioPanel();
    private final Runnable onClosed;

    /** 本帧的布局轴宽高与鼠标位置：各处都读这一份，不各自换算。 */
    private double layoutW = 1, layoutH = 1;
    private double mouseX, mouseY;
    /** 一个设计像素换到布局轴之后的大小。 */
    private double unit = 1;
    private StudioChrome.Frame frame;
    /** 设置栏这一帧的行；绘制与命中读同一份。 */
    private StudioPanel.Layout panelLayout;
    /** 3D 歌词控制卡的矩形（本帧）与拖动起点。 */
    private HudItem.Rect worldCard;
    private boolean worldGrab;
    private double worldGrabY, worldGrabDistance;
    private boolean worldMoved;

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
        this.onClosed = onClosed;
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
        HudConfig.save();
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (clock.closing()) return;
        if (keyCode == Keyboard.KEY_ESCAPE) {
            // 有选中先取消选中，没有选中才退出：与桌面「ESC 先退选择」一致，不容易误退。
            if (drag.selected() != null && !drag.isDragging()) {
                drag.select(null);
                return;
            }
            requestClose();
        }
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
        layoutW = RenderSystem.getLayoutWidth();
        layoutH = RenderSystem.getLayoutHeight();
        // 与设置页同口径：按 1024×600 的设计尺寸等比缩放，窗口小了整套界面跟着缩。
        unit = Math.max(.5, Math.min(layoutW / 1024.0, layoutH / 600.0));
        drag.viewport(layoutW, layoutH);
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
    private final StudioDrag.Bounds bounds = item -> {
        if (!item.visible()) return null;
        double[] measured = item == HudItem.ISLAND ? DownloadDynamicIsland.getAnchorBounds() : null;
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
        // 灵动岛的编辑器预览要显式调一次（真实 HUD 回调只在有下载/通知时才画它）。
        if (!DownloadDynamicIsland.isDownloadActive()) DownloadDynamicIsland.renderEditorPreview();

        toLayout(guiMouseX, guiMouseY);
        SkijaGfx.pushAttrib();
        SkijaGfx.pushMatrix();
        beginAxis();
        try {
            // 先用上一帧的矩形判定「这一按在不在界面层里」——按下发生在两帧之间，只有旧矩形可用；
            // 界面层静止时（没在拖设置栏、没在进出）新旧一致，所以不会判错。
            step();
            worldCard = HudItem.WORLD_LYRICS.controlCardBounds(layoutW, layoutH);
            frame = chrome.layout(layoutW, layoutH, unit, clock.raw());
            if (frame.panelBody != null && frame.panelBody.height > 0) {
                panelLayout = panel.layout(focusItem(), frame.panelBody.x,
                        frame.panelBody.y + 6 * unit, frame.panelBody.width,
                        Math.max(1, frame.panelBody.height - 12 * unit), unit);
            } else {
                panelLayout = null;
            }
            // 布局 × correction = GUI 逻辑。无条件压：只要 GUI 宽 ≠ 布局宽，这一层就不可省。
            SkijaGfx.scale(WindowAdaptiveScale.correctionX(), WindowAdaptiveScale.correctionY());
            StudioPainter painter = new StudioPainter(unit, mouseX, mouseY);
            painter.backdrop(layoutW, layoutH, BACKDROP_ALPHA * shown);
            // 舞台的边框与把手画在真实 HUD 之上；界面层最后画，压住一切。
            painter.stage(drag, bounds, layoutW, layoutH, shown);
            painter.worldLyricsCard(worldCard, drag.selected() == HudItem.WORLD_LYRICS, uHud(), shown);
            painter.chrome(frame, drag.selected(), clock.closing());
            if (panelLayout != null && frame.panelAlpha > .003) {
                painter.settingsPanel(panelLayout, focusItem(), (float) frame.panelAlpha);
            }
        } finally {
            endAxis();
            SkijaGfx.popMatrix();
            SkijaGfx.popAttrib();
        }
    }

    /**
     * 推进舞台与界面层的状态。每帧一次，在重新布局之前 —— 判定读的是上一帧的矩形：按下发生在两帧之间，
     * 只有旧矩形可用。界面层只在被拖动或进出动画时改变矩形，而那时它不接点击，所以不会判错。
     */
    private void step() {
        StudioChrome.Frame previous = frame;
        boolean lmbDown = Mouse.isButtonDown(0);
        int wheel = Mouse.getDWheel();
        boolean interactive = previous != null && !clock.closing();

        // ── 拖设置栏：按住标题条期间指针走到哪，面板跟到哪 ──
        if (chrome.isGripping()) {
            if (lmbDown) chrome.dragTo(mouseX, mouseY, layoutW, layoutH, unit);
            else chrome.endGrip();
        }

        // 指针在设置栏正文里？在的话滚轮归行、左键归行，一样都不传给舞台。
        boolean overPanelBody = interactive && panelLayout != null && frame.panelAlpha > .003
                && previous.panelBody != null && previous.panelBody.contains(mouseX, mouseY);

        // ── 滚轮 ──
        if (overPanelBody && wheel != 0 && !panel.isDraggingSlider()) {
            panel.scrollBy(wheel, unit);
            wheel = 0;
        }
        // 指针压在顶栏上时滚轮也不该落到舞台：顶栏正下方的灵动岛会被它顺手改大小。
        if (interactive && previous.overChrome(mouseX, mouseY) && wheel != 0) {
            wheel = 0;
        }

        // ── 按下与松开 ──
        if (lmbDown) {
            if (pressedTarget == null && interactive) {
                String target = targetAt(previous, mouseX, mouseY);
                if ("grip".equals(target)) {
                    chrome.beginGrip(mouseX, mouseY);
                } else if ("chrome".equals(target)) {
                    // 设置栏正文：这一按归行；落在行的外面也吃掉这一按 —— 面板上的空白不该穿到底下的舞台。
                    target = panelLayout != null && panel.press(panelLayout, mouseX, mouseY, unit)
                            ? "row" : "panel";
                }
                pressedTarget = target;
            } else if ("row".equals(pressedTarget) && panelLayout != null) {
                // 滑条按下即开始拖：指针走到哪，值就到哪。
                panel.drag(panelLayout, mouseX, mouseY, unit);
            }
        } else if (pressedTarget != null) {
            String was = pressedTarget;
            pressedTarget = null;
            if ("row".equals(was)) {
                if (panelLayout != null && panel.release(panelLayout, mouseX, mouseY, unit)) HudConfig.save();
            } else if (!"panel".equals(was) && was.equals(targetAt(previous, mouseX, mouseY))) {
                // 其余目标：按下与松开落在同一处才触发（按住后拖走不算点击）。
                fire(previous, mouseX, mouseY);
            }
        }

        // ── 3D 歌词控制卡：上下拖动改距离、滚轮改缩放 ──
        // 世界歌词挂在世界空间里，屏幕上没有它的矩形，所以给它一张卡片当把手；两个参数都写回
        // 与设置页同一个 HudSetting，值域与钳制也共用。
        boolean overWorldCard = interactive && worldCard != null && worldCard.contains(mouseX, mouseY);
        if (overWorldCard && wheel != 0 && !worldGrab) {
            nudgeSetting(HudSetting.WORLD_LYRICS_SCALE, wheel > 0 ? +.1f : -.1f);
            wheel = 0;
        }
        boolean stageAllowed = interactive && pressedTarget == null && !chrome.isGripping()
                && !panel.isDraggingSlider() && !overPanelBody;
        if (stageAllowed && lmbDown && !worldGrab && pressedTarget == null
                && overWorldCard) {
            worldGrab = true;
            worldMoved = false;
            worldGrabY = mouseY;
            worldGrabDistance = HudSetting.WORLD_LYRICS_DISTANCE.getValue();
            drag.select(HudItem.WORLD_LYRICS);
            stageAllowed = false;
        }
        if (worldGrab) {
            if (lmbDown) {
                // 往上拖 = 拉近：距离随上移量减小。
                double delta = (worldGrabY - mouseY) * .1;
                if (Math.abs(worldGrabY - mouseY) > StudioDrag.SELECT_THRESHOLD) worldMoved = true;
                setSetting(HudSetting.WORLD_LYRICS_DISTANCE,
                        (float) (worldGrabDistance + delta));
            } else {
                worldGrab = false;
                if (worldMoved) HudConfig.save();
            }
            stageAllowed = false;
        }

        // ── 舞台：这一按不归界面层时才接操作 ──
        if (drag.update(stageAllowed && lmbDown, stageAllowed ? wheel : 0, mouseX, mouseY, bounds)) {
            HudConfig.save();
        }
    }

    /** 指针落在界面层的什么上（见 {@link #pressedTarget}）；不在界面层上返回 {@code null}。 */
    private static String targetAt(StudioChrome.Frame f, double x, double y) {
        if (!f.overChrome(x, y)) return null;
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
        if ("toggle".equals(target)) {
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

    /** 一个设计像素的布局轴大小（画控制卡用）。 */
    private double uHud() {
        return unit;
    }

    private void activate(String id) {
        if ("done".equals(id)) {
            requestClose();
        } else if ("reset".equals(id)) {
            HudSettingsModel.resetHudPlacement();
            HudConfig.dynamicIslandY = 0f;
            HudConfig.save();
        }
    }

    /** 直接写某个滑条的当前值（钳制交给 HudSetting）。 */
    private static void setSetting(HudSetting setting, float value) {
        setting.setValue(value);
    }

    /** 在某个滑条当前值上加一档（滚轮用）。 */
    private static void nudgeSetting(HudSetting setting, float step) {
        setting.setValue(setting.getValue() + step);
    }

    /** 真正关闭：交给打开它的那一屏。 */
    private void finish() {
        HudConfig.save();
        if (onClosed != null) onClosed.run();
        else closeScreen();
    }

    // ──────────────────────────── 输入事件：只刷新鼠标位置 ────────────────────────────
    // 按下/松开/滚轮一律走每帧的 Mouse 轮询（与 GuiHudEditorPro 同口径），事件回调里不做判定：
    // 判定要读本帧的矩形，而事件到达时矩形还是上一帧的。

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        toLayout(mouseX, mouseY);
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        toLayout(mouseX, mouseY);
    }
}
