package com.muoniumplayer.ui.player;

import com.muoniumplayer.ui.components.control.UiShapes;
import com.muoniumplayer.ui.components.theme.UiColors;
import com.muoniumplayer.ui.components.motion.FrameDelta;
import com.muoniumplayer.ui.components.motion.WidgetFeedback;
import com.muoniumplayer.render.assets.FontManager;
import com.muoniumplayer.render.font.CFontRenderer;
import com.muoniumplayer.ui.components.theme.SettingsMetrics;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.types.RRect;

/**
 * SPlayer-Next 外观在播放器里的落地口径：尺寸换算、语义色与几种反复出现的表面画法。
 *
 * <h2>尺寸</h2>
 * SPlayer 的规格写的是 CSS 像素（UnoCSS 类名，如 {@code h-10.5}、{@code w-60}）。播放器面板在
 * 1920 宽窗口下约 900 逻辑单位宽，而 SPlayer 的参考窗口约 1440 CSS 像素宽，所以统一按
 * {@link #UNIT} 折算：{@code px(42)} 就是 SPlayer 一行导航的高度。
 *
 * <h2>颜色</h2>
 * SPlayer 的配色全部是「语义色 + 透明度」（{@code bg-primary/10}、{@code text-on-surface-variant/50}），
 * 这里一一对应到 {@link PlayerScreen.ColorType}：surface → 页面底色、surfacePanel → 导航底色、
 * onSurface → 主要文字、onSurfaceVariant → 次要文字、primary → 强调色。随主题实时变化，不写死。
 *
 * <p>所有画法都直接落在 Skija 画布上（GPU），不经过 CPU 位图。</p>
 */
public final class SPlayerStyle {

    /** 1 CSS 像素对应的播放器逻辑单位。 */
    public static final double UNIT = 0.6;

    /** 侧栏宽（{@code w-60}）。 */
    public static final double SIDEBAR_WIDTH = px(240);
    /** 顶栏高（{@code h-16}）。 */
    public static final double HEADER_HEIGHT = px(64);
    /** 底部播放栏高（{@code h-20}）。 */
    public static final double BAR_HEIGHT = px(80);
    /** 侧栏 Logo 行高（{@code h-16}）。 */
    public static final double LOGO_HEIGHT = px(64);
    /** 侧栏导航行高（SMenu medium：{@code h-10.5}）。 */
    public static final double NAV_ROW_HEIGHT = px(42);
    /** 带封面的歌单行高（{@code h-13}）。 */
    public static final double NAV_COVER_ROW_HEIGHT = px(52);
    /** 导航行之间的缝（{@code gap-1}）。 */
    public static final double NAV_GAP = px(4);
    /** 圆角：{@code rounded-md / lg / xl}。 */
    public static final double RADIUS_MD = px(SettingsMetrics.RADIUS_MD);
    public static final double RADIUS_LG = px(SettingsMetrics.RADIUS_LG);
    public static final double RADIUS_XL = px(SettingsMetrics.RADIUS_XL);

    private SPlayerStyle() {
    }

    /** CSS 像素 → 逻辑单位。 */
    public static double px(double css) {
        return css * UNIT;
    }

    // ------------------------------------------------------------------
    // 语义色
    // ------------------------------------------------------------------

    /** 内容区底色（surface）。 */
    public static int surface() {
        return PlayerScreen.getColor(PlayerScreen.ColorType.GENERIC_BACKGROUND);
    }

    /** 侧栏、播放栏、卡片底色（surfacePanel）。 */
    public static int panel() {
        return PlayerScreen.getColor(PlayerScreen.ColorType.NAVIGATION_BACKGROUND);
    }

    /** 卡片底色（SCard 的 bg-surface-panel）。 */
    public static int card() {
        return PlayerScreen.getColor(PlayerScreen.ColorType.ELEMENT_BACKGROUND);
    }

    public static int onSurface() {
        return PlayerScreen.getColor(PlayerScreen.ColorType.PRIMARY_TEXT);
    }

    public static int onSurfaceVariant() {
        return PlayerScreen.getColor(PlayerScreen.ColorType.SECONDARY_TEXT);
    }

    public static int primary() {
        return PlayerScreen.getColor(PlayerScreen.ColorType.ACCENT);
    }

    /** 主色实心按钮上的文字色（onPrimary）：按对比度从深浅两端里挑，保证可读。 */
    public static int onPrimary() {
        return NcmExpressivePalette.live().onPrimary() & 0xFFFFFF;
    }

    /**
     * 下拉菜单/浮层底色（SPlayer 的 {@code surfaceBright}）。
     *
     * <p>SPlayer 的 {@code surfaceBright} 永远比它压着的页面<b>亮一档</b>，弹层靠阴影和页面区分。
     * 但「亮一档」必须是<b>主题自己的</b>那一档：直接朝白混会把色相洗掉 —— 深色主题的页面底
     * 本就近灰，再混一半白就只剩一块中性灰（#9B979B），压在紫红主题上像从别的应用里贴过来的。</p>
     *
     * <p>取 {@link NcmExpressivePalette#live() live()} 的 {@code container}：它是主题系统给浮层
     * 准备的语义位（页面底 → surface → 朝控件色混），沿主题色相抬亮，并经过与文字的对比度配对。
     * 用户换主题、调色板、跟随封面时，这一档跟着一起变，不再是一块固定的灰。</p>
     */
    public static int bright() {
        return NcmExpressivePalette.live().container() & 0xFFFFFF;
    }

    /** 给 0xRRGGBB 配上透明度（0..1），再乘上组件自身的整体透明度。 */
    public static int a(int rgb, double alpha, float widgetAlpha) {
        return UiColors.alpha(rgb, alpha, widgetAlpha);
    }

    public static int a(int rgb, double alpha) {
        return a(rgb, alpha, 1f);
    }

    // ------------------------------------------------------------------
    // 字体：SPlayer 的 text-xs/sm/base/lg/xl/2xl/3xl
    // ------------------------------------------------------------------

    /** {@code text-xs}（12px）。 */
    public static CFontRenderer textXs(boolean bold) {
        return bold ? FontManager.pf14bold : FontManager.pf14;
    }

    /** {@code text-sm}（14px）。 */
    public static CFontRenderer textSm(boolean bold) {
        return bold ? FontManager.pf16bold : FontManager.pf16;
    }

    /** {@code text-base}（16px）。 */
    public static CFontRenderer textBase(boolean bold) {
        return bold ? FontManager.pf18bold : FontManager.pf18;
    }

    /** {@code text-lg}（18px）。 */
    public static CFontRenderer textLg() {
        return FontManager.pf20bold;
    }

    /** {@code text-xl}（20px）。 */
    public static CFontRenderer textXl() {
        return FontManager.pf24bold;
    }

    /** {@code text-2xl}（24px）。 */
    public static CFontRenderer text2xl() {
        return FontManager.pf28bold;
    }

    /** {@code text-3xl}（30px）。 */
    public static CFontRenderer text3xl() {
        return FontManager.pf34bold;
    }

    /** 常驻页面标题、分组标题与说明的字阶。每次取当前字体以响应字体重载。 */
    public static CFontRenderer pageTitle() { return text2xl(); }
    public static CFontRenderer sectionHeading() { return textLg(); }
    public static CFontRenderer pageMeta() { return textSm(false); }
    public static final double PAGE_INSET = px(20);
    public static final double TITLE_CENTER = px(26);

    // ------------------------------------------------------------------
    // 画法
    // ------------------------------------------------------------------

    public static void fill(double x, double y, double width, double height, double radius, int argb) {
        UiShapes.fill(x, y, width, height, radius, argb);
    }

    /**
     * 1 像素级细描边，外沿与矩形边界齐平（CSS {@code border} 的口径：描边画在盒子里面）。
     */
    public static void stroke(double x, double y, double width, double height, double radius,
                              double thickness, int argb) {
        UiShapes.stroke(x, y, width, height, radius, thickness, argb);
    }

    public static void circle(double centerX, double centerY, double radius, int argb) {
        UiShapes.circle(centerX, centerY, radius, argb);
    }

    /** 每四个坐标为一条独立的线段。 */
    public static void drawSegments(float[] segments, double thickness, int argb) {
        if (segments.length == 0 || (argb >>> 24) == 0 || SkijaClip.recording()) return;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas != null) canvas.drawLines(segments, SkijaGfx.stroke(argb, thickness));
    }

    public static void line(double x1, double y1, double x2, double y2, double thickness, int argb) {
        if ((argb >>> 24) == 0 || SkijaClip.recording()) return;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return;
        Paint paint = SkijaGfx.stroke(argb, thickness);
        paint.setStrokeCap(PaintStrokeCap.BUTT);
        canvas.drawLine((float) x1, (float) y1, (float) x2, (float) y2, paint);
    }

    /**
     * SCard：{@code bg-surface-panel + border border-primary/20}，悬停时（hoverable）描边提亮一档、
     * 底色叠一层极淡的主色，对应网页上 {@code hover:shadow-md} 带来的「浮起来」。
     */
    public static void card(double x, double y, double width, double height, double radius,
                            float hover, float alpha) {
        fill(x, y, width, height, radius, a(card(), 1.0, alpha));
        if (hover > 0f) {
            fill(x, y, width, height, radius, a(primary(), .035 * hover, alpha));
        }
        stroke(x, y, width, height, radius, px(1), a(primary(), .20 + .08 * hover, alpha));
    }

    /**
     * 一行文字垂直居中时传给 {@code drawString} 的 y。
     *
     * <p>按中日韩字身（「国」）的墨迹带居中，用当前 Skia 字体与回退链的实际字形。同行
     * 中文、数字、拉丁混排时基线一致，不会因为某一行全是小写字母就往上飘。</p>
     */
    public static double centeredTextY(CFontRenderer font, double centerY) {
        return centerY - textCenterOffset(font);
    }

    private static double textCenterOffset(CFontRenderer font) {
        // getGlyphBounds 与实际绘制共用基线，切换字体时也会失效。避免首帧再初始化一套 AWT 字体。
        var ink = font.getGlyphBounds("国");
        return ink == null ? font.getStringHeight("国") * .5 : ink.getTop() + ink.getHeight() * .5;
    }

    /** 在 {@code (x, centerY)} 左对齐、垂直居中地画一行文字，超宽截断。 */
    public static void text(CFontRenderer font, String text, double x, double centerY, double maxWidth, int argb) {
        if ((argb >>> 24) == 0 || text == null || text.isEmpty()) return;
        String shown = maxWidth > 0 ? truncate(font, text, maxWidth) : text;
        font.drawString(shown, x, centeredTextY(font, centerY), argb);
    }

    /**
     * 同 {@link #text}，但在 {@code [x, x + width]} 里<b>水平居中</b>（{@code text-align: center}）。
     *
     * <p>给「图标在上、文字在下」的整块居中状态用：转子、空状态、错误态。那种地方必须用这个，
     * 不能拿左对齐的 {@link #text} 传区域的左边缘 —— 那样图标居中、文字却靠左。</p>
     * 超宽时先截断再居中，和左对齐那一个用的是同一条截断规则与同一个垂直口径。
     */
    public static void textCentered(CFontRenderer font, String text, double x, double centerY, double width, int argb) {
        if ((argb >>> 24) == 0 || text == null || text.isEmpty()) return;
        String shown = width > 0 ? truncate(font, text, width) : text;
        double textWidth = font.getStringWidthD(shown);
        double left = width > 0 ? x + (width - textWidth) * .5 : x - textWidth * .5;
        font.drawString(shown, left, centeredTextY(font, centerY), argb);
    }

    /**
     * 同 {@link #text}，但整段文字按 {@code scale} 缩放后画。
     *
     * <p>给「字号要连续过渡」的标题用：CSS 的 {@code transition-[font-size]} 在两个档位之间逐帧插值，
     * 而字体梯子上只有离散的几档（{@code pf34bold}、{@code pf24bold}……），瞬切会与其余正在平滑变化的
     * 尺寸对不上拍。字形走 Skia 的矢量路径，缩放后按设备尺寸重新光栅化，不会糊。
     * 垂直口径与 {@link #text} 相同（中日韩字身墨迹带居中），只是度量一并乘上比例。</p>
     *
     * @return 画出这段文字实际占的宽度
     */
    public static double textScaled(CFontRenderer font, String text, double x, double centerY,
                                    double maxWidth, int argb, double scale) {
        if ((argb >>> 24) == 0 || text == null || text.isEmpty() || scale <= 0) return 0;
        String shown = maxWidth > 0 ? truncate(font, text, maxWidth / scale) : text;
        double textWidth = font.getStringWidthD(shown) * scale;
        double baseline = centerY - textCenterOffset(font) * scale;
        font.drawString(shown, x, baseline, (float) scale, argb);
        return textWidth;
    }

    /**
     * Tailwind 的 {@code shadow-lg}（SPlayer 的下拉菜单、列表的浮动按钮都带它）：
     * {@code 0 10px 15px -3px rgb(0 0 0 / 0.1), 0 4px 6px -4px rgb(0 0 0 / 0.1)}。
     * 两层「偏移 + 模糊 + 收缩」的黑影，画在给定盒子的<b>下面</b>，调用方紧接着再画盒子本身。
     *
     * <p>CSS 的 blur 半径对应 Skia 的 {@code sigma = blur / 2}；负 spread 是四边内缩，
     * 圆角随之减小且不小于 0。</p>
     */
    public static void shadowLg(double x, double y, double width, double height, double radius, float alpha) {
        if (alpha <= 0f || width <= 0 || height <= 0 || SkijaClip.recording()) return;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return;
        shadowLayer(canvas, x, y, width, height, radius, 0, px(10), px(15), -px(3), .10 * alpha);
        shadowLayer(canvas, x, y, width, height, radius, 0, px(4), px(6), -px(4), .10 * alpha);
    }

    private static void shadowLayer(Canvas canvas, double x, double y, double width, double height, double radius,
                                    double offsetX, double offsetY, double blur, double spread, double alpha) {
        double inset = -spread;
        double w = width - inset * 2, h = height - inset * 2;
        if (w <= 0 || h <= 0) return;
        double r = Math.max(0.0, Math.min(radius + spread, Math.min(w, h) * .5));
        try (Paint paint = new Paint();
             MaskFilter soft = MaskFilter.makeBlur(FilterBlurMode.NORMAL, (float) (blur * .5), true)) {
            paint.setAntiAlias(true);
            paint.setColor((int) Math.round(Math.min(1.0, alpha) * 255.0) << 24);
            paint.setMaskFilter(soft);
            canvas.drawRRect(RRect.makeXYWH((float) (x + inset + offsetX), (float) (y + inset + offsetY),
                    (float) w, (float) h, (float) r), paint);
        }
    }

    // Only overflowing, short UI labels are retained. A font can be retargeted in place.
    private record FittedLabel(long revision, double width, String shown) {}
    private static final java.util.Map<CFontRenderer, java.util.Map<String, FittedLabel>> FITTED =
            new java.util.WeakHashMap<>();

    /** 文字超宽时按宽度截断并加省略号（truncate）。 */
    public static String truncate(CFontRenderer font, String text, double maxWidth) {
        if (text == null) return "";
        if (maxWidth <= 0) return "";
        if (font.getStringWidthD(text) <= maxWidth) return text;
        String ellipsis = "…";
        double budget = maxWidth - font.getStringWidthD(ellipsis);
        if (budget <= 0) return "";
        if (text.length() > 256) return font.trim(text, budget) + ellipsis;
        synchronized (FITTED) {
            var labels = FITTED.computeIfAbsent(font, ignored -> new java.util.LinkedHashMap<>(32, .75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, FittedLabel> eldest) {
                    return size() > 128;
                }
            });
            FittedLabel cached = labels.get(text);
            long revision = font.metricsRevision();
            if (cached != null && cached.revision == revision && cached.width == maxWidth) return cached.shown;
            String shown = font.trim(text, budget) + ellipsis;
            labels.put(text, new FittedLabel(revision, maxWidth, shown));
            return shown;
        }
    }

    private static final java.util.regex.Pattern GRAPHEME = java.util.regex.Pattern.compile("\\X");

    /** 卡片作者可能很长，先给首数留位，再按完整字簇缩短作者。 */
    public static String cardByline(CFontRenderer font, String author, String count, double width) {
        String suffix = " · " + count;
        String name = fitTitle(font, author, width - font.getStringWidthD(suffix));
        if (name.isBlank() || name.equals("…")) return fitTitle(font, count, width);
        String line = name + suffix;
        return font.getStringWidthD(line) <= width ? line : fitTitle(font, count, width);
    }

    /** 仅用于单行标题。按完整字簇截断，避免拆开 emoji 或在字体自带的三个点后再加省略号。 */
    public static String fitTitle(CFontRenderer font, String text, double width) {
        if (text == null || width <= 0) return "";
        String line = text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').strip();
        if (font.getStringWidthD(line) <= width) return line;
        if (font.getStringWidthD("…") > width) return "";
        java.util.regex.Matcher clusters = GRAPHEME.matcher(line);
        int[] ends = new int[line.length() + 1];
        int count = 0;
        while (clusters.find()) ends[++count] = clusters.end();
        int low = 0, high = count;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (font.getStringWidthD(line.substring(0, ends[mid]) + "…") <= width) low = mid;
            else high = mid - 1;
        }
        return line.substring(0, ends[low]) + "…";
    }

    /** 两个颜色之间按比例混合，透明度取前者。 */
    public static int mix(int from, int to, double amount) {
        return NcmExpressivePalette.mix(from, to, amount);
    }

    // PlayerScreen 在渲染线程为整棵控件树采样一次，finally 结束帧内共享。
    private static final double DEFAULT_FRAME_MILLIS = 1000.0 / 60;
    private static final FrameDelta FRAME = new FrameDelta();
    private static boolean frameActive;
    private static double elapsedMillis;

    static void beginFrame(long nowNanos) {
        double delta = FRAME.sample(nowNanos, DEFAULT_FRAME_MILLIS);
        elapsedMillis = delta > 100 ? DEFAULT_FRAME_MILLIS : delta;
        PlayerTheme.beginFrame(nowNanos);
        WidgetFeedback.beginFrame(elapsedMillis);
        frameActive = true;
    }

    static void endFrame() {
        WidgetFeedback.endFrame();
        PlayerTheme.endFrame();
        frameActive = false;
    }

    static boolean isFrameActive() {
        return frameActive;
    }

    public static long frameNanos() {
        return frameActive ? FRAME.lastNanos() : System.nanoTime();
    }

    /** 与 frameNanos 同一采样的单调毫秒时间戳，供按毫秒错峰的侧栏使用。 */
    public static long frameTimeMillis() {
        return frameNanos() / 1_000_000L;
    }

    /** 本帧与上一帧的间隔。 */
    public static double frameMillis() {
        return elapsedMillis;
    }

    public static float approach(float value, float target) {
        return WidgetFeedback.approach(value, target);
    }
}
