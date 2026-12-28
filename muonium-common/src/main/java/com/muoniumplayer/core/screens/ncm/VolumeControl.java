package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.interfaces.SharedRenderingConstants;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.VanillaMusicDucker;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.utils.cursor.CursorUtils;

/**
 * 播放器音量滑块：全屏播放页与紧凑播放栏的横向条，加播放栏音量浮层里的竖向条
 * （SPlayer 的竖列：轨道 5、拇指 15，值自下而上增长）。
 *
 * <p>该控件只拥有交互/动画状态。实际音量由 {@link CloudMusic} 持久化并应用，使全屏播放器、
 * 紧凑控件和可配置热键保持同步。</p>
 *
 * <h2>位置与增益</h2>
 * <p>滑块上的「位置」(0..1) 与送进音频引擎的「线性增益」(0..1) 不是同一个数：听感响度与位置
 * 成正比，所以 {@code 增益 = 位置 ^ 1.66}（半程位置约 -10 dB，SPlayer 的 {@code LOUDNESS_EXPONENT}）。
 * {@link CloudMusic} 收发的始终是增益，持久化值也一直是增益，老存档读出来就是正确响度；
 * 曲线只活在这一个控件里。外部镜像（Spotify / 系统播放器）那一格同样是增益。</p>
 *
 * <p>响度曲线用于竖向浮层与滚轮步进。全屏歌词页的横向条保持线性增益。</p>
 */
public final class VolumeControl implements SharedRenderingConstants {

    /** 滚轮每格调整的滑块位置（SPlayer {@code VOLUME_STEP}）。 */
    public static final double VOLUME_STEP = 0.05;
    /** 响度幂指数：电平每降 10 dB 听感减半，对应振幅 = 位置 ^ (1 / 0.602)。 */
    public static final double LOUDNESS_EXPONENT = 1.66;

    private static final double HIT_HEIGHT = 18.0;
    private static final double MIN_BAR_HEIGHT = 4.5;
    private static final double MAX_BAR_HEIGHT = 7.5;
    private static final double ENDPOINT_GAP = 6.0;

    /** 竖向条的 SSlider 规格（CSS 像素），换算见 {@link SPlayerStyle#px(double)}。 */
    private static final double VERTICAL_TRACK_CSS = 5.0;
    private static final double VERTICAL_THUMB_CSS = 15.0;

    private float horizontalReveal;
    private boolean dragging;
    /** 竖向条是否正被拖动；与横向的 {@link #dragging} 分开记，两个入口各自独立。 */
    private boolean verticalDragging;
    private boolean verticalLeftDown = true;

    /**
     * 竖向拖动的目标位置（0..1），-1 表示没有在途目标。
     * 每帧写成它、拇指只是平滑地画向它；松手沿再把它补写一次，音量一定落在指针最后所在处。
     */
    private double verticalTargetPosition = -1.0;
    /** 右键的按压沿锁存：按下沿置位，抬起沿结算（与音量条左键的 prevMouse 同一手法）。 */
    private boolean rightPressed;
    private boolean verticalRightPressed = true;
    /** 竖向拇指的显示位置（0..1），拖动中平滑跟随指针；-1 表示尚未起手。 */
    private double verticalThumbPosition = -1.0;
    /** 上一次推进竖向拇指平滑的时刻（纳秒）。只在本轮拖动内有效，由 {@link #verticalThumbSampled} 界定。 */
    private long verticalThumbLastNanos;
    /** 本轮拖动是否已经采过一次时间：第一次调用直接落到起手点，之后才按帧间隔平滑。 */
    private boolean verticalThumbSampled;
    /** 拇指出场进度 0..1：悬停或拖动时长出来，离开后收回去。 */
    private float verticalThumbReveal;
    private float verticalDragLevel;
    private double meter = -1;
    private long meterAt;

    /** 滚轮与静音只对显示做短跟随。拖动与释放直接使用实际值，不给输入叠第二层滤波。 */
    double sampleMeter(double target, long now, boolean direct) {
        if (direct || meter < 0 || Math.abs(meter - target) < .001) meter = target;
        else meter += (target - meter) * -Math.expm1(-Math.max(0, now - meterAt) / 38_000_000.0);
        meterAt = now;
        return meter;
    }

    // ------------------------------------------------------------------
    // 位置 <-> 增益（纯函数）
    // ------------------------------------------------------------------

    /**
     * 滑块位置换算成送进音频引擎的线性增益。
     * 位置先钳到 0..1 并按 1% 取整，避免步进累积的浮点尾差在静音附近留下极小增益。
     */
    public static float positionToGain(double position) {
        double rounded = Math.round(clamp01(position) * 100.0) / 100.0;
        return (float) Math.pow(rounded, LOUDNESS_EXPONENT);
    }

    /** 线性增益换算成滑块位置；增益钳到 0..1，不取整（滚轮要在这个数上继续加减）。 */
    public static double gainToPosition(float gain) {
        if (Float.isNaN(gain)) return 0.0;
        return Math.pow(Math.max(0f, Math.min(1f, gain)), 1.0 / LOUDNESS_EXPONENT);
    }

    /**
     * 滚轮一步之后的滑块位置：按 {@link #VOLUME_STEP} 加减、按 1% 取整，再钳到 0..1。
     * 取整与钳位都在加减<b>之后</b>做：0.98 向上一格得到 1.0，1.0 继续向上仍是 1.0。
     *
     * @param wheel 滚轮量（{@code > 0} 向上滚 = 调大），120 为一格
     */
    public static double steppedPosition(double position, double wheel) {
        return Math.round(percentAfterStep(position, wheel)) / 100.0;
    }

    /** 滚轮一步之后的百分数刻度（整数），已钳到 0..100。 */
    private static double percentAfterStep(double position, double wheel) {
        int direction = wheel > 0 ? 1 : wheel < 0 ? -1 : 0;
        double stepped = Math.round(clamp01(position) * 100.0) + direction * Math.round(VOLUME_STEP * 100.0);
        return Math.max(0.0, Math.min(100.0, stepped));
    }

    /** 当前显示位置：镜像时是外部播放器那一格，否则是模组自己的持久化值，都按响度曲线换算。 */
    public static double displayPosition() {
        return gainToPosition(CloudMusic.displayVolume());
    }

    private static double clamp01(double value) {
        if (Double.isNaN(value)) return 0.0;
        return Math.max(0.0, Math.min(1.0, value));
    }

    // ------------------------------------------------------------------
    // 横向：全屏播放页 / 紧凑播放栏
    // ------------------------------------------------------------------

    /**
     * 渲染通用的全屏播放器音量呈现：低/高
     * 音量字形框住一个平滑动画的滑块。
     *
     * @param x 完整控件左缘（含两个字形）
     * @param width 完整控件宽度（含两个字形）
     * @return 是否处于悬停/拖动的交互态
     */
    public boolean render(double mouseX, double mouseY, double x, double centerY,
                          double width, float alpha) {
        if (width <= 1.0 || alpha <= .01f) {
            dragging = false;
            return false;
        }

        double lowGlyphWidth = FontManager.music40.getStringWidthD("I");
        double highGlyphWidth = FontManager.music40.getStringWidthD("J");
        double sliderX = x + lowGlyphWidth + ENDPOINT_GAP;
        double sliderWidth = Math.max(1.0, width - lowGlyphWidth - highGlyphWidth - ENDPOINT_GAP * 2.0);

        boolean hovering = isHovered(mouseX, mouseY, sliderX, centerY - HIT_HEIGHT * .5,
                sliderWidth, HIT_HEIGHT);
        boolean leftDown = Mouse.isButtonDown(0);
        // 模态浮层（歌词选词、建单、导入等）压在界面上时，这一帧的按住不属于音量条：
        // 点一下遮罩就会把下面的音量拖到鼠标位置。全屏页与底栏共用这一个实例，闸门一处生效。
        if (NCMScreen.getInstance().isModalOverlayActive()) {
            hovering = false;
            dragging = false;
        } else if (!leftDown) {
            dragging = false;
        } else if (TouchGestures.get().isVerticalDrag()) {
            // 纵向手势已锁定 = 用户在滚列表：横向音量条让位（含已起手的拖动一并撤掉），
            // 否则手指从音量条上起滑会把音量拖到手指高度对应的值。
            dragging = false;
        } else if (leftDown && (dragging || hovering)) {
            // 按下沿在命中带里起手，之后按住期间持续跟随（指针滑出命中带也不脱手），松手才结束。
            dragging = true;
        } else {
            dragging = false;
        }

        if (dragging) {
            // 横向条直接使用线性增益。
            double rawGain = (mouseX - sliderX) / sliderWidth;
            CloudMusic.setVolume((float) Math.max(0.0, Math.min(1.0, rawGain)), true);
        }

        // 右键切换「播放时压掉原版游戏音乐」：这是音量域的偏好，挂在音量条上是它的自然位置
        // （与 automix 挂在播放模式右键是同一个设计语言）。只在悬停时结算，按压沿触发，
        // 避免模态浮层下面误穿 —— 与上面左键的 isModalOverlayActive 闸同一条。
        rightPressed = handleDuckerRightClick(hovering, rightPressed);

        drawHorizontalTrack(sliderX, centerY, sliderWidth, alpha, hovering || dragging);
        int iconColor = RenderSystem.reAlpha(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT),
                alpha * (.64f + .31f * horizontalReveal));
        double iconY = centerY - FontManager.music40.getHeight() * .5 - .5;
        FontManager.music40.drawString("I", x, iconY, iconColor);
        FontManager.music40.drawString("J", x + width - highGlyphWidth, iconY, iconColor);

        if (hovering || dragging) {
            CursorUtils.setOverride(CursorUtils.HAND);
        }
        return hovering || dragging;
    }

    private void drawHorizontalTrack(double sliderX, double centerY, double sliderWidth, float alpha, boolean engaged) {
        horizontalReveal = SPlayerStyle.approach(horizontalReveal, engaged ? 1f : 0f);
        double renderedBarHeight = MIN_BAR_HEIGHT + (MAX_BAR_HEIGHT - MIN_BAR_HEIGHT) * horizontalReveal;
        double radius = Math.min(renderedBarHeight * .5, 2.8);
        int trackColor = RenderSystem.reAlpha(NCMScreen.getColor(NCMScreen.ColorType.BORDER),
                alpha * (.68f + .24f * horizontalReveal));
        // 填充与同面板的进度条同源：每帧重取强调色，切主题 / 封面跟随才跟得上。
        int fillColor = RenderSystem.reAlpha(NCMScreen.getColor(NCMScreen.ColorType.ACCENT), alpha);

        roundedRect(sliderX, centerY - renderedBarHeight * .5, sliderWidth, renderedBarHeight,
                radius, trackColor);

        // 显示走 displayVolume()（增益即位置）：镜像时这根条画的是外部播放器在音量合成器里的那一格。
        double filledWidth = sliderWidth * Math.max(0.0, Math.min(1.0, CloudMusic.displayVolume()));
        if (filledWidth > .05) {
            roundedRect(sliderX, centerY - renderedBarHeight * .5, filledWidth, renderedBarHeight,
                    Math.min(radius, filledWidth * .5), fillColor);
        }

        // 小拇指仅在交互时可见；静止状态保持紧凑，
        //与原全屏控件一样，而当前值仍易于瞄准。
        if (horizontalReveal > 0) {
            double thumbX = sliderX + Math.max(0.0, Math.min(sliderWidth, filledWidth));
            roundedRect(thumbX - 1.7, centerY - 1.7, 3.4, 3.4, 1.7,
                    RenderSystem.reAlpha(0x00FFFFFF, alpha * .94f * horizontalReveal));
        }
    }

    // ------------------------------------------------------------------
    // 竖向：播放栏音量浮层（SPlayer 的竖列）
    // ------------------------------------------------------------------

    // 浮层可能在别处按住鼠标时展开。只接受在滑杆上新起的按压。
    boolean beginVerticalPress(boolean down, boolean hovering) {
        boolean start = down && !verticalLeftDown && hovering;
        verticalLeftDown = down;
        return start;
    }

    public boolean isVerticalDragging() {
        return verticalDragging;
    }

    public void hideVertical() {
        resetVerticalDrag();
        verticalLeftDown = true;
        verticalRightPressed = true;
        verticalThumbReveal = verticalDragLevel = 0f;
        meter = -1;
    }

    /**
     * 渲染 SPlayer 风格的竖向音量条：轨道宽 5、拇指 15，值自下而上增长，悬停或拖动时显示拇指。
     * 拖动中拇指平滑跟随指针；右键在命中带上切换「播放时压掉游戏音乐」。
     *
     * @param trackCenterX 轨道中心线（不是左缘）
     * @param trackTop 轨道顶端（位置 1.0）
     * @param trackHeight 轨道高度（SPlayer {@code h-30} = 120 CSS 像素）
     * @return 是否处于悬停/拖动的交互态
     */
    public boolean renderVertical(double mouseX, double mouseY, double trackCenterX, double trackTop,
                                  double trackHeight, float alpha, boolean blocked) {
        if (trackHeight <= 1.0 || alpha <= .01f) {
            // 整条不可见：这一帧的拖动不属于它，直接撤掉（不补写：和横向条被隐藏时一样）。
            hideVertical();
            return false;
        }

        double trackWidth = SPlayerStyle.px(VERTICAL_TRACK_CSS);
        double thumbSize = SPlayerStyle.px(VERTICAL_THUMB_CSS);
        double hitWidth = SPlayerStyle.px(28);
        boolean hovering = isHovered(mouseX, mouseY, trackCenterX - hitWidth * .5, trackTop, hitWidth, trackHeight);
        boolean leftDown = Mouse.isButtonDown(0);
        boolean wasDragging = verticalDragging;
        boolean start = beginVerticalPress(leftDown, hovering);
        TouchGestures gestures = TouchGestures.get();
        if (blocked || NCMScreen.getInstance().isModalOverlayActive()) {
            // 模态浮层压上来：这一按不再属于音量条，直接撤掉且不补写 —— 与横向条同一条闸。
            hovering = false;
            resetVerticalDrag();
        } else if (!leftDown) {
            // 松手沿：平滑逼近每帧只走一部分，快速拖到某处立刻松手时它还没追到目标。
            // 这里把在途目标补写一次，音量才落在指针最后所在的位置，而不是差几个百分点。
            if (verticalDragging && verticalTargetPosition >= 0.0) {
                CloudMusic.setVolume(positionToGain(verticalTargetPosition), true);
            }
            resetVerticalDrag();
        } else if (gestures.claimedBy() != null && gestures.claimedBy() != this) {
            // 触屏纵向手势已被别的组件认领（浮层底下那张列表在滚）才让位，连同已起手的拖动一起撤掉。
            // 这里刻意不看 isVerticalDrag()：竖向条自己就是纵向拖动，同轴不能一律让位，否则手指一上下
            // 移动滑块就脱手。横向条仍然一律让位，见 render。
            // 让位不补写：这一按已经归了列表，把「指针此刻的位置」写进音量反而是误触。
            resetVerticalDrag();
        } else if (verticalDragging || start) {
            // 按住期间持续跟随（起手后指针滑出命中带也不脱手），松手才结束。
            verticalDragging = true;
            verticalTargetPosition = clamp01((trackTop + trackHeight - mouseY) / trackHeight);
            applyVerticalPosition(verticalTargetPosition);
        }

        verticalRightPressed = handleDuckerRightClick(hovering, verticalRightPressed);

        boolean engaged = hovering || verticalDragging;
        verticalDragLevel = SPlayerStyle.approach(verticalDragLevel, verticalDragging ? 1 : 0);
        verticalThumbReveal = SPlayerStyle.approach(verticalThumbReveal, engaged ? 1f : 0f);
        double position = sampleMeter(displayPosition(), SPlayerStyle.frameNanos(), wasDragging || verticalDragging);
        double thumbPosition = verticalDragging ? clamp01(verticalThumbPosition) : position;

        trackWidth += SPlayerStyle.px(1.4) * verticalDragLevel;
        double trackX0 = trackCenterX - trackWidth * .5;
        SPlayerStyle.fill(trackX0, trackTop, trackWidth, trackHeight, trackWidth * .5,
                SPlayerStyle.a(SPlayerStyle.onSurface(), .12, alpha));
        // 填充与同面板的进度条同源：每帧重取强调色，切主题 / 封面跟随才跟得上。
        double filledHeight = trackHeight * position;
        if (filledHeight > .05) {
            SPlayerStyle.fill(trackX0, trackTop + trackHeight - filledHeight, trackWidth, filledHeight,
                    trackWidth * .5,
                    SPlayerStyle.a(NCMScreen.getColor(NCMScreen.ColorType.ACCENT), 1.0, alpha));
        }
        if (verticalThumbReveal > .01f) {
            for (int tick = 1; tick < 4; tick++) {
                double y = trackTop + tick * trackHeight * .25;
                double distance = Math.abs(y - (trackTop + trackHeight * (1 - thumbPosition)));
                double light = Math.max(0, 1 - distance / SPlayerStyle.px(14));
                double dx = SPlayerStyle.px(7);
                SPlayerStyle.line(trackCenterX + dx, y, trackCenterX + dx + SPlayerStyle.px(3 + 3 * light), y,
                        SPlayerStyle.px(1.5), SPlayerStyle.a(SPlayerStyle.primary(),
                                (.24 + .62 * light) * verticalThumbReveal, alpha));
            }
            double shownThumb = thumbSize * (.55 + .45 * verticalThumbReveal);
            double thumbY = trackTop + trackHeight * (1.0 - thumbPosition);
            // 贴近两端时把拇指夹在轨道范围内（SSlider 的 clamp），不让它探出浮层。
            thumbY = Math.max(trackTop + shownThumb * .5 - SPlayerStyle.px(2),
                    Math.min(trackTop + trackHeight - shownThumb * .5 + SPlayerStyle.px(2), thumbY));
            if (verticalDragLevel > 0) {
                SPlayerStyle.circle(trackCenterX, thumbY, shownThumb * (.60 + .45 * verticalDragLevel),
                        SPlayerStyle.a(NCMScreen.getColor(NCMScreen.ColorType.ACCENT),
                                .20 * verticalDragLevel * verticalThumbReveal, alpha));
            }
            SPlayerStyle.circle(trackCenterX, thumbY, shownThumb * (.5 + .06 * verticalDragLevel),
                    SPlayerStyle.a(NCMScreen.getColor(NCMScreen.ColorType.ACCENT), verticalThumbReveal, alpha));
            if (verticalDragLevel > 0) SPlayerStyle.circle(trackCenterX, thumbY, shownThumb * .22 * verticalDragLevel,
                    SPlayerStyle.a(SPlayerStyle.onPrimary(), verticalDragLevel * verticalThumbReveal, alpha));
        }

        if (engaged) {
            CursorUtils.setOverride(CursorUtils.HAND);
        }
        return engaged;
    }

    /** Keep fractional touchpad input proportional while capping sudden volume changes at one step. */
    public boolean stepWheel(int wheel) {
        if (wheel == 0) return false;
        if (Math.abs((long) wheel) >= 120) return stepVolume(wheel);
        double next = Math.max(0, Math.min(1, displayPosition() + VOLUME_STEP * (wheel / 120.0)));
        CloudMusic.setVolume(positionToGain(next), true);
        return true;
    }

    /**
     * 滚轮步进一步（不限悬停位置，供音量按钮本体直接调用）。
     * 滑块位置按 {@link #VOLUME_STEP} 加减并钳到 0..1，听感每一格均匀。
     *
     * @param direction 大于 0 调大、小于 0 调小
     * @return 是否执行了步进（direction 为 0 时为 false）
     */
    public boolean stepVolume(int direction) {
        if (direction == 0) return false;
        double next = steppedPosition(displayPosition(), direction);
        CloudMusic.setVolume(positionToGain(next), true);
        return true;
    }

    /**
     * 拖动中拇指的逼近速率（每秒追平剩余距离的比例）。按真实帧间隔做指数逼近，所以收敛时间与帧率
     * 无关：从 20% 甩到 80% 约 55ms 内贴到 1% 以内（60fps 是 4 帧、144fps 是 8 帧）。再快就读不出
     * 平滑，再慢拇指会明显慢半拍。松手另有补写，最终值不受它影响。
     */
    private static final double DRAG_FOLLOW_PER_SECOND = 80.0;

    /**
     * 竖向拖动：拇指按真实帧间隔平滑逼近目标，写增益时按 1% 取整。
     *
     * <p>不读 {@code RenderSystem.getFrameDeltaTime()}：它的单位确是 10ms（{@code Interpolations#calcFrameDelta}
     * 用纳秒差除以 1e7，已对照实现核实），但帧间隔超过 200ms 时会被压成 0.01，也就是卡完那一帧
     * 平滑原地停住；而拖动跟手要的恰恰相反 —— 卡完要追上去。且它只在 HUD 的 {@code onRender2D} 里
     * 更新，所以这里按播放器帧时钟的纳秒差推进。</p>
     */
    private void applyVerticalPosition(double target) {
        long now = SPlayerStyle.frameNanos();
        if (!verticalThumbSampled) {
            // 起手帧：按下即落到指针处（SSlider 的 onPointerDown 也是直接落位），没有「追」的过程。
            verticalThumbSampled = true;
            verticalThumbPosition = target;
        } else {
            verticalThumbPosition = followThumb(verticalThumbPosition, target, now - verticalThumbLastNanos);
        }
        verticalThumbLastNanos = now;
        CloudMusic.setVolume(positionToGain(verticalThumbPosition), true);
    }

    /**
     * 拇指朝目标推进一步的显示位置（纯函数）。按真实帧间隔做指数逼近：帧间隔钳在 0..250ms，
     * 时钟倒退/断档时按 0 算，不让一步跨过头。未起手（{@code from < 0}）时直接落到目标。
     *
     * @param from        当前显示位置（0..1），负数表示尚未起手
     * @param target      目标位置（0..1）
     * @param elapsedNanos 距上一步的纳秒数
     */
    static double followThumb(double from, double target, long elapsedNanos) {
        if (from < 0.0) return target;
        double frameSeconds = Math.min(.25, Math.max(0.0, elapsedNanos / 1_000_000_000.0));
        double follow = 1.0 - Math.exp(-DRAG_FOLLOW_PER_SECOND * frameSeconds);
        return from + (target - from) * follow;
    }

    /** 结束一轮竖向拖动并清空它的全部状态（拖动标志、在途目标、平滑位置、时间基准）。 */
    private void resetVerticalDrag() {
        verticalDragging = false;
        verticalTargetPosition = -1.0;
        verticalThumbPosition = -1.0;
        verticalThumbLastNanos = 0L;
        verticalThumbSampled = false;
    }

    /**
     * 右键切换「播放时压掉原版游戏音乐」的按压沿结算；返回这一帧结束后的按压锁存。
     * 只在悬停且没有模态浮层时结算，避免遮罩下面误穿。
     */
    private static boolean handleDuckerRightClick(boolean hovering, boolean wasPressed) {
        boolean rightDownNow = Mouse.isButtonDown(1);
        if (rightDownNow && hovering && !wasPressed
                && !NCMScreen.getInstance().isModalOverlayActive()) {
            boolean enabled = !VanillaMusicDucker.isEnabled();
            VanillaMusicDucker.setEnabled(enabled);
            DownloadDynamicIsland.showVanillaMusicDucker(enabled);
        }
        return rightDownNow;
    }
}
