package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.screens.ncm.LyricLine;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.rendering.font.GpuTextGlow;
import com.muoniumplayer.core.rendering.font.MotionTextMasks;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaTrailRenderer;
import com.muoniumplayer.render.skija.GlGlyphWorker;

import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ImageInfo;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 3D 世界歌词「现代化风格」的字形图集 —— 每个字符一格，Skija 高分辨率烘焙。
 *
 * <h2>为什么是逐字图集而不是整行贴图</h2>
 * 渲染编排器（{@link WorldLyricsRenderer#drawRow}）的逐字循环是行为核心：逐字淡入、
 * word pop 的按词回弹、入出场的每字落位都发生在每个字形自己的变换里。整行贴图会把
 * 这些全部焊死。现代化风格的参照实现（CjkFont 口径）同样是逐字图集。
 *
 * <h2>烘焙与坐标口径</h2>
 * <p>每个字符用烘焙字体（{@link #bakeFont}，界面正文字体的
 * {@code LYRIC_SIZE * BAKE_SCALE = 50px} 派生档，见 {@link CFontRenderer#deriveAtSize}）
 * 在离屏 Skija 位图上光栅化；世界侧绘制时除回 {@link GlyphCell#scale} 缩到设计像素 ——
 * 5 倍超采样，放大不糊、缩小发丝级抗锯齿。</p>
 *
 * <p>格子内部布局（烘焙像素）：四周 {@code pad} 留白，字位框（lineBox）从
 * {@code (pad, pad)} 开始 —— CFontRenderer 的绘制口径是「y 为行顶参考线、内部按
 * y-2 落基线」，所以传 {@code yTop = pad + 2} 让墨迹顶正好落在 pad。
 * 格子的 (inkX, inkY) = (pad, pad) 就是「字形顶点」在格内的位置，世界侧把
 * billboard 上的字形坐标 (x, y)（buildGlyphs 的字顶口径）对到这一格的 (inkX, inkY)。</p>
 *
 * <p>发光走<b>晕/墨分离</b>：墨格（{@link #getInkCell}）只烘字本体、保持锐利；
 * 晕格（{@link #getGlowCell}）只烘高斯光形（{@link TextGlow#drawGlowOn}），渲染层
 * 把晕格 quad 画在墨格之下、以<b>加色</b>混合 —— 光晕真正「照亮」背景而不是像
 * alpha 混合那样把背景压成灰雾。两格以同一 (x,y) 锚点对齐，pad 差就是光晕外圈。
 * 强度只应用一次。宿主可选择白色墨格配顶点着色，晕格仍烘入光色。</p>
 *
 * <h2>页与淘汰</h2>
 * <p>格子 shelf-packing 进 1024² 的页，常规上限 {@link #MAX_PAGES}，GPU 绘光交接时最多额外两页。
 * 字体热切换时旧页只供预算耗尽的字形过渡，仍计入页上限。
 * 栅格化用 Skija，纹理的创建、上传和删除由各树 {@link Host} 负责。</p>
 */
public final class LyricGlyphAtlas {

    /** 世界歌词设计字号（文字像素，billboard 内坐标口径），WorldLyricsState.LYRIC_SIZE。 */
    private static final float DESIGN_SIZE = WorldLyricsState.LYRIC_SIZE;

    /** 烘焙超采样倍率（默认 5×）：运行时可变（画质档位），setter 触发全图集重建。 */
    private static volatile int bakeScale = 5;

    /** 当前烘焙超采样倍率（运行时档位）。热路径每帧每字除一次 —— 读 volatile int。 */
    public static int bakeScale() {
        return bakeScale;
    }

    /** 无发光时的最小留白（烘焙像素）——防边缘裁切的最小余量，随档派生。 */
    private static int minPadBake() {
        return 2 * bakeScale;
    }

    /**
     * 设置烘焙超采样档位（画质档：4=流畅 / 5=标准 / 6=高清 / 7=极致）。
     * 档位变化全量作废图集（含烘焙字体与 advance 缓存）——切档瞬间第一句
     * 字形按帧预算逐格"长出"，与字体切换同一通路，不渐进混合两种分辨率。
     * 同值调用零成本。
     */
    public static void setBakeScale(int scale) {
        int s = Math.max(3, Math.min(8, scale));
        if (s == bakeScale) return;
        bakeScale = s;
        invalidateAll();
    }

    /**
     * 应用「渲染画质」设置：0 = 自动（由树侧按帧缓冲高度解析后传入具体倍率，
     * 4~7 = 手动档直通）。设置界面循环切换与存档加载都走这里 —— 图集只认
     * 最终倍率，不感知"自动/手动"的区分。
     */
    public static void applyQualityTier(int tier) {
        // tier==0 的自动解析由调用方（树侧设置 UI / 帧头同步）完成：
        // 共享层不做分辨率读取（MC 依赖只在版本树的 compat 层），传入具体倍率。
        if (tier >= 4) {
            setBakeScale(tier);
        }
    }

    /** 兼容保留：默认档常量口径（新代码请用 {@link #bakeScale()}）。 */
    public static final int BAKE_SCALE = 5;

    /** 页边长（烘焙像素）。CJK 50px 字形连发光留白约 150px 见方，一页约 36 格。 */
    public static final int PAGE_SIZE = 1024;

    /** 常规 8 页，每页 4 MiB。快歌绘光按需允许额外两页，分配失败不反复探测。 */
    public static final int MAX_PAGES = 8;
    private static final int TRAIL_EXTRA_PAGES = Math.max(0, Math.min(2,
            Integer.getInteger("muonium.lyrics3d.extraPages", 2)));
    private static volatile boolean reserveFailed;

    /** 绘光启用时供窗口光晕缓存使用，低显存配置和已拒绝额外页的设备沿用原预算。 */
    public static int huiguangReservePages() {
        return !reserveFailed && WorldLyricsSettings.prepareTrails() ? TRAIL_EXTRA_PAGES : 0;
    }

    /** 树侧纹理宿主；null = 现代档不可用（渲染层回退像素字）。 */
    public interface Host {
        /** 建一个 width×height 的空页（内容须为透明黑），返回树侧寻址句柄。 */
        Object createPage(int width, int height);

        /** 把一格像素上传到页的 (x,y)；pixelsAbgr 是「可直传 GL_BGRA/
         *  UNSIGNED_INT_8_8_8_8_REV」的 ARGB int（与项目 DynamicTexture 同口径）。 */
        void uploadCell(Object page, int x, int y, int w, int h, int[] pixelsArgb);

        /** 仅限在 uploadCell 返回前已完整复制输入、且不保留数组引用的宿主。 */
        default boolean acceptsBorrowedPixels() { return false; }

        /** Only hosts applying inkVertexRgb at both submission sites may opt in. */
        default boolean supportsInkTint() { return false; }

        /** Only hosts with a current GPU context and a writable page may opt in. */
        default boolean supportsGpuGlow() { return false; }

        /** A host can keep the worker ready while uploads are restricted to a world pass. */
        default boolean preparesGpuGlow() { return supportsGpuGlow(); }

        default boolean drawGpuGlow(Object page, int x, int y, GpuTextGlow glow) { return false; }

        /** 删页并释放显存。 */
        void deletePage(Object page);
    }

    private static volatile Host host;

    /** 烘焙字体（50px 派生档）。懒建；字体切换（{@link #onFontChanged}）后重建。 */
    private static volatile CFontRenderer bakeFont;

    private static final Object LOCK = new Object();
    private static final InkPrewarm INK_PREWARM = new InkPrewarm();
    private static final List<Page> PAGES = new ArrayList<>();
    /** 已提交的世界几何可能延迟消费，解绑的页要等到下一帧才能删除。 */
    private static final List<RetiredPage> RETIRED_PAGES = new ArrayList<>();
    /** 缓存键 → 格子。 */
    private static final Map<CellKey, GlyphCell> CELLS = new HashMap<>(256);
    // 锁内直查，冲突时回查 CELLS。只引用现有格子，换代和驱逐时一起清空。
    private static final GlyphCell[] HOT_INK = new GlyphCell[512];
    private static final GlyphCell[] HOT_GLOW = new GlyphCell[1024];

    private static void clearHotCells() {
        java.util.Arrays.fill(HOT_INK, null);
        java.util.Arrays.fill(HOT_GLOW, null);
    }

    private static long useSequence;
    private static long frameStartUse;
    // 只保留上一代。正常命中不走旧键查找，连续一整帧没有借用就回收。
    private static final int FONT_TRANSITION_FRAMES = 32;
    private static int transitionFrames;
    private static boolean borrowedPrevious;
    /** Ultra 的形状只依赖字形与真实扩散值，颜色/强度变体不重复光栅化和卷积。 */
    private static final Map<String, BloomGlyph> BLOOM_FIELDS = new LinkedHashMap<>(128, .75f, true);
    private static final int BLOOM_FIELD_ENTRIES = 64;

    private static final class RetiredPage {
        final Host host;
        final Page page;

        RetiredPage(Host host, Page page) {
            this.host = host;
            this.page = page;
        }
    }
    private static final long BLOOM_FIELD_FLOAT_BUDGET = 4L * 1024 * 1024;
    private static long bloomFieldFloats;

    static final class BloomGlyph {
        final TextGlow.BloomGlowField field;
        final int pad, inkHeight;
        final float advance;

        BloomGlyph(TextGlow.BloomGlowField field, int pad, int inkHeight, float advance) {
            this.field = field;
            this.pad = pad;
            this.inkHeight = inkHeight;
            this.advance = advance;
        }

        int[] shade(float strength, int rgb) {
            int[] pixels = TextGlow.shadeBloomGlowPixels(field, strength, TextGlow.bloomKeyColor(rgb));
            if (pixels != null) {
                for (int row = 0; row < pixels.length; row += field.width) {
                    LyricBitmap.extendRow(pixels, row, row + field.width);
                }
            }
            return pixels;
        }
    }

    /** 字体世代：invalidateAll 自增，进缓存键防跨世代复用。 */
    private static volatile int fontGeneration;
    private static int glFieldGeneration;

    /** 行级光晕、画布等派生缓存也用这个代数判定失效。 */
    public static int fontGeneration() {
        return fontGeneration;
    }

    /** 按格型分别限制次数和耗时，所有类型另受总耗时闸约束；已开始的单格不抢占。 */
    private static final int BAKES_PER_FRAME_BUDGET = 2;
    private static final long BAKE_NANOS_BUDGET = 2_000_000L;
    private static final int INK_BAKES_PER_FRAME_BUDGET = 4;
    private static final long INK_BAKE_NANOS_BUDGET = 2_000_000L;
    private static final int DECOR_BAKES_PER_FRAME_BUDGET = 1;
    private static final long DECOR_BAKE_NANOS_BUDGET = 1_000_000L;
    private static final long TOTAL_BAKE_NANOS_BUDGET = resolveTotalBakeNanosBudget();

    private static long resolveTotalBakeNanosBudget() {
        int us = Integer.getInteger("muonium.lyrics3d.bakeBudgetUs", 2000);
        if (us < 500) us = 500;
        else if (us > 15000) us = 15000;
        return us * 1000L;
    }

    private static long totalBakeNanosThisFrameLocked() {
        return inkBakeNanosThisFrame + bakeNanosThisFrame + decorBakeNanosThisFrame;
    }
    /**
     * 预算记账。帧边界由 {@link #beginFrame()} 显式重置 —— <b>不能用 nanoTime
     * 当帧标记</b>：之前写的是「每次取格现读 nanoTime，与上次不相同就认为换了
     * 一帧」，而 nanoTime 每次调用天然唯一，条件恒真 → 计数每格都清零，
     * 预算形同虚设（换句首帧一次性同步烘几十格，掉帧尖峰）。
     */
    private static int inkBakesThisFrame;
    private static long inkBakeNanosThisFrame;
    private static int decorBakesThisFrame;
    private static long decorBakeNanosThisFrame;
    private static int bakesThisFrame;
    private static long bakeNanosThisFrame;
    // 每帧只读一次时钟，命中格子只需复制帧时间。冷页可分帧回收，热页继续防抖。
    private static final long PAGE_GRACE_NANOS = 1_000_000_000L;
    private static long frameNanos = System.nanoTime();
    private static long lastEvictNanos = frameNanos - PAGE_GRACE_NANOS;

    private LyricGlyphAtlas() {
    }

    /** Resolve the nested layout, key and font classes on the worker, without running initializers. */
    public static void preloadAnimationClasses() {
        for (Class<?> type : new Class<?>[]{LyricGlyphAtlas.class, WorldLyricsState.class, WorldLyricsRenderer.class,
                CadenzaMotion.class, HuiguangMotion.class, HuiguangTrailCanvas.class, SplitLines.class,
                CFontRenderer.class, MotionTextMasks.class, GpuTextGlow.class, TextGlow.class,
                SkijaGfx.class, SkijaTrailRenderer.class, GlGlyphWorker.class, LyricBitmap.class,
                Bitmap.class, io.github.humbleui.skija.Pixmap.class, io.github.humbleui.skija.TextBlobBuilder.class,
                io.github.humbleui.skija.TextBlob.class}) {
            type.getNestMembers();
        }
    }

    public static void setHost(Host h) {
        if (host == h) return;
        synchronized (LOCK) {
            if (host == h) return;
            // 页句柄属于创建它的宿主，不能在切换后交给新宿主绘制或释放。
            // 首张页分配前也可能已有 CPU 遮罩或正在计算的预热任务。
            if (!PAGES.isEmpty() || upcoming != null || !BLOOM_FIELDS.isEmpty()) invalidateAll();
            host = h;
        }
    }

    /**
     * 帧头调用（渲染线程，每帧一次）：重置帧内烘焙预算计数，并释放上一帧已经
     * 脱离缓存的页。图形提交可能延迟到本帧后段消费；不能在本帧换页/失效时立即
     * 删除纹理，否则旧 quad 会解析到缺失材质。
     */
    public static void beginFrame() {
        List<RetiredPage> retired = null;
        // 字体失效通知可以来自别的线程，原生图像由渲染线程在下一帧清理。
        int generation = fontGeneration;
        if (glFieldGeneration != generation) {
            GpuTextGlow.releaseGlFields();
            glFieldGeneration = generation;
        }
        synchronized (LOCK) {
            INK_PREWARM.acceptMetrics(bakeFont, glowFont);
            frameNanos = System.nanoTime();
            idleSince = Long.MIN_VALUE;
            bakesThisFrame = 0;
            bakeNanosThisFrame = 0;
            inkBakesThisFrame = 0;
            inkBakeNanosThisFrame = 0;
            decorBakesThisFrame = 0;
            decorBakeNanosThisFrame = 0;
            prewarmedThisFrame = false;
            haveWindow = false;
            waitingForPage = false;
            frameStartUse = useSequence;
            if (transitionFrames > 0) {
                if (!borrowedPrevious || --transitionFrames == 0) retirePreviousLocked();
                borrowedPrevious = false;
            }
            if (!RETIRED_PAGES.isEmpty()) {
                retired = new ArrayList<>(RETIRED_PAGES);
                RETIRED_PAGES.clear();
            }
        }
        if (retired != null) deletePages(retired);
    }

    /**
     * 图集是否可用（宿主装配 + 烘焙字体就绪）。绘光模式用它区分
     * 「预算内暂时没烘出来」（跳过该字，等下一帧补齐）与「图集整体不可用」
     * （回退像素字）—— 后者才该回退。
     */
    public static boolean isFunctional() {
        synchronized (LOCK) {
            ensureBakeFontLocked();
            return host != null && bakeFont != null && bakeFont.fontHeight > 0;
        }
    }

    public static Host host() {
        return host;
    }

    /** 一格字形。坐标全部是烘焙像素；世界侧除以 {@link GlyphCell#scale} 得设计像素。 */
    public static final class GlyphCell {
        /** 树侧页句柄（Host.createPage 的返回值）。 */
        public final Object page;
        /** 格子在页内的像素框（UV = 框 ÷ PAGE_SIZE）。 */
        public final int x, y, w, h;
        /** 字形顶点在格内的位置 = 留白 (pad, pad)。世界侧：quad 左上 = (x - inkX, y - inkY)。 */
        public final int inkX, inkY;
        /** 字形 advance（烘焙像素）——绘制后 x 的前进量，与量宽同口径。 */
        public final float advance;
        /** 字位框高（烘焙像素，= 烘焙字体 lineBox），诊断用。 */
        public final int inkHeight;
        /** 本格烘焙域倍率：墨格 = bakeScale（5× 超采样）；Ultra 晕格 = 4×（HDR bloom 低频域）。
         * 世界侧 quad 尺寸按各自 scale 折算 —— 晕/墨两格域不同，绝不能共用一个除数。 */
        public final int scale;

        // Fixed for this atlas slot. Shared by shadow, light and foreground submissions.
        final float padX, padY, designWidth, designHeight, halfAdvance, halfHeight;
        final int uvStart, uvEnd;
        private final Page owner;
        private CellKey key;
        private long lastUse;

        private void touch() {
            owner.touch();
            lastUse = owner.lastUse;
        }

        GlyphCell(Page owner, int x, int y, int w, int h,
                  int inkX, int inkY, float advance, int inkHeight, int scale) {
            this.owner = owner;
            this.lastUse = owner.lastUse;
            this.page = owner.handle;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.inkX = inkX;
            this.inkY = inkY;
            this.advance = advance;
            this.inkHeight = inkHeight;
            this.scale = scale;
            float inv = 1f / scale;
            padX = inkX * inv;
            padY = inkY * inv;
            designWidth = w * inv;
            designHeight = h * inv;
            halfAdvance = advance * inv * .5f;
            halfHeight = inkHeight * inv * .5f;
            uvStart = LyricDrawList.coords((x + .5f) / PAGE_SIZE, (y + .5f) / PAGE_SIZE);
            uvEnd = LyricDrawList.coords((x + w - .5f) / PAGE_SIZE, (y + h - .5f) / PAGE_SIZE);
        }
    }

    /** shelf 打包的一个页。包内可见供测试。 */
    static final class Page {
        final Object handle;
        // 记录曾入页的字符。原位替换后允许保守地多保护，直到整页回收。
        final BitSet characters = new BitSet();
        GlyphCell vacant;
        final int width, height;
        /** shelf 游标：当前 shelf 的起始 y 与高度、下一格的 x。 */
        int shelfX;
        int shelfY;
        int shelfH;
        // 动效大晕格排完一行后，右侧余宽往往还能纵排一列正文。
        // 主区与侧列各自推进，不能让墨格撑高晕格行，也不能让换行覆盖侧列。
        int shelfLimit, columnY;
        boolean inkPage;
        // 只比较先后顺序。格子持有归属页，命中不再读时钟和遍历所有页。
        long lastUse;
        long lastUseNanos = frameNanos;
        boolean previousFont;
        GlGlyphWorker.Destination destination;

        void touch() {
            lastUse = ++useSequence;
            lastUseNanos = frameNanos;
        }

        Page(Object handle, int width, int height) {
            this.handle = handle;
            this.width = width;
            this.height = height;
            shelfLimit = width;
        }

        void splitForGlow(int cellWidth) {
            int pitch = cellWidth + CELL_GAP;
            if (pitch > 0 && pitch <= width) shelfLimit = width / pitch * pitch;
        }

        int[] probeColumn(int w, int h) {
            if (shelfLimit + w + CELL_GAP > width || columnY + h + CELL_GAP > height) return null;
            return new int[]{shelfLimit, columnY};
        }

        /** 格间空隙（烘焙像素），与 UV 半像素内缩一起防止渗色。 */
        static final int CELL_GAP = 2;

        /**
         * 在 (w,h) 格子的位置上探一个落点，不真正占用；放不下返回 null。
         * 返回 {x, y}。真正推进游标由 {@link #commit} 做 —— 烘焙成功才占用，
         * 失败不留洞。
         */
        int[] probe(int w, int h) {
            if (w > shelfLimit || h > height) return null;
            // 当前 shelf 放得下？（格间空隙计入占用）
            if (shelfX + w + CELL_GAP <= shelfLimit && shelfY + Math.max(shelfH, h + CELL_GAP) <= height) {
                return new int[] {shelfX, shelfY};
            }
            // 开新 shelf？
            if (shelfY + shelfH + h + CELL_GAP <= height) {
                return new int[] {0, shelfY + shelfH};
            }
            return null;
        }

        void commit(int x, int y, int w, int h) {
            if (vacant != null && vacant.x == x && vacant.y == y) {
                vacant = null;
                return;
            }
            if (x == shelfLimit) {
                columnY = y + h + CELL_GAP;
                return;
            }
            if (y != shelfY) {
                // 开了新 shelf
                shelfY = y;
                shelfH = h + CELL_GAP;
                shelfX = w + CELL_GAP;
            } else {
                shelfX = x + w + CELL_GAP;
                if (shelfH < h + CELL_GAP) shelfH = h + CELL_GAP;
            }
        }
    }

    /**
     * 取墨格（只含字本体，无光晕）。支持染色的宿主复用普通文字的白色墨格，进出场 alpha 由世界侧
     * 顶点色承担。发光一律走 {@link #getGlowCell}。
     */
    public static GlyphCell getInkCell(char ch, int inkRgb) {
        synchronized (LOCK) {
            Host h = host;
            if (h == null) return null;
            ensureBakeFontLocked();
            CFontRenderer font = bakeFont;
            if (font == null || font.fontHeight <= 0) return null;

            return inkLocked(h, font, ch, inkRgb);
        }
    }

    /** One lookup scope for the two atlas entries of a modern glyph. Never shared between scenes. */
    static final class DrawCells {
        GlyphCell ink, light;

        void resolve(char ch, int rgb, float strength, float spread, int color, int tier) {
            clear();
            synchronized (LOCK) {
                Host h = host;
                if (h == null) return;
                ensureBakeFontLocked();
                CFontRenderer font = bakeFont;
                if (font == null || font.fontHeight <= 0) return;
                ink = inkLocked(h, font, ch, rgb);
                if (ink != null && strength > .004f)
                    light = glowLocked(h, font, ch, strength, spread, color, rgb, tier);
            }
        }

        void clear() { ink = light = null; }
    }

    private static GlyphCell inkLocked(Host h, CFontRenderer font, char ch, int inkRgb) {
        inkRgb = bakedInkRgb(h, ch, inkRgb) & 0xFFFFFF;
        int slot = (ch * 31 + inkRgb) & (HOT_INK.length - 1);
        GlyphCell cell = HOT_INK[slot];
        if (cell != null && cell.key instanceof Ink ink && ink.ch == ch && ink.rgb == inkRgb) {
            cell.touch();
            return cell;
        }
        CellKey key = inkKey(ch, inkRgb);
        cell = CELLS.get(key);
        if (cell != null) {
            HOT_INK[slot] = cell;
            cell.touch();
            return cell;
        }

        // ---- 帧内烘焙预算（墨格用独立宽额度，并受总毫秒闸硬约束）----
        if (inkBakesThisFrame >= INK_BAKES_PER_FRAME_BUDGET
                || inkBakeNanosThisFrame >= INK_BAKE_NANOS_BUDGET
                || totalBakeNanosThisFrameLocked() >= TOTAL_BAKE_NANOS_BUDGET) {
            return borrowPreviousLocked(key);
        }
        inkBakesThisFrame++;
        long inkBakeStart = System.nanoTime();

        GlyphCell made = bakeInkLocked(h, font, ch, inkRgb);
        inkBakeNanosThisFrame += System.nanoTime() - inkBakeStart;
        if (made == null) return null;
        made.key = key;
        made.owner.characters.set(ch);
        CELLS.put(key, made);
        HOT_INK[slot] = made;
        return made;
    }

    /** 仅描边的遮罩，内部透明，绘制时由顶点着色。 */
    public static GlyphCell getOutlineCell(char ch, float strokeWidthDesignPx) {
        if (!Float.isFinite(strokeWidthDesignPx) || strokeWidthDesignPx <= 0f) return null;
        int strokeKey = Math.max(1, Math.round(strokeWidthDesignPx * 32f));
        return getDecorCell(ch, strokeKey);
    }

    /** 色散副本使用白色实心遮罩，和歌词本色无关。 */
    public static GlyphCell getTintCell(char ch) {
        return getDecorCell(ch, 0);
    }

    private static GlyphCell getDecorCell(char ch, int strokeKey) {
        synchronized (LOCK) {
            Host h = host;
            if (h == null) return null;
            ensureBakeFontLocked();
            CFontRenderer font = bakeFont;
            if (font == null || font.fontHeight <= 0) return null;

            boolean outline = strokeKey > 0;
            // 白色墨格可直接用于色散层。只共用一个键，避免同一物理位置被两次回收。
            CellKey key = outline ? outlineKey(ch, strokeKey)
                    : h.supportsInkTint() && Character.isLetterOrDigit(ch) ? inkKey(ch, 0xffffff) : tintKey(ch);
            GlyphCell cell = CELLS.get(key);
            if (cell != null) {
                cell.touch();
                return cell;
            }
            if (decorBakesThisFrame >= DECOR_BAKES_PER_FRAME_BUDGET
                    || decorBakeNanosThisFrame >= DECOR_BAKE_NANOS_BUDGET
                    || totalBakeNanosThisFrameLocked() >= TOTAL_BAKE_NANOS_BUDGET) {
                return borrowPreviousLocked(key);
            }
            decorBakesThisFrame++;
            long start = System.nanoTime();
            GlyphCell made = outline
                    ? bakeOutlineLocked(h, font, ch, strokeKey / 32f)
                    : bakeInkLocked(h, font, ch, 0xFFFFFF);
            decorBakeNanosThisFrame += System.nanoTime() - start;
            if (made == null) return null;
            made.key = key;
            made.owner.characters.set(ch);
            CELLS.put(key, made);
            return made;
        }
    }

    /**
     * 取独立晕格（只含高斯光形，无字本体）。渲染层把晕格 quad 画在墨格之下、
     * 以<b>加色</b>混合 —— 加色只增不减，是「真发光不糊」的混合模型（详见
     * TextGlow.drawGlowOn 注释）。发光关闭（strength≈0）返回 null，调用方
     * 零开销跳过晕层。
     *
     * <p>晕格与墨格共用 PAGES 池与烘焙预算；晕格 pad 大（3σ₀×spread），
     * 大扩散档一格可到 ~120 烘焙px，页消耗约为墨格的 3~4 倍 —— 8 页 LRU
     * 在「一行 20 字 × 双色档」的最坏组合下仍够（墨 ~10 格/页 + 晕 ~3 格/页）。
     */
    public static GlyphCell getGlowCell(char ch, float glowStrength, float glowSpread,
                                        int glowColorRgb, int inkRgb, int tier) {
        if (glowStrength <= 0.004f) return null;
        synchronized (LOCK) {
            Host h = host;
            if (h == null) return null;
            ensureBakeFontLocked();
            CFontRenderer font = bakeFont;
            if (font == null || font.fontHeight <= 0) return null;

            return glowLocked(h, font, ch, glowStrength, glowSpread, glowColorRgb, inkRgb, tier);
        }
    }

    private static GlyphCell glowLocked(Host h, CFontRenderer font, char ch, float glowStrength,
                                        float glowSpread, int glowColorRgb, int inkRgb, int tier) {
        int strength = strengthKey(glowStrength), spread = spreadKey(glowSpread);
        int light = TextGlow.bloomKeyColor(glowColorRgb), ink = glowInk(inkRgb, tier);
        int slot = ((ch * 31 + strength) * 31 + light) & (HOT_GLOW.length - 1);
        GlyphCell cell = HOT_GLOW[slot];
        if (cell != null && cell.key instanceof Glow glow && glow.ch == ch && glow.strength == strength
                && glow.spread == spread && glow.glowRgb == light && glow.inkRgb == ink && glow.tier == tier) {
            cell.touch();
            return cell;
        }
        CellKey key = new Glow(ch, strength, spread, light, ink, tier, TextGlow.BLOOM_PIPELINE_VERSION, fontGeneration);
        cell = CELLS.get(key);
        if (cell != null) {
            HOT_GLOW[slot] = cell;
            cell.touch();
            return cell;
        }

        // ---- 帧内烘焙预算（与墨格共享总毫秒闸，帧边界由 beginFrame 给）----
        if (bakesThisFrame >= BAKES_PER_FRAME_BUDGET
                || bakeNanosThisFrame >= BAKE_NANOS_BUDGET
                || totalBakeNanosThisFrameLocked() >= TOTAL_BAKE_NANOS_BUDGET) {
            return borrowPreviousLocked(key);
        }
        bakesThisFrame++;
        long bakeStart = System.nanoTime();

        GlGlyphWorker.Ticket ticket = upcoming == null ? null : upcoming.ticket;
        int before = ticket == null ? 0 : ticket.copies();
        GlyphCell made = bakeGlowLocked(h, font, ch, glowStrength, glowSpread,
                glowColorRgb, inkRgb, tier);
        bakeNanosThisFrame += System.nanoTime() - bakeStart;
        // At most one job (three finished copies) is available per step. Only an actual
        // copy frees a synchronous bake slot. Its elapsed time stays in both budgets.
        if (ticket != null && ticket.copies() != before) bakesThisFrame--;
        if (made == null) return null;
        made.key = key;
        made.owner.characters.set(ch);
        CELLS.put(key, made);
        HOT_GLOW[slot] = made;
        return made;
    }

    /**
     * 单字符 advance（设计像素、烘焙字体口径）。世界侧量宽用 —— 与逐字绘制完全同源，
     * 行宽 = Σ 单字 advance，不会漂移。字体不可用时返回 -1（调用方回退像素度量）。
     */
    /** 单字 advance 缓存（char → 设计像素）：designAdvance 是渲染层每帧每字
     * 一次的热路径（量宽/布局/画布包围盒都要它），原实现每次进同步锁做一次
     * String.valueOf + 字体排版 —— 布局引擎对单字也有可观的固定开销，且锁
     * 在烘焙进行时会挡住渲染线程。缓存键用 char（10 位 BMP + 常用增补面直接
     * 索引 HashMap），字体切换时随 invalidateAll 一起清。 */
    /** 渲染线程的无锁读快照（双检：miss 才进锁）。ConcurrentHashMap 承载 ——
     * 渲染线程读、烘焙线程写天然安全，消除热路径上的锁竞争。 */
    private static final java.util.concurrent.ConcurrentHashMap<Character, Float> ADVANCE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>(512);

    public static float designAdvance(char ch) {
        Float cached = ADVANCE_CACHE.get(ch);          // 渲染线程无锁快路径
        if (cached != null) return cached;
        synchronized (LOCK) {                           // miss 才进锁（烘焙侧持锁时才竞争）
            cached = ADVANCE_CACHE.get(ch);
            if (cached != null) return cached;
            ensureBakeFontLocked();
            CFontRenderer font = bakeFont;
            if (font == null || font.fontHeight <= 0) return -1f;
            float w = (float) font.getStringWidthD(String.valueOf(ch));
            float design = w / bakeScale;
            if (ADVANCE_CACHE.size() < 8192) {
                ADVANCE_CACHE.put(ch, design);
            }
            return design;
        }
    }

    /** 字体切换或回退链热更新。旧格保留原代数，不会被预热或新字体当作命中。 */
    public static void onFontChanged() {
        synchronized (LOCK) {
            if (transitionFrames > 0) retirePreviousLocked();
            if (!PAGES.isEmpty()) {
                for (Page page : PAGES) page.previousFont = true;
                transitionFrames = FONT_TRANSITION_FRAMES;
                borrowedPrevious = true;
            }
            resetFontLocked();
        }
    }

    /** 仅在本帧预算用尽时借用同字同色的上一代格子，下帧照常尝试烘焙。 */
    private static GlyphCell borrowPreviousLocked(CellKey key) {
        if (transitionFrames == 0) return null;
        int generation = fontGeneration - 1;
        CellKey previous;
        if (key instanceof Ink k) previous = new Ink(k.ch, k.rgb, generation);
        else if (key instanceof Glow k) previous = new Glow(k.ch, k.strength, k.spread, k.glowRgb,
                k.inkRgb, k.tier, k.pipeline, generation);
        else if (key instanceof Outline k) previous = new Outline(k.ch, k.strokeWidth32, generation);
        else if (key instanceof Tint k) previous = new Tint(k.ch, generation);
        else return null;
        GlyphCell cell = CELLS.get(previous);
        if (cell != null) {
            borrowedPrevious = true;
            cell.touch();
        }
        return cell;
    }

    private static void retirePreviousLocked() {
        transitionFrames = 0;
        CELLS.values().removeIf(cell -> cell.owner.previousFont);
        for (Iterator<Page> it = PAGES.iterator(); it.hasNext();) {
            Page page = it.next();
            if (page.previousFont) {
                RETIRED_PAGES.add(new RetiredPage(host, page));
                it.remove();
            }
        }
    }

    private static void resetFontLocked() {
        clearHotCells();
        cancelPrewarm();
        INK_PREWARM.reset();
        BLOOM_FIELDS.clear();
        bloomFieldFloats = 0;
        ADVANCE_CACHE.clear();
        bakeFont = null;
        glowFont = null;
        fontGeneration++;
    }

    /** 整批作废：缓存立即失效，页纹理延迟到下一帧边界再释放。 */
    public static void invalidateAll() {
        synchronized (LOCK) {
            reserveFailed = false;
            for (Page page : PAGES) {
                RETIRED_PAGES.add(new RetiredPage(host, page));
            }
            PAGES.clear();
            CELLS.clear();
            useSequence = 0;
            frameStartUse = 0;
            lastEvictNanos = frameNanos - PAGE_GRACE_NANOS;
            transitionFrames = 0;
            resetFontLocked();
        }
    }

    private static final long IDLE_NANOS = 30_000_000_000L;
    private static long idleSince = Long.MIN_VALUE;
    private static boolean inkPrepared;
    private static boolean masksRequested;
    private static long lastWindowStep;

    static void prepareEffectMasks() {
        if (masksRequested) return;
        synchronized (LOCK) {
            if (BLOOM_PREWARM.pending()) return;
            BLOOM_PREWARM.prepareMasks();
            masksRequested = true;
        }
    }

    /** Exercise the font rasterizer without creating a page or publishing a fake glyph. */
    static void prepareInk() {
        synchronized (LOCK) {
            if (inkPrepared || upcoming != null) return;
            ensureBakeFontLocked();
            if (bakeFont == null) return;
            inkPrepared = rasterInk(bakeFont, 'A', 0xffffff, 8, 96, 96, null) != null;
        }
    }

    static void prepareWindow(long now) {
        if (now - frameNanos < 250_000_000L || now - lastWindowStep < 20_000_000L) return;
        boolean trails = WorldLyricsSettings.prepareTrails();
        if (!SkijaTrailRenderer.needsWindowPreparation(trails)) return;
        lastWindowStep = now;
        GpuTextGlow glow;
        synchronized (LOCK) {
            if (upcoming != null) return;
            if (!inkPrepared) {
                prepareInk();
                return;
            }
            float spread = WorldLyricsSettings.prepareSpread();
            BloomLayout layout = bloomLayout('A', spread);
            if (layout == null || layout.w > 384 || layout.h > 384) return;
            glow = new GpuTextGlow(layout.font, "A", layout.w, layout.h, layout.pad, spread, .35f, 0xffffff, false);
        }
        SkijaTrailRenderer.prepareWindow(glow, trails);
    }

    /** GUI 渲染心跳。至少两次心跳之间没有世界绘制才能回收，长帧本身不触发删除。 */
    static void releaseIfIdle(long now) {
        List<RetiredPage> retired;
        synchronized (LOCK) {
            if (PAGES.isEmpty() && RETIRED_PAGES.isEmpty()) return;
            if (idleSince == Long.MIN_VALUE) {
                idleSince = now;
                return;
            }
            if (now - idleSince < IDLE_NANOS) return;
            if (!PAGES.isEmpty()) invalidateAll();
            retired = new ArrayList<>(RETIRED_PAGES);
            RETIRED_PAGES.clear();
            idleSince = Long.MIN_VALUE;
        }
        deletePages(retired);
    }

    /** Client render thread, after the last world pass. No later HUD heartbeat is guaranteed. */
    public static void releaseSession() {
        List<RetiredPage> retired;
        synchronized (LOCK) {
            if (!PAGES.isEmpty()) invalidateAll();
            retired = new ArrayList<>(RETIRED_PAGES);
            RETIRED_PAGES.clear();
            idleSince = Long.MIN_VALUE;
        }
        // The actual texture owner can call back into the font layer.
        deletePages(retired);
    }

    private static void deletePages(List<RetiredPage> retired) {
        for (RetiredPage entry : retired) {
            if (entry.host == null) continue;
            try {
                entry.host.deletePage(entry.page.handle);
            } catch (Throwable ignored) {
            }
        }
    }

    // ==================== 内部 ====================

    /** 花信在渲染线程同步录制，字体的所有权仍归图集。 */
    static CFontRenderer canvasFont() {
        synchronized (LOCK) {
            ensureBakeFontLocked();
            return bakeFont;
        }
    }

    /** 懒建烘焙字体：界面正文字体（pf25bold 槽）的 {@code DESIGN_SIZE × bakeScale} 派生档，
     * 随字体切换或画质档切换重建（档位变化时 bakeFont 已被 invalidateAll 清空）。 */
    private static void ensureBakeFontLocked() {
        if (bakeFont != null) return;
        CFontRenderer base = FontManager.pf25bold;
        if (base == null || base.fontHeight <= 0) return;
        try {
            bakeFont = base.deriveAtSize(DESIGN_SIZE * bakeScale);
        } catch (Throwable t) {
            bakeFont = null;
        }
    }

    /** HDR bloom 晕格的独立烘焙字体（{@code DESIGN_SIZE × GLOW_BAKE_SCALE} 4× 低频域）。 */
    private static volatile CFontRenderer glowFont;

    private static void ensureGlowFontLocked() {
        if (glowFont != null) return;
        CFontRenderer base = FontManager.pf25bold;
        if (base == null || base.fontHeight <= 0) return;
        try {
            glowFont = base.deriveAtSize(DESIGN_SIZE * TextGlow.GLOW_BAKE_SCALE);
        } catch (Throwable t) {
            glowFont = null;
        }
    }

    // 不同格型用不同的值类型隔离；命中时不拼接字符串和十六进制颜色。
    interface CellKey {
        char ch();
    }
    // 首次出现时会在渲染线程上查表。显式实现热键，避免首次 hash/equals 构建方法句柄链。
    private record Ink(char ch, int rgb, int generation) implements CellKey {
        @Override public int hashCode() { return (ch * 31 + rgb) * 31 + generation; }
        @Override public boolean equals(Object other) {
            return other instanceof Ink i && ch == i.ch && rgb == i.rgb && generation == i.generation;
        }
    }
    private record Outline(char ch, int strokeWidth32, int generation) implements CellKey {}
    private record Tint(char ch, int generation) implements CellKey {}
    private record Glow(char ch, int strength, int spread, int glowRgb, int inkRgb,
                        int tier, int pipeline, int generation) implements CellKey {
        @Override public int hashCode() {
            int h = ((ch * 31 + strength) * 31 + spread) * 31 + glowRgb;
            return (((h * 31 + inkRgb) * 31 + tier) * 31 + pipeline) * 31 + generation;
        }
        @Override public boolean equals(Object other) {
            return other instanceof Glow g && ch == g.ch && strength == g.strength && spread == g.spread
                    && glowRgb == g.glowRgb && inkRgb == g.inkRgb && tier == g.tier
                    && pipeline == g.pipeline && generation == g.generation;
        }
    }

    private static int bakedInkRgb(Host host, char ch, int rgb) {
        return host.supportsInkTint() && Character.isLetterOrDigit(ch) ? 0xFFFFFF : rgb;
    }

    /** The old shader multiplied colored ink by the same vertex color. Keep that transfer
     * function when replacing ordinary ink with white coverage. Leave symbols untouched. */
    public static int inkVertexRgb(char ch, int rgb) {
        if (!Character.isLetterOrDigit(ch)) return rgb & 0xffffff;
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return ((r * r + 127) / 255 << 16) | ((g * g + 127) / 255 << 8) | (b * b + 127) / 255;
    }

    static CellKey inkKey(char ch, int inkRgb) {
        return new Ink(ch, inkRgb & 0xFFFFFF, fontGeneration);
    }

    static CellKey outlineKey(char ch, int strokeWidth32) {
        return new Outline(ch, strokeWidth32, fontGeneration);
    }

    static CellKey tintKey(char ch) {
        return new Tint(ch, fontGeneration);
    }

    private static int strengthKey(float strength) { return Math.round(clamp01(strength) * 64f); }
    private static int spreadKey(float spread) { return Math.round(clamp01(spread / 3f) * 16f); }
    private static int glowInk(int ink, int tier) { return tier == TextGlow.GLOW_TIER_ULTRA ? 0 : ink & 0xFFFFFF; }

    /** Ultra 只烘覆盖掩码与光色；Standard/High 的内层亮环还会混入墨色。 */
    static CellKey glowKey(char ch, float glowStrength, float glowSpread, int glowColorRgb,
                           int inkRgb, int tier) {
        return new Glow(ch, strengthKey(glowStrength), spreadKey(glowSpread), TextGlow.bloomKeyColor(glowColorRgb),
                glowInk(inkRgb, tier),
                tier, TextGlow.BLOOM_PIPELINE_VERSION, fontGeneration);
    }

    /**
     * 烘焙一个<b>墨格</b>（只含字本体，无光晕）。失败返回 null。
     * 晕/墨分离：墨格 pad 回到防裁切最小余量，字形边缘由抗锯齿灰阶直接到
     * 格外 —— 晕的可见成分全在独立晕格里。
     */
    private static GlyphCell bakeInkLocked(Host h, CFontRenderer font, char ch,
                                           int inkRgb) {
        if (!SkijaNatives.ensureLoaded()) return null;
        float advanceBake = (float) font.getStringWidthD(String.valueOf(ch));
        if (advanceBake <= 0.01f) return null;
        int inkH = Math.max(1, font.lineBox());

        int pad = minPadBake();
        int cellW = (int) Math.ceil(advanceBake) + pad * 2;
        int cellH = inkH + pad * 2;
        if (cellW > PAGE_SIZE || cellH > PAGE_SIZE) return null;

        int[] at = probeOrMakePageLocked(h, cellW, cellH, true);
        if (at == null) return null;
        Page page = PAGES.get(at[2]);
        int cellX = at[0], cellY = at[1];

        boolean borrow = h.acceptsBorrowedPixels();
        int[] pixelsArgb = borrow && inkRgb == 0xffffff ? INK_PREWARM.take(ch, cellW, cellH, pad) : null;
        try {
            if (pixelsArgb == null) {
                pixelsArgb = borrow ? INK_PREWARM.acquire(cellW, cellH) : new int[cellW * cellH];
                if (rasterInk(font, ch, inkRgb, pad, cellW, cellH, pixelsArgb) == null) return null;
            }
            h.uploadCell(page.handle, cellX, cellY, cellW, cellH, pixelsArgb);
        } catch (Throwable t) {
            return null;
        } finally {
            if (borrow) INK_PREWARM.recycle(pixelsArgb);
        }
        page.commit(cellX, cellY, cellW, cellH);
        page.touch();
        return new GlyphCell(page, cellX, cellY, cellW, cellH,
                pad, pad, advanceBake, inkH, bakeScale);
    }

    private static int[] rasterInk(CFontRenderer font, char ch, int inkRgb, int pad, int cellW, int cellH, int[] out) {
        try (Bitmap bitmap = new Bitmap()) {
            ImageInfo info = ImageInfo.makeN32Premul(cellW, cellH);
            if (!bitmap.allocPixels(info)) return null;
            Canvas canvas = new Canvas(bitmap);
            try {
                canvas.clear(0x00000000);
                // yTop = pad + 2：CFontRenderer 内部按 y-2 落基线，墨迹顶正好落在 pad。
                float yTop = pad + 2f;
                int argb = 0xFF000000 | (inkRgb & 0xFFFFFF);
                font.drawGlyphsOn(canvas, String.valueOf(ch), pad, yTop, argb, 255, 0f, null);
            } finally {
                canvas.close();
            }
            return out == null ? readPixelsArgb(bitmap, cellW, cellH) : LyricBitmap.atlas(bitmap, cellW, cellH, out);
        } catch (Throwable t) {
            return null;
        }
    }

    private static GlyphCell bakeOutlineLocked(Host h, CFontRenderer font, char ch,
                                               float strokeWidthDesignPx) {
        if (!SkijaNatives.ensureLoaded()) return null;
        float advanceBake = (float) font.getStringWidthD(String.valueOf(ch));
        if (advanceBake <= 0.01f) return null;
        int inkH = Math.max(1, font.lineBox());

        float strokeBake = strokeWidthDesignPx * bakeScale;
        int pad = minPadBake() + (int) Math.ceil(strokeBake * 0.5f) + 1;
        int cellW = (int) Math.ceil(advanceBake) + pad * 2;
        int cellH = inkH + pad * 2;
        if (cellW > PAGE_SIZE || cellH > PAGE_SIZE) return null;

        int[] at = probeOrMakePageLocked(h, cellW, cellH);
        if (at == null) return null;
        Page page = PAGES.get(at[2]);
        int cellX = at[0], cellY = at[1];
        int[] pixelsArgb;
        try (Bitmap bitmap = new Bitmap()) {
            if (!bitmap.allocPixels(ImageInfo.makeN32Premul(cellW, cellH))) return null;
            Canvas canvas = new Canvas(bitmap);
            try {
                canvas.clear(0x00000000);
                if (!font.drawGlyphsOutlineOn(canvas, String.valueOf(ch), pad, pad + 2f,
                        0xFFFFFFFF, strokeBake)) return null;
            } finally {
                canvas.close();
            }
            pixelsArgb = readPixelsArgb(bitmap, cellW, cellH);
        } catch (Throwable t) {
            return null;
        }
        if (pixelsArgb == null) return null;
        try {
            h.uploadCell(page.handle, cellX, cellY, cellW, cellH, pixelsArgb);
        } catch (Throwable t) {
            return null;
        }
        page.commit(cellX, cellY, cellW, cellH);
        page.touch();
        return new GlyphCell(page, cellX, cellY, cellW, cellH,
                pad, pad, advanceBake, inkH, bakeScale);
    }

    /**
     * 烘焙一个<b>晕格</b>。Ultra 档走 HDR bloom 管线（独立 4× 低频域，见
     * {@link #bakeBloomLocked}）；其余档走 Skija 分层高斯（5× 域）。两条路径
     * 失败互相兜底 —— 新管线在任何环境下炸掉都只降级回旧观感，不丢晕。
     *
     * <p><b>Ultra 档的回退路径不吃墨色</b>（传 0 = 无回收，各层都用光色）：
     * Ultra 的缓存键不含 {@code inkRgb}（见 {@link #glowKey}，bloom 管线只用
     * 覆盖掩码 + 光色）。若回退时仍按墨色回收内层亮环，同一格就会被不同墨色
     * 复用 → 屏幕上是错的色相。回退本身是「bloom 管线已失败」的兜底，观感降级
     * 可接受，但缓存键必须与像素保持一致。</p>
     */
    private static GlyphCell bakeGlowLocked(Host h, CFontRenderer font, char ch,
                                            float glowStrength, float glowSpread, int glowColorRgb,
                                            int inkRgb, int tier) {
        if (tier == TextGlow.GLOW_TIER_ULTRA) {
            GlyphCell bloom = bakeBloomLocked(h, ch, glowStrength, glowSpread, glowColorRgb);
            if (bloom != null || glowColorRgb == TextGlow.BLOOM_BASIS) {
                return bloom;
            }
            // 新管线失败（掩码/内存/异常）：回退旧分层烘焙。墨色传 0 —— 键里
            // 没有墨色，像素就不能依赖墨色（见方法注释）。
            return bakeGlowLegacyLocked(h, font, ch, glowStrength, glowSpread,
                    glowColorRgb, 0, tier);
        }
        return bakeGlowLegacyLocked(h, font, ch, glowStrength, glowSpread,
                glowColorRgb, inkRgb, tier);
    }

    /** Shape cache uses exact spread bits; quantized glow keys must not merge distinct convolutions. */
    static String bloomFieldKey(char ch, float glowSpread) {
        return ch + "|" + Integer.toHexString(Float.floatToIntBits(glowSpread))
                + "|" + fontGeneration + "|v" + TextGlow.BLOOM_PIPELINE_VERSION;
    }

    private static void rememberBloomFieldLocked(String key, BloomGlyph glyph) {
        long weight = glyph.field.floatCount();
        if (weight > BLOOM_FIELD_FLOAT_BUDGET) return;
        BloomGlyph old = BLOOM_FIELDS.put(key, glyph);
        if (old != null) bloomFieldFloats -= old.field.floatCount();
        bloomFieldFloats += weight;
        Iterator<BloomGlyph> it = BLOOM_FIELDS.values().iterator();
        while (BLOOM_FIELDS.size() > BLOOM_FIELD_ENTRIES || bloomFieldFloats > BLOOM_FIELD_FLOAT_BUDGET) {
            bloomFieldFloats -= it.next().field.floatCount();
            it.remove();
        }
    }

    private static boolean prewarmedThisFrame;
    // 只标记本次分配因逐出防抖被拒绝。字体缺字、超大格或上传失败仍跳过，不能卡住整句。
    private static boolean waitingForPage;
    private static final BloomPrewarm BLOOM_PREWARM = new BloomPrewarm();
    private static Upcoming upcoming;
    private static final BitSet SEEN_CHARACTERS = new BitSet();
    private static final BitSet WINDOW_CHARACTERS = new BitSet();
    private static final BitSet ACTIVE_AND_NEXT = new BitSet();
    private static boolean haveWindow;
    private static boolean warmingAfterDraw;

    /** 正式绘制之前，记录本帧在场各句及下一句的字符集合，包括尚未出现的字。
     * 字体、色调或同字位置即使不同，也按可能命中保护。无完整窗口时沿用时间防抖。 */
    static void protectLines(WorldLyricsState.Frame frame, LyricLine next, WorldLyricsSettings settings, long positionMs) {
        synchronized (LOCK) {
            haveWindow = false;
            if (PAGES.size() < MAX_PAGES || frame.rows.isEmpty()) return;
            WINDOW_CHARACTERS.clear();
            if (next != null) includeText(next.lyric);
            if (next != null && settings.translation != WorldLyricsState.TRANSLATION_OFF) {
                includeText(WorldLyricsState.secondaryText(next));
            }
            for (var row : frame.rows) {
                if (row.active || !settings.huiguang
                        || positionMs - row.floating.startMs < HuiguangMotion.ENTRY_WINDOW_MS) includeRow(row);
            }
            ACTIVE_AND_NEXT.clear();
            ACTIVE_AND_NEXT.or(WINDOW_CHARACTERS);
            if (settings.huiguang) {
                for (var row : frame.rows) if (!row.active) includeRow(row);
            }
            haveWindow = true;
        }
    }

    private static void includeRow(WorldLyricsState.Row row) {
        for (String text : row.floating.lines) includeText(text);
        if (row.floating.translationLines != null) {
            for (String text : row.floating.translationLines) includeText(text);
        }
    }

    private static void includeText(String text) {
        if (text == null) return;
        for (int i = 0; i < text.length(); i++) WINDOW_CHARACTERS.set(text.charAt(i));
    }

    /**
     * One forward pass per upcoming line. Rescanning from index zero can livelock when the
     * line exceeds the convolution LRU: each newly prepared field evicts an earlier one.
     * Only a temporary lack of atlas space keeps the cursor in place. An actual upload
     * failure advances it so that the live path can retry without blocking later letters.
     * All access is under LOCK; invalidateAll drops the plan with the old font generation.
     */
    private static final class Upcoming {
        final String text;
        final String characters;
        String measurements;
        int measured;
        boolean metricsRequested;
        int[] lut;
        boolean huiguang, cadenza, followInk, transEffects, vertexGlow, glowBasis;
        String secondary;
        LyricLine source;
        long endMs;
        int wordCount;
        String keywords;
        float night;
        WarmCell[] variants;
        int variantStride;
        GlGlyphWorker.Ticket ticket;
        int workerIndex, tintIndex;
        int fieldIndex;
        int fieldSpreadBits;
        int inkIndex, glowIndex, whiteIndex, unlitIndex;
        int ink, glow, tier;
        float strength, spread;
        boolean glowOn;

        Upcoming(String text) {
            this.text = text;
            StringBuilder chars = new StringBuilder(text.length());
            SEEN_CHARACTERS.clear();
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (!Character.isWhitespace(ch) && !Character.isSurrogate(ch) && !SEEN_CHARACTERS.get(ch)) {
                    SEEN_CHARACTERS.set(ch);
                    chars.append(ch);
                }
            }
            characters = chars.toString();
            measurements = characters;
        }

        void cancelTicket() {
            if (ticket != null) ticket.close();
            ticket = null;
            workerIndex = tintIndex = 0;
        }

        void configureCells(int ink, boolean glowOn, float strength, float spread, int glow, int tier,
                            int[] lut, WorldLyricsSettings settings, float night, LyricLine next, long endMs) {
            boolean huiguang = settings != null && settings.huiguang && !settings.sonnet;
            boolean cadenza = settings != null && settings.cadenza && !huiguang && !settings.sonnet;
            boolean followInk = settings != null && settings.glowColorMode == 0;
            boolean vertexGlow = settings != null && settings.vertexGlow();
            boolean glowBasis = settings != null && settings.glowBasis();
            String keywords = huiguang && lut == null ? settings.keywordColors : null;
            String secondary = huiguang && next != null
                    && settings.translation != WorldLyricsState.TRANSLATION_OFF
                    ? WorldLyricsState.secondaryText(next) : null;
            if (secondary != null && (secondary.isBlank() || secondary.length() + text.length() > 512)) secondary = null;
            boolean transEffects = secondary != null && settings.translation == WorldLyricsState.TRANSLATION_KARAOKE
                    && settings.translationEffects;
            LyricLine source = cadenza || huiguang ? next : null;
            int wordCount = source == null ? 0 : source.words.size();
            if (this.ink == ink && this.glowOn == glowOn && (!glowOn || (this.glow == glow
                    && this.tier == tier && Float.compare(this.strength, strength) == 0
                    && Float.compare(this.spread, spread) == 0))
                    && this.lut == lut && this.huiguang == huiguang && this.cadenza == cadenza
                    && this.vertexGlow == vertexGlow && this.glowBasis == glowBasis
                    && this.followInk == followInk && (!huiguang || this.night == night)
                    && this.source == source && (source == null || this.endMs == endMs && this.wordCount == wordCount)
                    && this.transEffects == transEffects && java.util.Objects.equals(this.secondary, secondary)
                    && java.util.Objects.equals(this.keywords, keywords)) return;
            BLOOM_PREWARM.cancel();
            cancelTicket();
            this.lut = lut;
            this.huiguang = huiguang;
            if (!huiguang && !cadenza) metricsRequested = false;
            this.cadenza = cadenza;
            this.followInk = followInk;
            this.vertexGlow = vertexGlow;
            this.glowBasis = glowBasis;
            this.source = source;
            this.wordCount = wordCount;
            this.endMs = endMs;
            this.keywords = keywords;
            if (!java.util.Objects.equals(this.secondary, secondary)) {
                measurements = secondary == null ? characters : characters + secondary;
                metricsRequested = false;
                measured = Math.min(measured, characters.length());
            }
            this.secondary = secondary;
            this.transEffects = transEffects;
            this.night = night;
            variants = null;
            variantStride = 0;
            this.ink = ink;
            this.glowOn = glowOn;
            this.strength = strength;
            this.spread = spread;
            this.glow = glow;
            this.tier = tier;
            inkIndex = glowIndex = whiteIndex = unlitIndex = 0;
        }

        boolean prepareVariants(WorldLyricsSettings settings) {
            if (variants != null || lut == null && !huiguang && !cadenza) return true;
            if (prepareNeutralCells(settings)) return true;
            if (lut != null) {
                // A fully visible line was just measured during layout. Count only new
                // measurements against the four-character allowance, with a bounded scan.
                int end = Math.min(measurements.length(), measured + 32);
                int remaining = 4;
                while (measured < end) {
                    char ch = measurements.charAt(measured);
                    if (!ADVANCE_CACHE.containsKey(ch)) {
                        boolean ready = metricsRequested && bakeFont != null && bakeFont.hasPlainAdvance(ch);
                        if (!ready && remaining == 0) break;
                        designAdvance(ch);
                        if (!ready) remaining--;
                    }
                    measured++;
                }
                if (measured < measurements.length()) {
                    prewarmedThisFrame = true;
                    return false;
                }
            }

            long[] times = source == null ? null : WorldLyricsState.charTimesOf(source, endMs);
            var line = WorldLyricsState.planLine(text, lut, huiguang, PREWARM_METRICS, ink, cadenza ? times : null);
            int[] matches = keywords == null ? null : settings.keywords().match(line.characters());
            int mainCount = line.characters().length();
            // 副行按自己的折行宽度横排取色，不套用主行的词级缩放、关键词和飞行下标。
            var translation = secondary == null ? null
                    : WorldLyricsState.planLine(secondary, lut, false, PREWARM_METRICS, ink, null);
            int n = mainCount + (translation == null ? 0 : translation.characters().length());
            int groups = huiguang ? (glowOn ? 3 : 2) : cadenza ? 2 : 1;
            variants = new WarmCell[n * groups];
            variantStride = groups > 1 ? n : 0;
            // 副行追加在各档位的末尾，不改变主行的关键词下标、分词或飞行种子。
            for (int i = mainCount; i < n; i++) {
                char ch = translation.characters().charAt(i - mainCount);
                if (Character.isSurrogate(ch)) continue;
                int rgb = translation.colors()[i - mainCount];
                int light = WorldLyricsRenderer.resolveGlowColor(settings, rgb, 0, lut == null ? 0 : rgb);
                int dim = transEffects ? WorldLyricsRenderer.huiguangUnlitInk(rgb, night)
                        : WorldLyricsRenderer.translationInk(rgb, night);
                variants[n + i] = new WarmCell(ch, dim, light, settings.glowStrength * (.06f * night));
                if (transEffects) variants[i] = new WarmCell(ch, rgb, light, strength);
            }
            for (int i = 0; i < mainCount; i++) {
                char ch = line.characters().charAt(i);
                // 与正式绘制按同一 UTF-16 下标读时间和关键字，但不预烘半个代理对。
                if (Character.isSurrogate(ch)) continue;
                int rgb = line.colors()[i];
                int keyword = matches == null ? 0 : matches[i];
                int full = keyword == 0 ? rgb : WorldLyricsRenderer.keywordLight(rgb, keyword, .6f);
                int light = WorldLyricsRenderer.resolveGlowColor(settings, full, keyword, lut == null ? 0 : rgb);
                variants[i] = new WarmCell(ch, full, light,
                        cadenza ? strength * CadenzaMotion.glowMultiplier(false) : strength);
                if (huiguang) {
                    int dim = WorldLyricsRenderer.huiguangUnlitInk(rgb, night);
                    int dimLight = keyword == 0 ? light : WorldLyricsRenderer.resolveGlowColor(settings, rgb, keyword, 0);
                    variants[n + i] = new WarmCell(ch, dim, dimLight, settings.glowStrength * (.06f * night));
                    if (glowOn && HuiguangMotion.mayUseFlyingGlow(i, line.seed(), times)) {
                        // 保持渐变旧有浮点运算顺序，纯色档与实时绘制一致。
                        float flying = lut != null ? strength * 1.25f
                                : settings.glowStrength * (1.25f * WorldLyricsRenderer.ambientGlow(night));
                        variants[2 * n + i] = new WarmCell(ch, full, light, flying);
                    }
                } else if (cadenza && line.highlights()[i]) {
                    int active = CadenzaMotion.brighten(rgb, CadenzaMotion.ACTIVE_BRIGHTEN);
                    variants[n + i] = new WarmCell(ch, active,
                            WorldLyricsRenderer.resolveGlowColor(settings, active, 0, rgb), strength);
                }
            }
            if (vertexGlow && glowOn && variantStride > 0) mergeGlowStrengths(settings);
            return true;
        }

        /**
         * When ink coverage and light are both neutral, the atlas no longer needs layout, word times
         * or a second pass over the palette. The visible row still computes its real colors and timing.
         * Preserve the full plan for colored punctuation, wide intensity ranges and special symbols.
         */
        private boolean prepareNeutralCells(WorldLyricsSettings settings) {
            if (!glowBasis || !glowOn || tier != TextGlow.GLOW_TIER_ULTRA || settings == null
                    || (!huiguang && !cadenza) || host == null || !host.supportsInkTint()
                    || settings.glowStrength > (huiguang ? .4f : .5f) || (!followInk && glow == 0)) return false;
            SEEN_CHARACTERS.clear();
            int count = 0;
            for (int i = 0; i < measurements.length(); i++) {
                char ch = measurements.charAt(i);
                if (Character.isWhitespace(ch) || SEEN_CHARACTERS.get(ch)) continue;
                if (!Character.isLetterOrDigit(ch)) return false;
                SEEN_CHARACTERS.set(ch);
                count++;
            }
            if (count == 0) return false;
            variants = new WarmCell[count];
            variantStride = count;
            boolean litTranslation = transEffects || settings.glowStrength * (.06f * night) > .004f;
            for (int i = 0, k = 0; i < measurements.length(); i++) {
                char ch = measurements.charAt(i);
                if (!SEEN_CHARACTERS.get(ch)) continue;
                SEEN_CHARACTERS.clear(ch);
                float power = i < characters.length() || litTranslation ? .5f : 0;
                variants[k++] = new WarmCell(ch, 0xffffff, TextGlow.BLOOM_BASIS, power);
            }
            return true;
        }

        // 同一字符位置的多个档交给后台前先去重。保留墨格及其原始色，不能直接删掉整项。
        private void mergeGlowStrengths(WorldLyricsSettings settings) {
            for (int i = 0; i < variants.length; i++) {
                WarmCell cell = variants[i];
                if (cell == null || cell.strength <= .004f) continue;
                float strength = settings.glowBakeStrength(cell.strength);
                int light = settings.glowBakeColor(cell.glow, cell.strength);
                for (int j = i - variantStride; j >= 0; j -= variantStride) {
                    WarmCell previous = variants[j];
                    if (previous != null && previous.ch == cell.ch && previous.glow == light
                            && previous.strength == strength) {
                        strength = 0;
                        break;
                    }
                }
                if (strength != cell.strength || light != cell.glow)
                    variants[i] = new WarmCell(cell.ch, cell.ink, light, strength);
            }
        }
    }

    private record WarmCell(char ch, int ink, int glow, float strength) {}
    private static final WorldLyricsState.PixelWidthOf PREWARM_METRICS = new WorldLyricsState.PixelWidthOf() {
        @Override public float charWidth(char c) { return Math.max(0f, designAdvance(c)); }
        @Override public float widthOf(String s) {
            float width = 0;
            for (int i = 0; i < s.length(); i++) width += charWidth(s.charAt(i));
            return width;
        }
    };

    private static Upcoming upcomingLocked(String text) {
        if (upcoming == null || !text.equals(upcoming.text)) {
            BLOOM_PREWARM.cancel();
            INK_PREWARM.cancel();
            if (upcoming != null) upcoming.cancelTicket();
            upcoming = new Upcoming(text);
        }
        return upcoming;
    }

    static void cancelPrewarm() {
        synchronized (LOCK) {
            BLOOM_PREWARM.cancel();
            INK_PREWARM.cancel();
            if (upcoming != null) upcoming.cancelTicket();
            upcoming = null;
        }
    }

    private static boolean canPrewarmLocked() {
        return !prewarmedThisFrame && bakesThisFrame == 0 && inkBakesThisFrame == 0 && decorBakesThisFrame == 0;
    }

    /** Submit only detached metrics during the protected entrance. Leave the visible ticket alone. */
    static void measureAhead(String text) {
        if (text == null || text.isEmpty() || text.length() > 512) return;
        synchronized (LOCK) {
            if (canPrewarmLocked() && bakeFont != null && glowFont != null)
                INK_PREWARM.measure(bakeFont, glowFont, text);
        }
    }

    /** 显式只预热无色场的同步入口，不分配图集页。世界绘制改用逐格异步预热。 */
    public static void prewarmBloomFields(String text, float glowSpread) {
        Host current = host;
        // GPU hosts warm the actual cell in prewarmUpcomingCells, without a duplicate CPU field.
        if (text == null || text.isEmpty() || current == null || current.supportsGpuGlow()) return;
        synchronized (LOCK) {
            if (!canPrewarmLocked()) return;
            Upcoming plan = upcomingLocked(text);
            int bits = Float.floatToIntBits(glowSpread);
            if (plan.fieldSpreadBits != bits) {
                plan.fieldSpreadBits = bits;
                plan.fieldIndex = 0;
            }
            while (plan.fieldIndex < plan.characters.length()) {
                char ch = plan.characters.charAt(plan.fieldIndex++);
                String key = bloomFieldKey(ch, glowSpread);
                if (BLOOM_FIELDS.containsKey(key)) continue;
                prewarmedThisFrame = true;
                BloomPrewarm.Mask mask = rasterBloomLocked(ch, glowSpread);
                BloomGlyph glyph = mask == null ? null : mask.convolve();
                if (glyph != null) rememberBloomFieldLocked(key, glyph);
                return;
            }
        }
    }

    /** 通常每个空闲帧推进一个字。短窗口可在剩余预算内多上传一份墨格，CPU 卷积不等待。 */
    public static void prewarmUpcomingCells(String text, int inkRgb,
                                            boolean glowOn, float glowStrength, float glowSpread,
                                            int glowColorRgb, int tier) {
        prewarmUpcomingCells(text, inkRgb, glowOn, glowStrength, glowSpread, glowColorRgb, tier,
                null, null, 0, null, 0, 0);
    }

    static void prewarmUpcomingCells(String text, int inkRgb,
                                     boolean glowOn, float glowStrength, float glowSpread,
                                     int glowColorRgb, int tier, int[] lut, WorldLyricsSettings settings, float night,
                                     LyricLine next, long endMs, long leadMs) {
        if (text == null || text.isEmpty() || host == null) return;
        synchronized (LOCK) {
            // 仅限制推测性布局的工作量，超长字幕仍完整走正式绘制。
            if (text.length() > 512 && (lut != null || settings != null && (settings.cadenza || settings.huiguang))) {
                cancelPrewarm();
                return;
            }
            Upcoming plan = upcomingLocked(text);
            plan.configureCells(inkRgb & 0xFFFFFF, glowOn && glowStrength > 0.004f,
                    glowStrength, glowSpread, glowColorRgb & 0xFFFFFF, tier, lut, settings, night, next, endMs);
            if ((plan.huiguang || plan.cadenza) && !plan.metricsRequested && leadMs > 120 && plan.variants == null
                    && plan.glowOn && tier == TextGlow.GLOW_TIER_ULTRA && !prewarmedThisFrame
                    && host.acceptsBorrowedPixels() && host.supportsInkTint() && host.supportsGpuGlow()) {
                ensureBakeFontLocked();
                ensureGlowFontLocked();
                plan.metricsRequested = true;
                if (INK_PREWARM.measure(bakeFont, glowFont, plan.measurements) && lut != null) {
                    prewarmedThisFrame = true;
                    return;
                }
            }
            if (!canPrewarmLocked()) {
                if ((plan.huiguang || plan.cadenza) && leadMs > 40 && leadMs < 1000 && !prewarmedThisFrame
                        && bakesThisFrame > 0 && inkBakesThisFrame == 0 && decorBakesThisFrame == 0
                        && plan.ticket == null && bakeFont != null
                        && host.acceptsBorrowedPixels() && host.supportsInkTint() && host.supportsGpuGlow()) {
                    prewarmWhiteLocked(plan);
                }
                return;
            }
            ensureBakeFontLocked();
            if (bakeFont == null || bakeFont.fontHeight <= 0) return;
            if (!plan.prepareVariants(settings)) return;
            WarmCell[] cells = plan.variants;
            int count = cells == null ? plan.characters.length() : cells.length;
            // Vulkan 已有独立的两张辉光暂存图。先准备换句瞬间整行要用的暗档，
            // 白墨可以同时交接，亮档和飞行档仍由原游标补齐。冷启动仍走分步预热。
            if (plan.metricsRequested && plan.huiguang && plan.glowOn && plan.night > 0f
                    && cells != null && cells.length > plan.variantStride
                    && leadMs > 0 && plan.ticket == null && plan.unlitIndex < plan.variantStride
                    && tier == TextGlow.GLOW_TIER_ULTRA && host.supportsGpuGlow() && !GlGlyphWorker.available()
                    && !SkijaTrailRenderer.needsGlyphWarmup() && SkijaTrailRenderer.canPairGlyph()) {
                prewarmWhiteLocked(plan);
                int end = Math.min(plan.variantStride, plan.unlitIndex + 16);
                while (plan.unlitIndex < end) {
                    WarmCell cell = cells[plan.variantStride + plan.unlitIndex];
                    if (needsGlowLocked(plan, cell)) {
                        if (bakesThisFrame >= BAKES_PER_FRAME_BUDGET
                                || totalBakeNanosThisFrameLocked() >= TOTAL_BAKE_NANOS_BUDGET / 2) break;
                        prewarmedThisFrame = true;
                        if (getGlowCell(cell.ch, cell.strength, plan.spread, cell.glow, cell.ink, tier) == null
                                && waitingForPage) return;
                    }
                    plan.unlitIndex++;
                }
                if (prewarmedThisFrame) return;
            }
            if (leadMs > 40 && plan.inkIndex < count && host.acceptsBorrowedPixels() && host.supportsInkTint()) {
                queueInkLocked(plan, count);
            }
            // 有余量时分开安排墨格上传和后台结果复制。以每秒 30 帧、每字两步估算，
            // 另留两帧交接余量。短句、回拖和预热启动较晚时才让两条游标并进。
            boolean overlap = leadMs <= (plan.variantStride * 2L + 2L) * 1000L / 30L;
            if (plan.glowOn && plan.glowIndex < count && plan.variantStride > 0
                    && tier == TextGlow.GLOW_TIER_ULTRA && host.supportsGpuGlow()) {
                if (GlGlyphWorker.available()) {
                    warmingAfterDraw = haveWindow;
                    try {
                        if (advanceWorkerLocked(plan, false, overlap)) return;
                    } finally {
                        warmingAfterDraw = false;
                    }
                } else if (plan.ticket != null) {
                    plan.cancelTicket();
                }
            }
            // 绘光的整行译文与正文同时出现。没有后台 GL 票据也可消化第二份已完成的白墨，
            // 仅限短窗口和同步借用的宿主，不能在渲染线程补做第二次光栅化。
            boolean pairReadyInk = overlap && plan.huiguang && leadMs > 0 && leadMs < 1000
                    && host.acceptsBorrowedPixels() && host.supportsInkTint();
            // 通常交替预热墨格和晕格。后台尚忙时继续预热后面的正文，不能让光晕挡住字。
            // 渐变先让所有正文就绪。每帧限制连续命中检查次数，长串重复字也不会独占渲染线程。
            for (int checks = 0; checks < 32; checks++) {
                if (plan.glowOn && plan.glowIndex < plan.inkIndex && (cells == null || plan.inkIndex == count)) {
                    // The final ink variants can all be cache hits within this loop. Keep their
                    // already scheduled GPU job instead of also starting a synchronous bake.
                    if (plan.ticket != null || inkBakesThisFrame != 0) return;
                    int i = plan.glowIndex;
                    if (cells != null && cells[i] == null) {
                        plan.glowIndex++;
                        continue;
                    }
                    char ch = cells == null ? plan.characters.charAt(i) : cells[i].ch;
                    int ink = cells == null ? plan.ink : cells[i].ink;
                    int glow = cells == null ? plan.glow : cells[i].glow;
                    float strength = cells == null ? plan.strength : cells[i].strength;
                    if (strength <= .004f || CELLS.containsKey(glowKey(ch, strength, glowSpread, glow, ink, tier))) {
                        BLOOM_PREWARM.cancel();
                        plan.glowIndex++;
                        continue;
                    }
                    if (!BLOOM_PREWARM.pending() || BLOOM_PREWARM.done() || host.supportsGpuGlow()) {
                        // 短前奏剩余不足 200 ms 即转正常绘制。开唱时可接续尚未完成的金字塔，
                        // 亮暗变体共用同一个无色场，不能拿总格数估计首字耗时。
                        if (leadMs > 200 && tier == TextGlow.GLOW_TIER_ULTRA
                                && glow != 0 && host.supportsGpuGlow() && SkijaTrailRenderer.needsGlyphWarmup()) {
                            BloomLayout layout = bloomLayout(ch, plan.spread);
                            if (layout != null && SkijaTrailRenderer.prepareFirstGlyph(new GpuTextGlow(layout.font,
                                    String.valueOf(ch), layout.w, layout.h, layout.pad, plan.spread, strength, glow, false))) {
                                prewarmedThisFrame = true;
                                return;
                            }
                        }
                        prewarmGlowLocked(plan, ch, ink, glow, strength);
                        // 同一字的第二种颜色只需重新合成。已有分组时复用刚生成的无色场，
                        // 仍受原有两格和总耗时预算限制。没有余量时留给后续游标按原顺序处理。
                        if (!waitingForPage && cells != null && cells.length > plan.variantStride
                                && i < plan.variantStride && bakesThisFrame == 1
                                && tier == TextGlow.GLOW_TIER_ULTRA && SkijaTrailRenderer.canPairGlyph()
                                && totalBakeNanosThisFrameLocked() < TOTAL_BAKE_NANOS_BUDGET) {
                            // 短句入场会同时用到整行暗档，只有已点亮且仍在飞行的字需要飞行档。
                            // 日间暗档没有光晕，或已命中时仍按原序预热末组。
                            WarmCell other = cells[cells.length - plan.variantStride + i];
                            if (plan.huiguang) {
                                WarmCell unlit = cells[plan.variantStride + i];
                                if (other == null || (pairReadyInk && needsGlowLocked(plan, unlit))) other = unlit;
                            }
                            if (other != null && other.strength > .004f && other.glow != 0) {
                                getGlowCell(ch, other.strength, plan.spread, other.glow, other.ink, tier);
                            }
                        }
                        return;
                    }
                }
                if (plan.inkIndex == count) return;
                int i = plan.inkIndex++;
                if (cells != null && cells[i] == null) continue;
                char ch = cells == null ? plan.characters.charAt(i) : cells[i].ch;
                int ink = cells == null ? plan.ink : cells[i].ink;
                int baked = bakedInkRgb(host, ch, ink);
                if (CELLS.containsKey(inkKey(ch, baked))) continue;
                if ((plan.metricsRequested && leadMs > 40 && baked == 0xffffff && INK_PREWARM.pending(ch))
                        || (inkBakesThisFrame != 0 && plan.ticket == null && (baked != 0xffffff || !INK_PREWARM.ready(ch)))) {
                    plan.inkIndex--;
                    return;
                }
                prewarmedThisFrame = true;
                waitingForPage = false;
                if (getInkCell(ch, ink) == null) {
                    if (waitingForPage) plan.inkIndex--;
                    return;
                }
                // 绘光的整行译文和未唱正文同时上屏。仅在它的短窗口中放宽追赶条件，
                // 逐块出现的心象保留原来的 400 微秒阈值。两者都不超出剩余预算。
                if (overlap && (plan.ticket != null || pairReadyInk) && inkBakesThisFrame == 1 && plan.inkIndex < count) {
                    long allowance = plan.huiguang && leadMs > 0 && leadMs < 1000
                            ? Math.min(INK_BAKE_NANOS_BUDGET, TOTAL_BAKE_NANOS_BUDGET) / 2
                            : Math.min(400_000L, TOTAL_BAKE_NANOS_BUDGET / 2);
                    if (totalBakeNanosThisFrameLocked() < allowance) continue;
                }
                return;
            }
        }
    }

    /**
     * 连续短句时，当前行的光晕可能占满所有空闲帧。白色覆盖与渐变、分词、点亮时间都无关，
     * 可在变体布局完成前交给后台。此处只消费已完成的结果，仍由正常入口统一检查页和帧预算。
     */
    private static void prewarmWhiteLocked(Upcoming plan) {
        long limit = Math.min(INK_BAKE_NANOS_BUDGET, TOTAL_BAKE_NANOS_BUDGET) / 2;
        if (totalBakeNanosThisFrameLocked() >= limit || plan.whiteIndex >= plan.measurements.length()) return;
        int queued = 0;
        int end = Math.min(plan.measurements.length(), plan.whiteIndex + 16);
        prewarmedThisFrame = true;
        for (int i = plan.whiteIndex; i < end; i++) {
            char ch = plan.measurements.charAt(i);
            if (!Character.isLetterOrDigit(ch) || CELLS.containsKey(inkKey(ch, 0xffffff))) {
                if (plan.whiteIndex == i) plan.whiteIndex++;
                continue;
            }
            if (INK_PREWARM.ready(ch)) {
                if (getInkCell(ch, 0xffffff) != null && plan.whiteIndex == i) plan.whiteIndex++;
                if (inkBakesThisFrame >= 2 || totalBakeNanosThisFrameLocked() >= limit) return;
            } else if (queued < 2 && INK_PREWARM.hasRoom() && INK_PREWARM.offer(bakeFont, ch, minPadBake())) {
                queued++;
            }
        }
    }

    /** 批量测量过的绘光文字从第一字开始交给后台。其他样式保留原来的首字同步路径。 */
    private static void queueInkLocked(Upcoming plan, int count) {
        if (!INK_PREWARM.hasRoom()) return;
        int end = Math.min(plan.inkIndex + 16, count);
        boolean first = !plan.metricsRequested;
        int queued = 0;
        for (int i = plan.inkIndex; i < end; i++) {
            if (plan.variants != null && plan.variants[i] == null) continue;
            char c = plan.variants == null ? plan.characters.charAt(i) : plan.variants[i].ch;
            if (!Character.isLetterOrDigit(c) || CELLS.containsKey(inkKey(c, 0xffffff))) continue;
            if (first) {
                first = false;
                continue;
            }
            if (INK_PREWARM.offer(bakeFont, c, minPadBake()) && (++queued == 2 || !INK_PREWARM.hasRoom())) return;
        }
    }

    /** No speculative ink uploads on the current line. The normal draw still handles any live miss. */
    static boolean finishVisible(LyricLine current, long end, WorldLyricsSettings settings, RenderContext frame) {
        String text = current.lyric;
        if (text == null || text.isEmpty() || text.length() > 512) return false;
        synchronized (LOCK) {
            boolean continuing = upcoming != null && upcoming.source == current;
            if (!continuing && bakesThisFrame == 0 && inkBakesThisFrame == 0) return false;
            if (host == null || !host.supportsGpuGlow()) return false;
            Upcoming plan = upcomingLocked(text);
            plan.configureCells(frame.inkRgb, true, settings.glowStrength * frame.ambient,
                    settings.glowSpread, frame.baseGlow, settings.glowTier, frame.coverLut,
                    settings, frame.night, current, end);
            if (!plan.prepareVariants(settings)) return true;
            if (plan.variantStride == 0 || plan.glowIndex == plan.variants.length) return false;
            return advanceWorkerLocked(plan, true, true);
        }
    }

    /** Drain an in-flight result before this line's first visible draws, even after a short intro. */
    static void acceptVisible(LyricLine current, long end, WorldLyricsSettings settings, RenderContext frame) {
        synchronized (LOCK) {
            Upcoming plan = upcoming;
            if (plan == null || plan.source != current || plan.ticket == null || !plan.ticket.ready()) return;
            plan.configureCells(frame.inkRgb, true, settings.glowStrength * frame.ambient,
                    settings.glowSpread, frame.baseGlow, settings.glowTier, frame.coverLut,
                    settings, frame.night, current, end);
            if (plan.ticket != null) acceptLocked(plan);
        }
    }

    private static void acceptLocked(Upcoming plan) {
        while (plan.tintIndex < plan.variants.length) {
            WarmCell cell = plan.variants[plan.tintIndex];
            if (needsGlowLocked(plan, cell)) {
                if (bakesThisFrame >= BAKES_PER_FRAME_BUDGET || bakeNanosThisFrame >= BAKE_NANOS_BUDGET
                        || totalBakeNanosThisFrameLocked() >= TOTAL_BAKE_NANOS_BUDGET) return;
                prewarmedThisFrame = true;
                waitingForPage = false;
                if (getGlowCell(cell.ch, cell.strength, plan.spread, cell.glow, cell.ink, plan.tier) == null
                        && waitingForPage) return;
            }
            plan.tintIndex += plan.variantStride;
            if (plan.tintIndex >= plan.variants.length) {
                int next = plan.tintIndex - plan.variants.length + 1;
                if (next < plan.workerIndex + plan.ticket.glyphCount()) plan.tintIndex = next;
            }
        }
        plan.workerIndex += plan.ticket.glyphCount();
        plan.ticket.close();
        plan.ticket = null;
    }

    /** Start the first convolution while ink is warming. Consume only completed tints, in frame budget. */
    private static boolean advanceWorkerLocked(Upcoming plan, boolean visible, boolean overlap) {
        WarmCell[] cells = plan.variants;
        int stride = plan.variantStride;
        boolean inkReady = visible || plan.inkIndex == cells.length;
        if (plan.ticket != null) {
            if (plan.ticket.cancelled()) {
                plan.cancelTicket();
                return false;
            }
            if ((!inkReady && !overlap) || !plan.ticket.ready()) return inkReady;
            waitingForPage = false;
            acceptLocked(plan);
            // 复制也消耗总预算。还有余量时，即使大晕格暂时放不下，也可以先准备正文。
            if (!inkReady && totalBakeNanosThisFrameLocked() >= TOTAL_BAKE_NANOS_BUDGET) return true;
            if (plan.ticket != null) return inkReady || !waitingForPage;
        }
        if (visible && plan.huiguang && cells.length > stride && plan.workerIndex < stride) prioritizeUnlitLocked(plan);
        for (int checked = 0; plan.workerIndex < stride && checked < 32; checked++, plan.workerIndex++) {
            GpuTextGlow.Tint[] tints = null;
            WarmCell first = null;
            int n = 0;
            for (int i = plan.workerIndex; i < cells.length; i += stride) {
                WarmCell cell = cells[i];
                if (!needsGlowLocked(plan, cell)) continue;
                if (first == null) {
                    first = cell;
                    tints = new GpuTextGlow.Tint[cells.length / stride];
                }
                tints[n++] = new GpuTextGlow.Tint(cell.strength, cell.glow);
            }
            if (first == null) continue;
            BloomLayout layout = bloomLayout(first.ch, plan.spread);
            if (layout == null) continue;
            var glow = new GpuTextGlow(layout.font, String.valueOf(first.ch), layout.w, layout.h,
                    layout.pad, plan.spread, first.strength, first.glow, false);
            plan.tintIndex = plan.workerIndex;
            if (n == 1 && (plan.huiguang || plan.cadenza) && overlap && !visible && plan.workerIndex + 1 < stride) {
                var group = adjacentSingles(plan, glow);
                if (group != null) {
                    plan.ticket = GlGlyphWorker.submitSingles(group);
                    return plan.ticket != null && inkReady;
                }
            }
            plan.ticket = GlGlyphWorker.submit(glow, n == tints.length ? tints : java.util.Arrays.copyOf(tints, n));
            if (plan.ticket == null) return false;
            return inkReady;
        }
        if (plan.workerIndex == stride) plan.glowIndex = cells.length;
        return inkReady;
    }

    /** 只合并连续且各缺一个颜色的字。多色字仍一次生成完整金字塔，原顺序和预算不变。 */
    private static GpuTextGlow[] adjacentSingles(Upcoming plan, GpuTextGlow first) {
        GpuTextGlow[] group = null;
        int count = 1;
        for (int i = plan.workerIndex + 1; i < plan.variantStride && count < 3; i++) {
            WarmCell single = null;
            for (int j = i; j < plan.variants.length; j += plan.variantStride) {
                WarmCell cell = plan.variants[j];
                if (!needsGlowLocked(plan, cell)) continue;
                if (single != null) {
                    single = null;
                    break;
                }
                single = cell;
            }
            if (single == null) break;
            BloomLayout layout = bloomLayout(single.ch, plan.spread);
            if (layout == null) break;
            if (group == null) group = new GpuTextGlow[]{first, null, null};
            group[count++] = new GpuTextGlow(layout.font, String.valueOf(single.ch), layout.w, layout.h,
                    layout.pad, plan.spread, single.strength, single.glow, false);
        }
        return count == 2 ? java.util.Arrays.copyOf(group, 2) : group;
    }

    private static boolean needsGlowLocked(Upcoming plan, WarmCell cell) {
        return cell != null && cell.strength > .004f && cell.glow != 0
                && !CELLS.containsKey(glowKey(cell.ch, cell.strength, plan.spread, cell.glow, cell.ink, plan.tier));
    }

    /** Newly visible Huiguang letters first need the unlit ring. Recoloring a letter already
     * baked by the window can use its cached field. Keep all tints of one letter together. */
    private static void prioritizeUnlitLocked(Upcoming plan) {
        int stride = plan.variantStride, first = plan.workerIndex;
        WarmCell[] cells = plan.variants;
        int end = Math.min(stride, first + 16);
        for (int i = first; i < end; i++) {
            if (!needsGlowLocked(plan, cells[stride + i])) continue;
            if (i == first) return;
            for (int offset = 0; offset < cells.length; offset += stride) {
                WarmCell previous = cells[offset + first];
                cells[offset + first] = cells[offset + i];
                cells[offset + i] = previous;
            }
            return;
        }
    }

    private static void prewarmGlowLocked(Upcoming plan, char ch, int ink, int glow, float strength) {
        prewarmedThisFrame = true;
        if (plan.tier == TextGlow.GLOW_TIER_ULTRA && glow != 0 && !host.supportsGpuGlow()) {
            if (!BLOOM_PREWARM.pending()) {
                BloomGlyph field = BLOOM_FIELDS.get(bloomFieldKey(ch, plan.spread));
                BloomPrewarm.Mask mask = field == null ? rasterBloomLocked(ch, plan.spread) : null;
                if (mask == null && field == null) {
                    plan.glowIndex++;
                    return;
                }
                BLOOM_PREWARM.start(ch, strength, plan.spread, glow, mask, field);
                return;
            }
            if (BLOOM_PREWARM.poll(ch, strength, plan.spread, glow) == null) {
                BLOOM_PREWARM.cancel();
                plan.glowIndex++;
                return;
            }
        }
        waitingForPage = false;
        try {
            getGlowCell(ch, strength, plan.spread, glow, ink, plan.tier);
            if (!waitingForPage) plan.glowIndex++;
        } finally {
            if (!waitingForPage) BLOOM_PREWARM.cancel();
        }
    }

    private static GlyphCell bakeBloomLocked(Host h, char ch,
                                             float glowStrength, float glowSpread, int glowColorRgb) {
        if ((glowColorRgb & 0xFFFFFF) == 0) return null;
        if (h.supportsGpuGlow() && glowStrength > .004f) {
            GlyphCell cell = bakeGpuBloomLocked(h, ch, glowStrength, glowSpread, glowColorRgb);
            if (cell != null) return cell;
            if (h.supportsGpuGlow()) return null; // No space or font. Preserve this frame's bake budget.
        }
        String key = bloomFieldKey(ch, glowSpread);
        BloomPrewarm.Result ready = BLOOM_PREWARM.poll(ch, glowStrength, glowSpread, glowColorRgb);
        BloomGlyph glyph = BLOOM_FIELDS.get(key);
        if (glyph == null) {
            if (ready != null) {
                glyph = ready.glyph();
            } else {
                BloomPrewarm.Mask mask = rasterBloomLocked(ch, glowSpread);
                glyph = mask == null ? null : mask.convolve();
            }
            if (glyph == null) return null;
            rememberBloomFieldLocked(key, glyph);
        }
        int cellW = glyph.field.width, cellH = glyph.field.height;
        // Probe first: while the atlas is full and eviction is debounced the probe fails every
        // frame, and tinting + dilating a whole 4× cell only to drop it burned the bake budget.
        // The probe only reads free space (commit happens after upload), so a later failure
        // leaves nothing reserved — same order as the legacy path.
        int[] at = probeOrMakePageLocked(h, cellW, cellH);
        if (at == null) return null;
        int[] pixelsArgb = ready != null ? ready.pixels() : glyph.shade(glowStrength, glowColorRgb);
        if (pixelsArgb == null) return null;
        Page page = PAGES.get(at[2]);
        try {
            h.uploadCell(page.handle, at[0], at[1], cellW, cellH, pixelsArgb);
        } catch (Throwable failure) {
            return null;
        }
        page.commit(at[0], at[1], cellW, cellH);
        page.touch();
        return new GlyphCell(page, at[0], at[1], cellW, cellH,
                glyph.pad, glyph.pad, glyph.advance, glyph.inkHeight, TextGlow.GLOW_BAKE_SCALE);
    }

    private record BloomLayout(CFontRenderer font, int w, int h, int pad, int inkHeight, float advance) {}

    private static GlyphCell bakeGpuBloomLocked(Host host, char ch, float strength, float spread, int rgb) {
        BloomLayout layout = bloomLayout(ch, spread);
        if (layout == null) return null;
        int[] at = probeOrMakePageLocked(host, layout.w, layout.h);
        if (at == null) return null;
        Page page = PAGES.get(at[2]);
        GpuTextGlow glow = new GpuTextGlow(layout.font, String.valueOf(ch), layout.w, layout.h,
                layout.pad, spread, strength, rgb, false);
        if (upcoming != null && upcoming.ticket != null) {
            if (page.destination == null) page.destination = new GlGlyphWorker.Destination();
            upcoming.ticket.target(page.destination);
        }
        if (!host.drawGpuGlow(page.handle, at[0], at[1], glow)) {
            if (host.supportsGpuGlow()) GpuTextGlow.disable(new IllegalStateException("Glyph page rejected GPU draw"));
            return null;
        }
        page.commit(at[0], at[1], layout.w, layout.h);
        page.touch();
        return new GlyphCell(page, at[0], at[1], layout.w, layout.h,
                layout.pad, layout.pad, layout.advance, layout.inkHeight, TextGlow.GLOW_BAKE_SCALE);
    }

    /** Glyph mask and convolution stay at the original 4× domain and padding. */
    private static BloomLayout bloomLayout(char ch, float glowSpread) {
        if (!SkijaNatives.ensureLoaded()) return null;
        ensureGlowFontLocked();
        CFontRenderer font = glowFont;
        if (font == null || font.fontHeight <= 0) return null;
        float advanceBake = (float) font.getStringWidthD(String.valueOf(ch));
        if (advanceBake <= 0.01f) return null;
        int inkH = Math.max(1, font.lineBox());
        int glowPad = TextGlow.glowPadding(font, glowSpread, TextGlow.GLOW_TIER_ULTRA);
        int pad = Math.max(2 * TextGlow.GLOW_BAKE_SCALE, glowPad);
        int cellW = (int) Math.ceil(advanceBake) + pad * 2;
        int cellH = inkH + pad * 2;
        if (cellW > PAGE_SIZE || cellH > PAGE_SIZE) return null;
        return new BloomLayout(font, cellW, cellH, pad, inkH, advanceBake);
    }

    private static BloomPrewarm.Mask rasterBloomLocked(char ch, float glowSpread) {
        BloomLayout layout = bloomLayout(ch, glowSpread);
        if (layout == null) return null;
        CFontRenderer font = layout.font;
        int cellW = layout.w, cellH = layout.h, pad = layout.pad;
        float[] mask;
        try (Bitmap bitmap = new Bitmap()) {
            if (!bitmap.allocPixels(ImageInfo.makeN32Premul(cellW, cellH))) return null;
            Canvas canvas = new Canvas(bitmap);
            try {
                canvas.clear(0x00000000);
                font.drawGlyphsOn(canvas, String.valueOf(ch), pad, pad + 2f, 0xFFFFFFFF, 255, 0f, null);
            } finally {
                canvas.close();
            }
            mask = LyricBitmap.coverage(bitmap, cellW, cellH);
        } catch (Throwable failure) {
            return null;
        }
        return new BloomPrewarm.Mask(mask, cellW, cellH, font.sizePx, glowSpread, pad, layout.inkHeight, layout.advance);
    }

    /**
     * 旧分层烘焙路径（TextGlow.drawGlowOn 的 Skija 高斯分层，5× 域）—— Standard/High 档主路，
     * 也是 Ultra 新管线的兜底。
     */
    private static GlyphCell bakeGlowLegacyLocked(Host h, CFontRenderer font, char ch,
                                                  float glowStrength, float glowSpread, int glowColorRgb,
                                                  int inkRgb, int tier) {
        if (!SkijaNatives.ensureLoaded()) return null;
        float advanceBake = (float) font.getStringWidthD(String.valueOf(ch));
        if (advanceBake <= 0.01f) return null;
        int inkH = Math.max(1, font.lineBox());

        int glowPad = TextGlow.glowPadding(font, glowSpread, tier);
        int pad = Math.max(minPadBake(), glowPad);
        int cellW = (int) Math.ceil(advanceBake) + pad * 2;
        int cellH = inkH + pad * 2;
        if (cellW > PAGE_SIZE || cellH > PAGE_SIZE) return null;

        int[] at = probeOrMakePageLocked(h, cellW, cellH);
        if (at == null) return null;
        Page page = PAGES.get(at[2]);
        int cellX = at[0], cellY = at[1];

        if ((tier == TextGlow.GLOW_TIER_STANDARD || tier == TextGlow.GLOW_TIER_HIGH) && h.supportsGpuGlow()) {
            GpuTextGlow glow = new GpuTextGlow(font, String.valueOf(ch), cellW, cellH, pad,
                    glowSpread, glowStrength, glowColorRgb, false, inkRgb, tier);
            if (h.drawGpuGlow(page.handle, cellX, cellY, glow)) {
                page.commit(cellX, cellY, cellW, cellH);
                page.touch();
                return new GlyphCell(page, cellX, cellY, cellW, cellH,
                        pad, pad, advanceBake, inkH, bakeScale);
            }
            // No reservation was committed. Fill this exact slot using the raster path.
        }

        // ---- 离屏栅格化：只画光形 ----
        int[] pixelsArgb;
        try (Bitmap bitmap = new Bitmap()) {
            ImageInfo info = ImageInfo.makeN32Premul(cellW, cellH);
            if (!bitmap.allocPixels(info)) return null;
            Canvas canvas = new Canvas(bitmap);
            try {
                canvas.clear(0x00000000);
                float yTop = pad + 2f;
                TextGlow.drawGlowOn(canvas, font, String.valueOf(ch),
                        pad, yTop, glowColorRgb & 0xFFFFFF, inkRgb & 0xFFFFFF,
                        glowStrength, glowSpread, tier);
            } finally {
                canvas.close();
            }
            pixelsArgb = readPixelsArgb(bitmap, cellW, cellH);
        } catch (Throwable t) {
            return null;
        }
        if (pixelsArgb == null) return null;

        try {
            h.uploadCell(page.handle, cellX, cellY, cellW, cellH, pixelsArgb);
        } catch (Throwable t) {
            return null;
        }
        page.commit(cellX, cellY, cellW, cellH);
        page.touch();
        return new GlyphCell(page, cellX, cellY, cellW, cellH,
                pad, pad, advanceBake, inkH, bakeScale);
    }

    /**
     * 页内探测 +（必要时）建新页。返回 {x, y, pageIndex}（pageIndex = 落点页在
     * PAGES 里的下标，新建页在末尾）。放不下/防抖放弃返回 null。
     */
    private static int[] probeOrMakePageLocked(Host h, int cellW, int cellH) {
        return probeOrMakePageLocked(h, cellW, cellH, false);
    }

    private static int[] probeOrMakePageLocked(Host h, int cellW, int cellH, boolean ink) {
        boolean animated = upcoming != null && upcoming.variantStride != 0 && upcoming.glowOn;
        // 从新页往回填，让同一批字留在一起。先往最老的页塞墨格会反复刷新它的
        // 最后使用时间，致使下一批大晕格连续几帧都找不到可以回收的冷页。
        for (int i = PAGES.size() - 1; i >= 0; i--) {
            Page p = PAGES.get(i);
            if (p.previousFont) continue;
            int[] at;
            if (animated && ink != p.inkPage) {
                if (!ink) continue;
                at = p.probeColumn(cellW, cellH);
            } else {
                at = p.probe(cellW, cellH);
            }
            if (at != null) {
                return new int[] {at[0], at[1], i};
            }
        }
        boolean reserve = false;
        if (PAGES.size() >= MAX_PAGES) {
            int[] slot = haveWindow ? reuseSlotLocked(cellW, cellH) : null;
            if (slot != null) return slot;
            // 尺寸、画质或模式变化后仍可使用其他页的剩余主区。
            if (animated) {
                for (int i = PAGES.size() - 1; i >= 0; i--) {
                    Page page = PAGES.get(i);
                    if (page.previousFont || ink == page.inkPage) continue;
                    int[] at = page.probe(cellW, cellH);
                    if (at != null) return new int[]{at[0], at[1], i};
                }
            }
            // 已优先尝试同尺寸空位。交接时旧句、当前句、预备句可能同时占满八页，
            // 避免为了新句踢掉仍在使用的页，继而在换句帧同步补字。
            reserve = animated && upcoming.huiguang && haveWindow && transitionFrames == 0
                    && !reserveFailed && PAGES.size() < MAX_PAGES + TRAIL_EXTRA_PAGES && h.supportsGpuGlow();
            if (!reserve && !evictLocked()) {
                waitingForPage = true;
                return null;
            }
        }
        Object handle = createPageLocked(h);
        if (handle == null && reserve) {
            reserveFailed = true;
            if (!evictLocked()) {
                waitingForPage = true;
                return null;
            }
            handle = createPageLocked(h);
        }
        if (handle == null) return null;
        Page page = new Page(handle, PAGE_SIZE, PAGE_SIZE);
        page.inkPage = ink;
        if (animated && !ink) page.splitForGlow(cellW);
        PAGES.add(page);
        int[] at = page.probe(cellW, cellH);
        if (at == null) { // 单格超页（不可能，前面已拦），防御
            try {
                h.deletePage(handle);
            } catch (Throwable ignored) {
            }
            PAGES.remove(page);
            return null;
        }
        return new int[] {at[0], at[1], PAGES.size() - 1};
    }

    private static Object createPageLocked(Host host) {
        try {
            return host.createPage(PAGE_SIZE, PAGE_SIZE);
        } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
            return null;
        }
    }

    /** 快歌交接时一页可能同时有在场和已退场的字。仅借用同尺寸、未被本帧提交、
     * 不属于在场句或预备句的格。先作废旧键，写入失败仍可复用空位，不回退 shelf 游标。 */
    private static int[] reuseSlotLocked(int w, int h) {
        for (int i = 0; i < PAGES.size(); i++) {
            Page page = PAGES.get(i);
            GlyphCell free = page.vacant;
            if (free != null && !page.previousFont && free.w == w && free.h == h) {
                return new int[]{free.x, free.y, i};
            }
        }
        CellKey candidate = null;
        long oldest = Long.MAX_VALUE;
        for (var entry : CELLS.entrySet()) {
            GlyphCell cell = entry.getValue();
            if (cell.w != w || cell.h != h || cell.lastUse > frameStartUse || cell.owner.previousFont
                    || cell.owner.vacant != null) continue;
            CellKey key = entry.getKey();
            if (!WINDOW_CHARACTERS.get(key.ch())) {
                candidate = key;
                break;
            }
            // 收尾时只借用本帧没有用到的淡出句暗档或飞行档。短句退场时末尾还会
            // 继续点亮，因此必须保留尚未使用的正常亮档；主句和预备句整组保留。
            if (warmingAfterDraw && key instanceof Glow glow && glow.strength != strengthKey(upcoming.strength)
                    && !ACTIVE_AND_NEXT.get(key.ch())
                    && cell.lastUse < oldest) {
                candidate = key;
                oldest = cell.lastUse;
            }
        }
        if (candidate == null) return null;
        GlyphCell cell = CELLS.remove(candidate);
        cell.key = null; // 两张热表命中均须先核对键类型
        cell.owner.vacant = cell;
        return new int[]{cell.x, cell.y, PAGES.indexOf(cell.owner)};
    }

    /** 优先腾出旧字体页。当前字体按 LRU 逐出，预热可分帧腾出连续闲置一秒以上的页。 */
    private static boolean evictLocked() {
        Page oldest = null;
        Page unrelated = null;
        for (Page p : PAGES) {
            // 下一句在本帧绘制收尾阶段预热。不要用推测性上传挤掉仍在显示的字和晕。
            if ((prewarmedThisFrame || haveWindow) && !p.previousFont && p.lastUse > frameStartUse) continue;
            if (haveWindow && !p.previousFont && !p.characters.isEmpty()
                    && !p.characters.intersects(WINDOW_CHARACTERS)
                    && (unrelated == null || p.lastUse < unrelated.lastUse)) unrelated = p;
            if (oldest == null || (p.previousFont && !oldest.previousFont)
                    || (p.previousFont == oldest.previousFont && p.lastUse < oldest.lastUse)) {
                oldest = p;
            }
        }
        if (oldest == null) return false;
        if (!oldest.previousFont) {
            // 连续换色时，一句的两套晕格可能需要多页。全局一秒只腾一页会让后半句缺光。
            if (frameNanos == lastEvictNanos) return false;
            if (unrelated != null) oldest = unrelated;
            else if (frameNanos - lastEvictNanos < PAGE_GRACE_NANOS
                    && (!prewarmedThisFrame || frameNanos - oldest.lastUseNanos < PAGE_GRACE_NANOS)) return false;
            lastEvictNanos = frameNanos;
        }
        PAGES.remove(oldest);
        clearHotCells();
        Iterator<GlyphCell> it = CELLS.values().iterator();
        while (it.hasNext()) {
            if (it.next().owner == oldest) {
                it.remove();
            }
        }
        RETIRED_PAGES.add(new RetiredPage(host, oldest));
        return true;
    }

    /**
     * N32 Premul 位图 → ARGB int[]（与项目 DynamicTexture 同口径：ARGB int 直配
     * GL_BGRA + UNSIGNED_INT_8_8_8_8_REV）。N32 在小端机上的内存序是 <b>B,G,R,A</b>
     * 字节流（探针实测：0x80FF4080 → [64,32,128,128]）且<b>预乘</b>，除回 alpha 转成
     * 直通 alpha（文字管线是 (SRC_ALPHA, ONE_MINUS_SRC_ALPHA) 混合，吃直通 alpha；
     * 预乘像素会出黑边）。
     *
     * <p>去毛边（RGB 延拓）：全透明 texel 存 (0,0,0,0)，LINEAR 采样在边缘半
     * 像素内与它插值 → 暗色晕。这里给 a==0 的 texel 从水平方向相邻非透明 texel
     * 延拓 RGB（alpha 保持 0）——插值结果从「颜色↔黑」变成「颜色↔同色零透明
     * 度」，边缘晕消失。发光格的 pad 全是光色渐隐，延拓色 = 光色，语义正确。
     * 有色像素优先向右延拓，行首和黑色后的空隙从右边补色。</p>
     */
    static int[] readPixelsArgb(Bitmap bitmap, int width, int height) {
        try {
            return LyricBitmap.atlas(bitmap, width, height);
        } catch (Throwable t) {
            return null;
        }
    }

    private static float clamp01(float v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }
}
