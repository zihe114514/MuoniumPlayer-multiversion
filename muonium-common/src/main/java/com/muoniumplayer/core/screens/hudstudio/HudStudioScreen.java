package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.render.skija.SkijaGfx;

/**
 * HUD 工作室：全屏的 HUD / 3D 歌词编辑界面。
 *
 * <p><b>为什么是独立 Screen 而不是播放器里的一层。</b>灵动岛、频谱和 3D 歌词都是按真实窗口布局
 * 自绘到全局画布的（{@code RenderSystem.getLayoutWidth/Height}），在播放器弹层的局部坐标系里
 * 根本画不出来。只有在自己的 Screen 上、和 HUD 真实渲染同轴，预览才能和实物重合。</p>
 *
 * <h2>坐标轴</h2>
 * HUD 的位置是<b>布局轴</b>像素（{@code getFixedWidth() × 0.5}：「物理宽归一到 ≤1920 再对折」，
 * 一单位对应恒定的物理像素，与 GUI Scale 无关）。Screen 给的鼠标坐标和宽高则是 GUI 逻辑坐标。
 * 两者之间隔着 {@link WindowAdaptiveScale#correctionX()} 这一因子，所以每帧：
 * <ol>
 *   <li>{@code beginForced()}：让 {@code RenderSystem.getWidth()} 这类访问器切到布局轴；</li>
 *   <li>鼠标坐标用 {@code toLayoutXForced/YForced} 换到布局轴；</li>
 *   <li>整段绘制乘 correction：布局 × correction = GUI 逻辑，再由画布的 guiScale 上屏。</li>
 * </ol>
 * 三步缺一，预览框和真正能点中的地方就会差一个因子。口径同 {@code GuiHudEditorPro.drawScreen}。</p>
 *
 * <p>本类只管生命周期、坐标轴和输入；画什么由舞台（预览、选中框、把手）与工具条/设置栏负责，
 * 交互判定由 {@link StudioDrag} 负责。</p>
 */
public class HudStudioScreen extends GuiScreen {

    /** 背景暗化到多少。SPlayer 的遮罩是 40%；编辑器要看得清游戏画面里的 3D 歌词，取淡一档。 */
    private static final double BACKDROP_ALPHA = .32;

    private final StudioClock clock = new StudioClock();
    private final StudioDrag drag = new StudioDrag();

    /** 本帧的布局轴宽高与鼠标位置：各绘制方法都读这一份，不各自换算。 */
    private double layoutW = 1, layoutH = 1;
    private double mouseX, mouseY;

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
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) {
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
        drag.viewport(layoutW, layoutH);
    }

    private void endAxis() {
        WindowAdaptiveScale.end();
    }

    /**
     * 把 Screen 给的 GUI 逻辑坐标换到布局轴。
     *
     * <p>不依赖布局轴括号：{@code correctionX/Y} 的分子是 GUI 逻辑宽高、分母是
     * {@code getLayoutWidth/Height()}，两者都不随 {@code FIXED_SCALE} 翻转，所以鼠标事件里可以直接换算，
     * 不必先 {@link #beginAxis}。</p>
     */
    private void toLayout(double guiX, double guiY) {
        mouseX = WindowAdaptiveScale.toLayoutXForced(guiX);
        mouseY = WindowAdaptiveScale.toLayoutYForced(guiY);
    }

    // ──────────────────────────── 绘制 ────────────────────────────

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        float shown = (float) clock.tick();
        if (clock.gone()) {
            // 退场播完才真的关：这一帧只剩一张全透明的画面，没有必要再画。
            closeScreen();
            return;
        }
        SkijaGfx.pushAttrib();
        SkijaGfx.pushMatrix();
        beginAxis();
        try {
            toLayout(mouseX, mouseY);
            // 布局 × correction = GUI 逻辑。无条件压：只要 GUI 宽 ≠ 布局宽，这一层就不可省。
            SkijaGfx.scale(WindowAdaptiveScale.correctionX(), WindowAdaptiveScale.correctionY());
            drawBackdrop(shown);
        } finally {
            endAxis();
            SkijaGfx.popMatrix();
            SkijaGfx.popAttrib();
        }
    }

    /** 遮罩：压暗游戏画面，让 HUD 和编辑框浮出来。随进出场淡入淡出。 */
    private void drawBackdrop(float shown) {
        SPlayerStyle.fill(0, 0, layoutW, layoutH, 0,
                SPlayerStyle.a(0x000000, BACKDROP_ALPHA * shown, 1f));
    }

    // ──────────────────────────── 输入 ────────────────────────────

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        toLayout(mouseX, mouseY);
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        toLayout(mouseX, mouseY);
    }
}
