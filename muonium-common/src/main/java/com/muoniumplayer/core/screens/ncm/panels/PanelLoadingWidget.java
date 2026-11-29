package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.rendering.svg.SmilSvg;
import com.muoniumplayer.core.rendering.svg.SvgPlayback;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintStrokeCap;

import java.util.function.Supplier;

/**
 * 播放器内容区通用的「正在加载」指示：SPlayer 的 {@code SLoading} 圆弧转子 + 一行说明文字。
 *
 * <p>刻意<b>不画底板</b>：内容区背后是主题背景与液态玻璃，压一层半透明底板会让它看起来像个
 * 阻塞式对话框，而这里想要的是"页面自己在忙"。</p>
 *
 * <h2>与 SPlayer 的对应</h2>
 * <p>{@code SLoading.vue} 是一枚 24 格的 SVG：半径 10、线宽 3、圆头；整圈底环 {@code opacity .2}，
 * 另加一段从 12 点起顺时针 90° 的实弧。页面级用法是 {@code text-4xl text-primary/70}，
 * 即 36 CSS 像素、强调色 70% 不透明；{@code animate-spin} 是 1 秒一圈的线性旋转。</p>
 *
 * <p>转子本身只有一条颜色（{@code currentColor}），底环的 20% 是画在它<b>内部</b>的固定透明度。
 * 所以调用方给的透明度是「实弧」的浓度，底环永远是它的五分之一。</p>
 *
 * <h3>两种用法</h3>
 * <ul>
 *   <li>作为控件加进面板：布局照常走 {@code setBounds} / {@code setAlpha}，{@link #onRender} 自己画；</li>
 *   <li>不进控件树、由外部直接画（{@link PanelStateWidget}）：持有一个实例，每帧调 {@link #paint}。
 *       角度存在实例上，所以两种用法都是与帧率无关的匀速旋转。</li>
 * </ul>
 */
public final class PanelLoadingWidget extends AbstractWidget<PanelLoadingWidget> {

    /** SVG 的 {@code viewBox}：0 0 24 24。 */
    private static final double VIEW_BOX = 24.0;
    /** 圆心到描边中线的半径（{@code r="10"}）。 */
    private static final double RADIUS = 10.0;
    /** 线宽（{@code stroke-width="3"}）。 */
    private static final double STROKE = 3.0;
    /** 底环透明度（{@code opacity="0.2"}），相对实弧。 */
    private static final double TRACK_ALPHA = .2;
    /** 实弧扫过的角度：{@code M12 2 A10 10 0 0 1 22 12} 是从 12 点到 3 点的一象限。 */
    private static final float SWEEP_DEGREES = 90f;
    /** 起始角：12 点方向。画布的 0° 在 3 点，所以是 -90°。 */
    private static final float START_DEGREES = -90f;
    /** 页面级转子在 SPlayer 里的边长（{@code text-4xl}）。 */
    public static final double PAGE_SIZE = SPlayerStyle.px(36);
    /** 页面级转子在 SPlayer 里的不透明度（{@code text-primary/70}）。 */
    public static final double PAGE_ALPHA = .70;

    /** 每转一圈用的真实毫秒（{@code animate-spin} 的 1s，线性）。 */
    private static final double PERIOD_MILLIS = 1000.0;

    /** 文字基线相对转子中心的下移：转子下沿 + {@code mb-4}。 */
    private static final double TEXT_DROP_BELOW_ROTOR = RADIUS + STROKE * .5 + 16.0;

    /**
     * 换成动画图标时，图标方格取多大。
     *
     * <p>这里量的是<b>素材自己的比例</b>，不是"转子多大我就多大"。{@code search.svg} 的墨迹盒
     * 有 230 个文档单位，而笔画只有 2 个单位 —— 塞进 26 的方格，笔画就剩 0.23 设备像素，
     * 加上素材自身 26%~55% 的淡入淡出，实测是什么都看不见的（引擎确实画了，画布上什么都没有）。
     * 64 是实拍看过之后定的：笔画回到约 0.56 设备像素，抗锯齿之后仍然连得成线。</p>
     */
    private static final double ANIMATED_ICON_BOX = 64.0;

    /** 动画图标下面留这么多给那一行字：插画自己有留白，不用再抬 12。 */
    private static final double TEXT_DROP_BELOW_ICON = 16.0;

    private final Supplier<String> text;
    /** 当前转角（度）。按真实毫秒推进，见 {@link #advanceRotation}。 */
    private float rotation;
    /** 上一次推进转角的时刻；{@code 0} = 这一轮还没转过。 */
    private long lastRotationNanos;
    private boolean spinning = true;
    private SmilSvg icon;
    private boolean iconTinted = true;
    private SvgPlayback iconPlayback;

    public PanelLoadingWidget(String text) {
        final String fixed = text == null ? "" : text;
        this.text = () -> fixed;
    }

    /** 文案会变时用这个重载（例如状态页要显示点的是哪一项）。 */
    public PanelLoadingWidget(Supplier<String> text) {
        this.text = text == null ? () -> "" : text;
    }

    /**
     * 关掉转子、只留那一行字。用于「获取失败」这类终态提示 —— 转子的含义是"还在忙"，
     * 配在失败文案后面等于自相矛盾。
     */
    public PanelLoadingWidget setSpinning(boolean spinning) {
        this.spinning = spinning;
        return this;
    }

    /**
     * 把转子换成一枚<b>动画矢量图标</b>。
     *
     * <p>现在只有搜索结果页在用（{@code search.svg} 的取景框 + 放大镜）。别的页面照旧走转子：
     * 这份控件是主页、发现页、状态页共用的，一处改动会一起变，不能顺手全换。</p>
     *
     * @param tint true 时整枚图标染成主题强调色 —— {@code search.svg} 的笔画是写死的黑色，
     *             不染的话在深色主题下就是一块看不见的东西。
     */
    public PanelLoadingWidget setAnimatedIcon(SmilSvg icon, boolean tint) {
        this.icon = icon;
        this.iconTinted = tint;
        this.iconPlayback = icon == null ? null : SvgPlayback.looping(icon);
        return this;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        paint(this.getX(), this.getY(), this.getWidth(), this.getHeight(), this.getAlpha(), this.spinning);
    }

    /**
     * 在给定矩形的中心画一枚转子和一行文字，并推进转角。
     *
     * <p>设过 {@link #setAnimatedIcon} 且真画得出来时，画的是那幅动画插画而不是转子，
     * 文字同时落到插画下沿之外 —— 见 {@link #ANIMATED_ICON_BOX}。</p>
     *
     * <p>转角按<b>真实毫秒</b>推进（见 {@link #advanceRotation}），不是"每帧固定加几度"：
     * 掉帧时转子走大步而不是变慢。</p>
     *
     * @param alpha    0..1；调用方负责淡入淡出，{@code <= .015} 时连角度都不推进（不可见就别转）
     * @param spinning {@code false} 只画那一行字。失败提示不该配着转子 ——
     *                 转子的含义是"还在忙"，配在"获取失败"后面等于自相矛盾
     */
    public void paint(double x, double y, double width, double height, float alpha, boolean spinning) {
        paint(x, y, width, height, alpha, spinning, PAGE_SIZE, (float) PAGE_ALPHA);
    }

    /**
     * 同上，但转子的边长与不透明度由调用方指定。
     *
     * @param size      转子方格边长（SVG 的 24 格缩放到这么大）
     * @param intensity 实弧的不透明度（0..1）；底环固定是它的 {@link #TRACK_ALPHA}
     */
    public void paint(double x, double y, double width, double height, float alpha, boolean spinning,
                      double size, float intensity) {
        if (alpha <= .015f) return;

        double centerX = x + width * .5;
        double centerY = y + height * .5;
        double textBaseline = centerY + TEXT_DROP_BELOW_ROTOR * (size / PAGE_SIZE);

        if (spinning) {
            int accent = NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
            // 动画图标画不出来（素材缺失、这一帧不在 Skija 里）就退回转子：
            // 「正在加载」这件事不能因为一枚图标整个看不见。
            if (drawAnimatedIcon(centerX, centerY, alpha, accent)) {
                // 插画占的是整块中央，文字得落在它的下沿之外，不然两样叠在一起。
                textBaseline = y + height * .5 + ANIMATED_ICON_BOX * .5 + TEXT_DROP_BELOW_ICON;
            } else {
                drawRotor(centerX, centerY, size, alpha * intensity, accent);
            }
        }

        String label = text.get();
        if (label == null || label.isEmpty()) return;
        double textWidth = FontManager.pf14.getStringWidthD(label);
        FontManager.pf14.drawString(label, centerX - textWidth * .5, textBaseline,
                RenderSystem.reAlpha(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT), alpha));
    }

    // ---- 行内转子：SPlayer 列表底部的「加载中」 ----
    /** {@code size-3.5}。 */
    public static final double INLINE_SIZE = SPlayerStyle.px(14);
    /** {@code gap-2}。 */
    private static final double INLINE_GAP = SPlayerStyle.px(8);
    /** 文字 {@code text-on-surface-variant/50}。 */
    private static final float INLINE_TEXT_ALPHA = .50f;
    /** {@code py-3}：一行的上、下内边距，行内容取 {@code text-sm} 的行高。 */
    public static final double INLINE_HEIGHT = SPlayerStyle.px(12) * 2 + SPlayerStyle.px(20);

    /**
     * 转子在左、文字在右，整组在给定矩形的正中。对应 SPlayer {@code SongList} / {@code CoverList}
     * 底部 {@code loadingMore} 的那一行：{@code py-3 flex items-center justify-center gap-2 text-sm
     * text-on-surface-variant/50}，转子 {@code size-3.5 text-primary/70}。
     *
     * <p>和 {@link #paint} 的区别只有一个：那边是转子在上、文字在下的整页居中（页面首次加载），
     * 这边是横排的一行（列表已经在屏幕上，只是在往后翻）。转子本身是同一枚。</p>
     */
    public void paintInline(double x, double y, double width, double height, float alpha) {
        if (alpha <= .015f) return;
        String label = text.get();
        double textWidth = label == null || label.isEmpty() ? 0.0
                : SPlayerStyle.textSm(false).getStringWidthD(label);
        double content = INLINE_SIZE + (textWidth > 0.0 ? INLINE_GAP + textWidth : 0.0);
        double cursor = x + (width - content) * .5;
        double centerY = y + height * .5;
        drawRotor(cursor + INLINE_SIZE * .5, centerY, INLINE_SIZE, alpha * (float) PAGE_ALPHA,
                NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
        if (textWidth > 0.0) {
            SPlayerStyle.text(SPlayerStyle.textSm(false), label, cursor + INLINE_SIZE + INLINE_GAP, centerY,
                    Math.max(1.0, x + width - (cursor + INLINE_SIZE + INLINE_GAP)),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), INLINE_TEXT_ALPHA, alpha));
        }
    }

    /**
     * 推进并返回本帧转角。{@code animate-spin} 是线性匀速，所以角度只取决于真实流逝的时间；
     * 单帧最多认 {@link #MAX_FRAME_MILLIS}，切后台回来不要一口气补转半分钟。
     */
    private float advanceRotation() {
        final long now = System.nanoTime();
        final long previous = this.lastRotationNanos;
        this.lastRotationNanos = now;
        if (previous == 0L) return this.rotation;
        final double deltaMillis = Math.min(MAX_FRAME_MILLIS,
                Math.max(0.0, (now - previous) / 1_000_000.0));
        this.rotation = (float) ((this.rotation + deltaMillis * 360.0 / PERIOD_MILLIS) % 360.0);
        return this.rotation;
    }

    /** 一帧最多认的毫秒数。 */
    private static final double MAX_FRAME_MILLIS = 64.0;

    /** @return 真的画了才 true；没设图标或画不出来都 false，交给转子兜底。 */
    private boolean drawAnimatedIcon(double centerX, double centerY, float alpha, int accent) {
        if (icon == null || iconPlayback == null) {
            return false;
        }
        return icon.drawIn(centerX - ANIMATED_ICON_BOX * .5, centerY - ANIMATED_ICON_BOX * .5,
                ANIMATED_ICON_BOX, ANIMATED_ICON_BOX, iconPlayback.time(), alpha, iconTinted ? accent : 0);
    }

    /**
     * 推进本实例的转角后画转子，见 {@link #paintRotor}。
     */
    private void drawRotor(double centerX, double centerY, double size, float alpha, int accent) {
        paintRotor(centerX, centerY, size, this.advanceRotation(), alpha, accent);
    }

    /**
     * 画 SPlayer 的 {@code SLoading}：一整圈 20% 的底环，上面叠一段 90° 的实弧。
     *
     * <p>这是全播放器唯一一份转子的画法 —— 页面级加载态（{@link PanelStateWidget}）、按钮的
     * {@code loading} 态和别的「正在加载」指示都调它，不要各处再写一遍，否则转速、圆头、
     * 底环浓度迟早会分叉。</p>
     *
     * <p>底环画<b>整圈</b>、实弧叠在它上面，这是 SVG 的原样：{@code <circle opacity=".2">} 是整圈，
     * {@code <path>} 那一段实弧压在上面。两者重叠处确实是两者相加的浓度（约 76%），网页上
     * 就是这么显示的 —— 刻意不去「修正」它。</p>
     *
     * @param size      转子方格边长（SVG 的 24 格缩放到这么大）
     * @param rotation  当前转角（度），顺时针
     * @param alpha     实弧的不透明度（0..1）；底环固定是它的 {@link #TRACK_ALPHA}
     * @param accent    强调色；透明度由 {@code alpha} 决定，颜色自带的 alpha 位不参与
     */
    public static void paintRotor(double centerX, double centerY, double size, float rotation,
                                  float alpha, int accent) {
        // 和改动前一样：几乎透明（≤ .004）就整枚不画。reAlpha 是截断，.004 * 255 = 1，
        // 留下的那 1/255 肉眼不可见，却照常走一遍描边。
        if (alpha <= .004f) return;
        paintRotor(centerX, centerY, size, rotation,
                RenderSystem.reAlpha(accent, alpha * (float) TRACK_ALPHA),
                RenderSystem.reAlpha(accent, alpha));
    }

    /**
     * 同 {@link #paintRotor(double, double, double, float, float, int)}，但颜色<b>自带透明度</b>：
     * 实弧用它原样，底环取它的 {@link #TRACK_ALPHA}。
     *
     * <p>给按钮的 {@code loading} 态用 —— 那里的墨色本来就跟着悬停、禁用在变（比如禁用时 40%），
     * 走上面那个入口的话这部分透明度会被丢掉，按钮一淡出转子反而变实。</p>
     *
     * <p>名字故意和上面那个不同：两个入口都是六个参数，只差最后一个是 {@code float} 还是
     * {@code int}，同名的话调用点读不出用的是哪一种透明度语义。</p>
     *
     * @param argb 实弧的颜色，带 alpha；alpha 为 0 时什么都不画
     */
    public static void paintRotorArgb(double centerX, double centerY, double size, float rotation, int argb) {
        paintRotor(centerX, centerY, size, rotation, SkijaGfx.mulAlpha(argb, (float) TRACK_ALPHA), argb);
    }

    /** 两个公开入口最后都落到这里：{@code track}/{@code arc} 是已经算好透明度的两个颜色。 */
    private static void paintRotor(double centerX, double centerY, double size, float rotation,
                                   int track, int arc) {
        if (!SkijaGfx.active()) return;
        Canvas canvas = SkijaGfx.canvas();
        // 颜色本身不设闸：纯黑也是合法的，只看透明度。实弧透明就整枚不画（底环只是它的 20%）。
        if (canvas == null || (arc >>> 24) == 0) return;

        final double scale = size / VIEW_BOX;
        final float radius = (float) (RADIUS * scale);
        final float stroke = (float) (STROKE * scale);
        // Canvas.drawArc 的椭圆是「左上角 + 右下角」两对坐标，不是「左上角 + 宽高」。
        // 两种写法参数个数、类型完全一样，传错了照样编译通过 —— 但圆心会偏到 (cx + r, cy + r)、
        // 椭圆放大一倍。这里同时给出 left/top/right/bottom，别改成直径。
        final float left = (float) (centerX - radius);
        final float top = (float) (centerY - radius);
        final float right = (float) (centerX + radius);
        final float bottom = (float) (centerY + radius);

        // 底环：整圈，圆头无所谓（首尾相接）。线宽与实弧相同，所以外沿对齐。
        Paint ring = SkijaGfx.stroke(track, stroke);
        canvas.drawArc(left, top, right, bottom, 0f, 360f, false, ring);

        // 实弧：从 12 点起顺时针 90°，圆头。
        Paint head = SkijaGfx.stroke(arc, stroke);
        head.setStrokeCap(PaintStrokeCap.ROUND);
        canvas.drawArc(left, top, right, bottom, START_DEGREES + rotation, SWEEP_DEGREES, false, head);

        // 端点复位：描边画具是共享的那一支，圆头留给同一帧后面的描边会画出圆角矩形。
        // 也不要 close() 它 —— 那是缓存里的同一支，关掉之后同帧后面所有描边都会出问题。
        head.setStrokeCap(PaintStrokeCap.BUTT);
    }
}
