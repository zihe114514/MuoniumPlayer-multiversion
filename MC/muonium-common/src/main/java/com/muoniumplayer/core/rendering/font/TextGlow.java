package com.muoniumplayer.core.rendering.font;

import com.muoniumplayer.render.skija.SkijaGfx;

import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.TextBlob;

import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * 文字的高斯光晕，全项目歌词发光的唯一实现。
 *
 * <p>项目里原先有四份各自为政的发光代码（经典全屏、Apple / Luminous / Tilt 共用的舞台层、
 * Cadenza、HUD 桌面歌词），做法都一样：把同一串文本按八个方向偏移各画一遍、逐层降透明度。
 * 那是 1.8.9 时代没有后处理管线的权宜之计，而且它<b>不是</b>高斯——八个副本之间填不满，
 * 出来的是方块状的灰雾，连笔画之间的空隙都糊上，字反而更难认。
 *
 * <p>现在渲染层是 Skia，{@code MaskFilter} 能直接对字形的覆盖遮罩做真高斯，一层一次绘制，
 * 不需要离屏图层。模糊后的字形遮罩会连同 sigma 一起进字形图集缓存，所以同一个字第二帧起
 * 就是一次贴图：实测一行七个字画两层，高斯 0.027ms，八方向偏移 0.205ms。
 *
 * <p>三层从外到内：最外层是散开的氛围光，中间层过渡，最里层紧贴笔画当亮边。三层都用
 * <b>加色</b>混合——光叠在一起该更亮，SRC_OVER 叠出来的是「更白的纸」而不是光。加色只在暗
 * 背景上成立，而歌词的底不管是压暗的模糊封面还是游戏画面，都足够暗。
 */
public final class TextGlow {

    /**
     * 辉光层的 sigma，按字号取比例。只作用于<b>晕形</b>（见 {@link #drawOn} 的
     * 两层合成），必须从大到小排——{@link #padding} 直接拿第 0 项算留白。
     */
    private static final double[] SIGMA_RATIO = {0.246, 0.080, 0.0246};

    /** 辉光层各自的不透明度上限，还要再乘发光强度。越靠外越淡。 */
    private static final double[] LAYER_ALPHA = {0.20, 0.34, 0.42};

    /**
     * 3D 世界歌词<b>独立晕格</b>的 sigma 链（{@link #drawGlowOn} 专用口径）。
     * 晕格只烘高斯光形、以加色混合画在墨格之下，能量口径与 {@link #drawOn}
     * 的「薄晕」完全不同：外层 σ 大而弥散（光圈主体），内层 σ 小、贴字边形成
     * 亮环，接通「墨 → 光」的过渡。0.20×字号×spread 在默认 spread=1.3 时晕的
     * 可见半径约等于一个字高，拉满 3.0 时约 1.8 倍字高的弥散光。
     */
    private static final double[] GLOW_SIGMA_RATIO = {0.20, 0.068};

    /** 晕格层的不透明度上限（乘发光强度）。加色混合下叠加即增亮，可给到全量程。 */
    private static final double[] GLOW_LAYER_ALPHA = {0.40, 0.85};

    /** 发光质量档（用户可选）：单层宽晕（最省）/ HQ（最平衡）/ Ultra（默认，HDR bloom 管线）。 */
    public static final int GLOW_TIER_STANDARD = 0;
    public static final int GLOW_TIER_HIGH = 1;
    public static final int GLOW_TIER_ULTRA = 2;
    public static final int GLOW_TIER_DEFAULT = GLOW_TIER_ULTRA;

    // ==================== Ultra 档 HDR bloom 烘焙管线 ====================
    // 探针五轮收敛的定案（_scratch/glowprobe GlowProbe2~5）：soft-knee bright-pass →
    // γ2.2 → 高斯预低通 → mip 链 1/2→1/4→1/8（每级先低通再降采样，防高频混叠）→
    // dual-filtering 上行（每步只放大 ~2×，逐级双线性 + 相加 + 轻高斯）→ γ1/2.2 →
    // 分层加色（宽晕场/外圈饱和/内圈字色）→ 字色白核。σ 以 50px 字号为基准，
    // 按实际烘焙字号等比缩放。逐字晕格 PLUS 叠加 ≈ 整行 bloom（晕/墨分离架构下
    // 跨字重叠由晕格 quad 的加色天然合成）。

    /** 管线版本：算法或参数变更时 +1，随晕格缓存键走，防旧格跨版本复用。 */
    public static final int BLOOM_PIPELINE_VERSION = 2;

    /**
     * 晕格独立烘焙超采样（设计像素 ×4）。4 是丝滑度与成本的平衡点：LINEAR 放大
     * 回设计域只剩 1.25×，跨格亮度差不再被放大出块感（3× 时 1.67× 放大是游戏里
     * 晕"割裂"的成因之一）；mip 链 1/8 级仍 ≥ 可运行的格宽。
     */
    public static final int GLOW_BAKE_SCALE = 4;

    static final float BLOOM_THRESH = 0.13f;
    static final float BLOOM_KNEE = 0.30f;
    static final float BLOOM_SIGMA_PRE = 2.0f;
    static final float BLOOM_SIGMA_M1 = 1.6f;
    static final float BLOOM_SIGMA_M2 = 1.8f;
    static final float BLOOM_SIGMA_M3 = 1.8f;
    static final float BLOOM_SIGMA_UP1 = 0.6f;
    static final float BLOOM_SIGMA_UP2 = 0.7f;
    static final float BLOOM_SIGMA_CORE = 2.2f;
    static final float BLOOM_GAIN_WIDE = 0.34f;
    static final float BLOOM_GAIN_OUTER = 0.16f;
    static final float BLOOM_GAIN_INNER = 0.38f;
    static final float BLOOM_GAIN_CORE = 0.16f;
    private static final float BLOOM_WHITEN_INNER = 0.06f;
    private static final float BLOOM_WHITEN_CORE = 0.65f;
    private static final float BLOOM_SAT_OUTER = 1.14f;

    /** Internal atlas format, outside the 24-bit RGB domain. Never sample as a normal glow. */
    public static final int BLOOM_BASIS = 0x01ffffff;

    public static int bloomKeyColor(int rgb) {
        return rgb == BLOOM_BASIS ? BLOOM_BASIS : rgb & 0xffffff;
    }

    // The four original tints are a linear combination of color, luminance and white.
    // Store those coefficients in RGB, with the negative sign of the second term implicit.
    static final float[][] BASIS = {
            {.75f, 0, 0},
            {.75f * BLOOM_SAT_OUTER, (BLOOM_SAT_OUTER - 1f) * 32, 0},
            {.75f * (1 - BLOOM_WHITEN_INNER), 0, BLOOM_WHITEN_INNER * 6},
            {.75f * (1 - BLOOM_WHITEN_CORE), 0, BLOOM_WHITEN_CORE * 6}
    };

    /**
     * Ultra 档晕格的宽晕等效 σ（调用方所在域的像素）。mip 链各级 σ 折算回
     * 掩码域（×2^i）后与预低通求和 —— 高斯尾巴 3σ 外不可见，pad 取它的 3 倍。
     */
    public static float bloomWideSigma(float fontPx, double spread) {
        float k = (float) (fontPx / 50.0 * Math.max(.05, spread));
        return (BLOOM_SIGMA_PRE + BLOOM_SIGMA_M1 * 2 + BLOOM_SIGMA_M2 * 4 + BLOOM_SIGMA_M3 * 8) * k;
    }

    /** Immutable, color-independent convolution result; callers may share it between glow variants. */
    public static final class BloomGlowField {
        public final int width, height;
        private final float[] wide, outer, inner, core;
        private final BilinearGrid outerGrid, innerGrid;

        private BloomGlowField(int width, int height, float[] wide, float[] outer,
                               int outerWidth, int outerHeight, float[] inner,
                               BilinearGrid innerGrid, float[] core) {
            this.width = width;
            this.height = height;
            this.wide = wide;
            this.outer = outer;
            this.outerGrid = new BilinearGrid(outerWidth, outerHeight, width, height);
            this.inner = inner;
            this.innerGrid = innerGrid;
            this.core = core;
        }

        /** Retained 32-bit elements, including the interpolation index/weight tables. */
        public long floatCount() {
            return (long) wide.length + outer.length + inner.length + core.length
                    + outerGrid.elementCount() + innerGrid.elementCount();
        }
    }

    /**
     * 像素中心双线性采样。普通放大按 (x+.5)*w/uw 算；帐篷核按 (x+.5)*(w/uw) 算，
     * 左右采样要从同一个已舍入的中心加减步长，不能直接借相邻像素的中心。
     */
    private static final class SamplingAxis {
        final int[] lo, hi;
        final float[] mix;

        SamplingAxis(int size, int target, int stride, boolean tent) {
            int count = tent ? target * 3 : target;
            lo = new int[count];
            hi = new int[count];
            mix = new float[count];
            float step = size / (float) target;
            for (int i = 0; i < target; i++) {
                if (tent) {
                    float center = (i + .5f) * step - .5f;
                    set(i, center, size, stride);
                    set(i + target, center - step, size, stride);
                    set(i + 2 * target, center + step, size, stride);
                } else {
                    set(i, (i + .5f) * size / target - .5f, size, stride);
                }
            }
        }

        private void set(int index, float p, int size, int stride) {
            int base = clampIdx((int) Math.floor(p), size);
            lo[index] = base * stride;
            hi[index] = Math.min(size - 1, base + 1) * stride;
            mix[index] = Math.max(0f, Math.min(1f, p - base));
        }
    }

    private static final class BilinearGrid {
        final SamplingAxis columns, rows;

        BilinearGrid(int width, int height, int targetWidth, int targetHeight) {
            this(width, height, targetWidth, targetHeight, false);
        }

        BilinearGrid(int width, int height, int targetWidth, int targetHeight, boolean tent) {
            columns = new SamplingAxis(width, targetWidth, 1, tent);
            rows = new SamplingAxis(height, targetHeight, width, tent);
        }

        long elementCount() {
            return 3L * (columns.mix.length + rows.mix.length);
        }

        void row(float[] source, int offset, float[] target) {
            for (int x = 0; x < columns.mix.length; x++) {
                float weight = columns.mix[x];
                target[x] = source[offset + columns.lo[x]] * (1 - weight)
                        + source[offset + columns.hi[x]] * weight;
            }
        }

        void expand(float[] source, float[] target, boolean add) {
            int i = 0;
            Resampler resampler = new Resampler(this, source);
            for (int y = 0; y < rows.mix.length; y++) {
                resampler.at(y);
                for (int x = 0; x < columns.mix.length; x++, i++) {
                    float value = resampler.sample(x);
                    target[i] = add ? target[i] + value : value;
                }
            }
        }
    }

    /** 缓存源图相邻两行的横向插值。临时行归本次调用，不修改共享光场。 */
    private static final class Resampler {
        final BilinearGrid grid;
        final float[] source;
        float[] lo, hi;
        int first = -1, second = -1;
        float mix;

        Resampler(BilinearGrid grid, float[] source) {
            this.grid = grid;
            this.source = source;
            lo = new float[grid.columns.mix.length];
            hi = new float[lo.length];
        }

        void at(int y) {
            mix = grid.rows.mix[y];
            int a = grid.rows.lo[y], b = grid.rows.hi[y];
            if (a == first) return;
            if (a == second) {
                float[] tmp = lo;
                lo = hi;
                hi = tmp;
            } else {
                grid.row(source, a, lo);
            }
            grid.row(source, b, hi);
            first = a;
            second = b;
        }

        float sample(int x) {
            return lo[x] * (1 - mix) + hi[x] * mix;
        }
    }

    /**
     * Ultra 档晕格像素烘焙。输入字形覆盖掩码（0..1），输出<b>直通 alpha</b> 的
     * ARGB int[]（rgb 存满强度光色、alpha 存强度 —— GL (SRC_ALPHA, ONE) 加色下
     * 贡献 = rgb×alpha 无损；全透明 texel 为 (0,0,0,0)，边缘渗色由调用方做
     * RGB 延拓）。任何异常返回 null，调用方回退旧分层烘焙。
     *
     * @param mask    字形覆盖度，长 w×h
     * @param fontPx  掩码所在域的字号（像素），σ 按 fontPx/50 等比缩放
     */
    public static int[] bakeBloomGlowPixels(float[] mask, int w, int h, float fontPx,
                                            double spread, double strength, int lightRgb) {
        if ((float) clamp01(strength) <= .004f || (lightRgb & 0xFFFFFF) == 0) return null;
        return shadeBloomGlowPixels(prepareBloomGlowField(mask, w, h, fontPx, spread), strength, lightRgb);
    }

    /** Covers geometry, low-pass, mip chain and gamma only; no color, strength or quantization. */
    public static BloomGlowField prepareBloomGlowField(float[] mask, int w, int h, float fontPx,
                                                       double spread) {
        try {
            if (mask == null || w <= 0 || h <= 0 || (long) w * h > mask.length) return null;
            float k = (float) (fontPx / 50.0 * Math.max(.05, spread));
            int w1 = w / 2, h1 = h / 2, w2 = w1 / 2, h2 = h1 / 2, w3 = w2 / 2, h3 = h2 / 2;
            if (w3 < 1 || h3 < 1) return null;
            int n = w * h;
            float[] blurTmp = new float[n];
            float[] b = brightPass(mask, n);
            gaussBlur(b, w, h, BLOOM_SIGMA_PRE * k, blurTmp);
            float[] m1 = down2(b, w, h);
            gaussBlur(m1, w1, h1, BLOOM_SIGMA_M1 * k, blurTmp);
            float[] m2 = down2(m1, w1, h1);
            gaussBlur(m2, w2, h2, BLOOM_SIGMA_M2 * k, blurTmp);
            float[] m3 = down2(m2, w2, h2);
            gaussBlur(m3, w3, h3, BLOOM_SIGMA_M3 * k, blurTmp);
            // 下行的 m2 不需要保留；更小一级直接叠入。m1 仍要独立保留给内圈着色。
            new BilinearGrid(w3, h3, w2, h2).expand(m3, m2, true);
            gaussBlur(m2, w2, h2, BLOOM_SIGMA_UP1 * k, blurTmp);
            float[] up = m1.clone();
            new BilinearGrid(w2, h2, w1, h1).expand(m2, up, true);
            gaussBlur(up, w1, h1, BLOOM_SIGMA_UP2 * k, blurTmp);

            // 最后一次卷积后，原始网格和暂存恰好可分别交给字芯、宽晕；不改写输入掩码。
            System.arraycopy(mask, 0, b, 0, n);
            gaussBlur(b, w, h, BLOOM_SIGMA_CORE * k, blurTmp);
            BilinearGrid innerGrid = new BilinearGrid(w1, h1, w, h);
            innerGrid.expand(up, blurTmp, false);
            gammaBack(blurTmp);
            gammaBack(m3);
            gammaBack(m1);
            return new BloomGlowField(w, h, blurTmp, m3, w3, h3, m1, innerGrid, b);
        } catch (Throwable failure) {
            return null;
        }
    }

    /** Original tint, layer order, ING dither and ARGB quantization applied to a reusable field. */
    public static int[] shadeBloomGlowPixels(BloomGlowField field, double strength, int lightRgb) {
        try {
            float clamped = (float) clamp01(strength);
            if (field == null || clamped <= .004f || (lightRgb & 0xFFFFFF) == 0) return null;
            int w = field.width, h = field.height, n = w * h;
            float lr = ((lightRgb >> 16) & 255) / 255f;
            float lg = ((lightRgb >> 8) & 255) / 255f;
            float lb = (lightRgb & 255) / 255f;
            boolean basis = lightRgb == BLOOM_BASIS;
            if (basis) clamped = 1;
            float[][] tint = basis ? BASIS : bloomTints(lr, lg, lb);
            float wideGain = BLOOM_GAIN_WIDE * clamped, outerGain = BLOOM_GAIN_OUTER * clamped;
            float innerGain = BLOOM_GAIN_INNER * clamped, coreGain = BLOOM_GAIN_CORE * clamped;
            int[] out = new int[n];
            Resampler inner = new Resampler(field.innerGrid, field.inner);
            Resampler outer = new Resampler(field.outerGrid, field.outer);
            // 无彩色的三通道相等，直通 alpha 归一化后 RGB 恒白。
            boolean gray = lr == lg && lg == lb;
            for (int y = 0; y < h; y++) {
                float[] noise = Dither.row(w, y);
                inner.at(y);
                outer.at(y);
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    int i = row + x;
                    float r = 0f, g = 0f, bl = 0f;
                    float v = field.wide[i] * wideGain;
                    r += v * tint[0][0]; g += v * tint[0][1]; bl += v * tint[0][2];
                    v = outer.sample(x) * outerGain;
                    r += v * tint[1][0]; g += v * tint[1][1]; bl += v * tint[1][2];
                    v = inner.sample(x) * innerGain;
                    r += v * tint[2][0]; g += v * tint[2][1]; bl += v * tint[2][2];
                    v = field.core[i] * coreGain;
                    r += v * tint[3][0]; g += v * tint[3][1]; bl += v * tint[3][2];
                    if (basis) {
                        out[i] = 0xff000000 | channel(Math.min(1f, r)) << 16
                                | channel(Math.min(1f, g)) << 8 | channel(Math.min(1f, bl));
                        continue;
                    }
                    float dither = noise != null ? noise[x] : ing(x, y) / 255f;
                    if (gray) {
                        float mx = r + dither;
                        if (mx > .001f) out[i] = (channel(Math.min(1f, mx)) << 24) | 0xffffff;
                        continue;
                    }
                    r = Math.max(0f, r + dither);
                    g = Math.max(0f, g + dither);
                    bl = Math.max(0f, bl + dither);
                    float mx = Math.max(r, Math.max(g, bl));
                    if (mx > .001f) {
                        out[i] = (channel(Math.min(1f, mx)) << 24)
                                | (channel(r / mx) << 16) | (channel(g / mx) << 8) | channel(bl / mx);
                    }
                }
            }
            return out;
        } catch (Throwable failure) {
            return null;
        }
    }

    // 将已舍入为 float 的通道值提升后再加半，避免临界值二次舍入。
    private static int channel(float value) {
        return (int) ((double) (value * 255f) + .5);
    }

    /** 局部坐标的噪声对所有字形都相同。按需生成整行，过大时沿用逐点计算。 */
    private static final class Dither {
        static final int SIDE = 384; // 384² 个 float，最多 576 KiB，无字体或上下文引用。
        static final AtomicReferenceArray<float[]> ROWS = new AtomicReferenceArray<>(SIDE);

        static float[] row(int width, int y) {
            if (width > SIDE || y >= SIDE) return null;
            float[] cached = ROWS.get(y);
            if (cached != null && cached.length >= width) return cached;
            float[] row = new float[(width + 63) & ~63];
            for (int x = 0; x < row.length; x++) row[x] = ing(x, y) / 255f;
            ROWS.compareAndSet(y, cached, row);
            return row;
        }
    }

    static float[][] bloomTints(float lr, float lg, float lb) {
        float[][] tints = new float[4][3];
        float gray = 0.299f * lr + 0.587f * lg + 0.114f * lb;
        for (int layer = 0; layer < tints.length; layer++) {
            float saturation = layer == 1 ? BLOOM_SAT_OUTER : 1f;
            float whiten = layer == 2 ? BLOOM_WHITEN_INNER : layer == 3 ? BLOOM_WHITEN_CORE : 0f;
            float r = gray + (lr - gray) * saturation;
            float g = gray + (lg - gray) * saturation;
            float b = gray + (lb - gray) * saturation;
            r += (1f - r) * whiten;
            g += (1f - g) * whiten;
            b += (1f - b) * whiten;
            tints[layer][0] = r;
            tints[layer][1] = g;
            tints[layer][2] = b;
        }
        return tints;
    }

    /** 灰度场 γ 返程（负值钳零 —— 滑窗浮点误差的微负值经 pow 会成 NaN，碎屏根源）。 */
    private static void gammaBack(float[] a) {
        for (int i = 0; i < a.length; i++) {
            float v = a[i];
            a[i] = v <= 0f ? 0f : (float) Math.pow(v, 1f / 2.2f);
        }
    }

    /**
     * 真高斯核分离模糊（各向同性；输出钳非负）。
     *
     * <p>两个 pass 都是<b>行连续</b>的（早年纵 pass 按 {@code for x { for y }} 走列，
     * 每步跨一行 = 一次 cache miss；154×189 的晕格上实测纵 pass 单步成本是横
     * pass 的 2 倍）。横 pass 拆三段：中间段 [r, w-r) 下标恒在界内，去掉每采样
     * 一次的双重 clamp。纵 pass 按输出行累加，每次读源行也是连续访问，并直接写回
     * {@code a}，省掉整幅累加缓冲。</p>
     *
     * <p>横、纵 pass 对每个像素都保持原来的核偏移累加顺序，只把中间横段改成连续
     * 扫描、把纵 pass 的结果写回输入数组。8bit 量化后的逐像素一致性由
     * TextGlowBloomGoldenTest 用内联的旧实现钉死（15 组参数全 0 差异）。</p>
     *
     * @param tmp 横 pass 的中间缓冲，长度 ≥ w*h，各级共用；横 pass 完成后不再读 a，
     *            纵 pass 可在 a 的当前行直接累加，不需要第二张整幅缓冲。
     */
    private static void gaussBlur(float[] a, int w, int h, float sigma, float[] tmp) {
        if (sigma <= 0.05f) {
            return;
        }
        // 字形留白很大。只跳过严格全零的区域，保留半径 r 的完整扩散区。
        int first = 0, last = w * h - 1;
        while (first <= last && a[first] == 0f) first++;
        if (first > last) return;
        while (a[last] == 0f) last--;
        int top = first / w, bottom = last / w;
        int r = Math.max(1, (int) Math.ceil(sigma * 2.5f));
        float[] k = new float[2 * r + 1];
        float s2 = 2f * sigma * sigma;
        float sum = 0;
        for (int i = -r; i <= r; i++) {
            float v = (float) Math.exp(-i * i / s2);
            k[i + r] = v;
            sum += v;
        }
        for (int i = 0; i < k.length; i++) {
            k[i] /= sum;
        }

        // ---- 横 pass：分三段，中间段去掉 clamp ----
        float[] t = tmp;
        // 字芯与首级的两侧通常都是 pad。零输入在半径外贡献恒为零。
        int left = 0, right = w;
        if ((bottom - top + 1) * 4 < 3 * h && w > 32) {
            left = w;
            right = 0;
            for (int row = top * w; row <= bottom * w; row += w) {
                int x = 0;
                while (x < left && a[row + x] == 0f) x++;
                if (x < left) left = x;
                x = w;
                while (x > right && a[row + x - 1] == 0f) x--;
                if (x > right) right = x;
            }
            left = Math.max(0, left - r);
            right = Math.min(w, right + r);
        }
        int midStart = Math.max(left, Math.min(r, right));
        int midEnd = Math.max(midStart, Math.min(right, w - r));
        for (int y = top; y <= bottom; y++) {
            int row = y * w;
            for (int x = left; x < midStart; x++) {
                float acc = 0;
                for (int i = -r; i <= r; i++) {
                    acc += a[row + clampIdx(x + i, w)] * k[i + r];
                }
                t[row + x] = acc;
            }
            // 同一权重扫一段连续像素；每个像素仍按 -r..r 顺序累加。
            java.util.Arrays.fill(t, row + midStart, row + midEnd, 0f);
            for (int i = -r; i <= r; i++) {
                float kv = k[i + r];
                for (int x = row + midStart; x < row + midEnd; x++) {
                    t[x] += a[x + i] * kv;
                }
            }
            for (int x = midEnd; x < right; x++) {
                float acc = 0;
                for (int i = -r; i <= r; i++) {
                    acc += a[row + clampIdx(x + i, w)] * k[i + r];
                }
                t[row + x] = acc;
            }
        }

        // ---- 纵 pass：按输出行连续访问，直接写回 a ----
        // 每个像素仍按 -r..r 的核偏移顺序累加，避免第二张整幅累加缓冲。
        for (int y = Math.max(0, top - r); y <= Math.min(h - 1, bottom + r); y++) {
            int row = y * w;
            java.util.Arrays.fill(a, row + left, row + right, 0f);
            // tmp 复用于各级，未写入行可能有旧数据。仅边界本身非空时保留 clamp 延拓。
            int from = top == 0 ? -r : Math.max(-r, top - y);
            int to = bottom == h - 1 ? r : Math.min(r, bottom - y);
            for (int dy = from; dy <= to; dy++) {
                float kv = k[dy + r];
                if (kv == 0f) continue;
                int srow = clampIdx(y + dy, h) * w;
                for (int x = left; x < right; x++) {
                    a[row + x] += t[srow + x] * kv;
                }
            }
            for (int x = row + left; x < row + right; x++) {
                a[x] = Math.max(0f, a[x]);
            }
        }
    }

    /** 下标夹紧到 [0, n-1]（gaussBlur 的边缘延拓口径）。 */
    private static int clampIdx(int v, int n) {
        return v < 0 ? 0 : (v >= n ? n - 1 : v);
    }

    /** 2×2 box 下采样（天然低通）。 */
    private static float[] down2(float[] s, int w, int h) {
        int dw = w / 2, dh = h / 2;
        float[] d = new float[dw * dh];
        for (int dy = 0; dy < dh; dy++) {
            int y0 = dy * 2, y1 = Math.min(h - 1, dy * 2 + 1);
            for (int dx = 0; dx < dw; dx++) {
                int x0 = dx * 2, x1 = Math.min(w - 1, dx * 2 + 1);
                d[dy * dw + dx] = (s[y0 * w + x0] + s[y0 * w + x1] + s[y1 * w + x0] + s[y1 * w + x1]) * 0.25f;
            }
        }
        return d;
    }

    /** 字形覆盖通常来自 8 位 alpha；只复用精确匹配的线性值，不量化浮点掩码。 */
    private static final class Coverage {
        static final float[] LINEAR = new float[256];
        static {
            for (int i = 1; i < LINEAR.length; i++) LINEAR[i] = linearize(i / 255f);
        }
    }

    private static float linearize(float v) {
        float hard = Math.max(v - BLOOM_THRESH, 0);
        float soft = BLOOM_KNEE * Math.max(0f, Math.min(v - BLOOM_THRESH + BLOOM_KNEE, 2 * BLOOM_KNEE));
        soft = soft * soft / (4 * BLOOM_KNEE + 1e-4f);
        return (float) Math.pow(Math.max(hard, soft), 2.2);
    }

    private static float[] brightPass(float[] mask, int n) {
        float[] base = new float[n];
        for (int i = 0; i < n; i++) {
            float v = mask[i];
            if (v <= 1e-4f) continue;
            int alpha = Math.round(v * 255f);
            base[i] = alpha <= 255 && v == alpha / 255f ? Coverage.LINEAR[alpha] : linearize(v);
        }
        return base;
    }

    // ==================== 行级辉光（指数色调映射管线）====================
    // 与上面的 Ultra 晕格管线并列的第二套算法，服务「整行一枚光晕 quad」的通路：
    // 单格金字塔 + 指数色调映射合成。两者刻意不复用参数：
    //
    //   * 晕格是逐字的，一格只有几像素宽，σ 必须贴合单字笔画，靠分层加色把
    //     「墨 → 光」的亮度阶梯拼出来；
    //   * 行级是一整行一张，格宽是格高的十几倍，可以直接把整行的光能铺开——
    //     于是换成指数色调映射 c = 1 - exp(-e)，亮处自己趋向白、暗尾永远不断，
    //     不需要再手工分「宽晕场 / 外圈饱和 / 内圈字色 / 白核」四层。
    //
    // 下标 0 是最小一级（最大范围），逐级放大叠回来：小级给弥散的大光晕，
    // 大级给贴着笔画的亮边。

    /**
     * 行级辉光的降采样级数。7 级到 1/128：行级位图本身已按 2× 超采样烘，
     * 再降 7 级后最外层的光能铺满整行，肉眼看是贴在字后的一大团柔光。
     */
    public static final int ROW_GLOW_LEVELS = 7;

    /**
     * 行级辉光上采样的叠加强度：<b>必须小于 1</b>。
     *
     * <p>上行链是「本级能量 + gain × 放大后的更小一级」。gain ≥ 1 时这个序列
     * 不收敛 —— 每级都放大一点，六级下来整张画布被推进指数色调映射的饱和区，
     * 光晕退化成一块实心白（能量表实测：gain=1.15 时 92% 像素饱和）。
     * gain 越小，光晕里「大范围弥散」的比重越低、越贴字。</p>
     *
     * <p>0.30 ~ 0.45 是实测区间：字芯仍能到白热，同时只有不到 1% 的像素饱和。</p>
     */
    static final float ROW_GLOW_GAIN_BASE = 0.30f;
    static final float ROW_GLOW_GAIN_SPREAD = 0.15f;

    /**
     * 行级辉光的曝光系数。指数色调映射 c = 1 - exp(-e) 在 e = 1 时到 0.63、
     * e = 2 时到 0.86、e = 3 时 0.95 —— 乘 4 让满强度的字芯稳稳过曝成白，
     * 而晕的外圈还留在 0.1 上下，形成「中心白热、外圈带色」的层次。
     */
    static final float ROW_GLOW_EXPOSURE = 4.0f;

    /**
     * 行级辉光合成时向白色靠拢的力度（0 = 完全不提白，1 = 高能区全白）。
     * 指数色调映射本身已让高能区趋白；再补这一档让字芯越过「亮」到「白热」。
     * 1.0 是实测定案：字芯三通道齐平 255 附近，外圈色相不受影响。
     */
    static final float ROW_GLOW_WHITEN = 1.0f;

    /**
     * 行级辉光烘焙。输入整行字形覆盖掩码（0..1），输出<b>直通 alpha</b> 的
     * ARGB int[]（rgb 存满强度光色、alpha 存强度 —— 加色混合下贡献 rgb×alpha
     * 无损；全透明 texel 为 0）。
     *
     * <p>管线：soft-knee 亮部提取 → γ2.2 进线性域 → 逐级 1/2 降采样（每级先
     * 低通，防高频混叠成块）→ 从最小一级逐级放大叠加（8 点帐篷滤波，轴向 ×1、
     * 对角 ×2）→ 指数色调映射合成 → 直通 alpha 输出。</p>
     *
     * <p><b>不做任何抖动</b>：本通路刻意保持像素的干净量化，暗尾的台阶由调用方
     * 的超采样与纹理 LINEAR 过滤消化。</p>
     *
     * @param mask     字形覆盖度（0..1），长 w×h，行主序
     * @param fontPx   掩码所在域的字号（像素）；σ 按 fontPx/50 等比缩放
     * @param spread   扩散 0..1，越大光晕越散
     * @param strength 发光强度 0..1
     * @param lightRgb 光色（低 24 位）
     * @return 直通 alpha 的 ARGB 像素；参数非法或异常时返回 null
     */
    public static int[] bakeRowGlowPixels(float[] mask, int w, int h, float fontPx,
                                          double spread, double strength, int lightRgb) {
        try {
            float clamped = (float) clamp01(strength);
            if (mask == null || w < 2 || h < 2 || (long) w * h > mask.length || clamped <= .004f) {
                return null;
            }
            if ((lightRgb & 0xFFFFFF) == 0) {
                return null;   // 黑光色 = 不发光
            }
            // 行级不等宽：金字塔级数受短边约束，密铺的小行少降几级
            int levels = ROW_GLOW_LEVELS;
            while (levels > 1 && (Math.min(w, h) >> levels) < 2) {
                levels--;
            }
            float k = (float) (fontPx / 50.0 * Math.max(.05, spread));
            float lr = ((lightRgb >> 16) & 255) / 255f;
            float lg = ((lightRgb >> 8) & 255) / 255f;
            float lb = (lightRgb & 255) / 255f;

            // ---- 亮部提取（soft-knee）→ 线性域 ----
            int n = w * h;
            float[] base = brightPass(mask, n);

            // 各级共用横 pass 的暂存，纵 pass 就地写回本级。
            float[] blurTmp = new float[n];

            // ---- 下行：逐级先低通再降采样 ----
            // 只有第一级在原网格上做高斯（这一级负责把抗锯齿边缘揉开，是唯一的
            // 大半径卷积）；之后每级都在已经缩小的网格上低通，σ 折算回本级域后
            // 只有 0.8~1.2px，成本随面积平方下降。
            float[][] lv = new float[levels][];
            int[] lw = new int[levels];
            int[] lh = new int[levels];
            gaussBlur(base, w, h, BLOOM_SIGMA_PRE * k, blurTmp);
            float[] cur = base;
            int cw = w, ch = h;
            for (int i = 0; i < levels; i++) {
                // down2 内部按 w/2 取尺寸（向下取整）；这里必须用同一口径，
                // 否则短边为奇数时下一轮越界（行级格宽常是奇数）
                int nw = Math.max(1, cw / 2);
                int nh = Math.max(1, ch / 2);
                cur = down2(cur, cw, ch);
                cw = nw;
                ch = nh;
                // 降采样后的本级域低通：σ 按域比例折回（像素域 σ / 2^i）
                gaussBlur(cur, cw, ch, BLOOM_SIGMA_M1 * k, blurTmp);
                lv[i] = cur;
                lw[i] = cw;
                lh[i] = ch;
            }

            // ---- 上行：从小到大逐级叠加（历史帐篷核）----
            // 口径（标准 bloom 上行）：每级把「更小一级的结果」放大到本级，
            // 乘扩散系数后叠加到<b>本级自身的能量</b>上；本级能量只计一次。
            //
            // 保留原核与 gain 的组合，不再额外除级数；早期版本
            // 额外给每级乘了 stepGain 的同时又把上一级全额累加，等于「平均 ×
            // 逐级放大」，七级下来 mean 涨到 9 倍，整张画布推进 1-exp 饱和区，
            // 光晕退化成实心白（探针实拍 + 逐级能量表确认）。
            //
            // 扩散由 gain 控制：gain 越大，大范围的成分占比越高，光晕越散。
            float gain = ROW_GLOW_GAIN_BASE
                    + (float) clamp01(spread) * ROW_GLOW_GAIN_SPREAD;
            float[] up = lv[levels - 1];
            int uw = lw[levels - 1], uh = lh[levels - 1];
            for (int i = levels - 2; i >= 0; i--) {
                // 先把本级内容接过来，再把放大后的模糊级按 gain 叠上去
                float[] acc = lv[i];
                addTent(up, uw, uh, acc, lw[i], lh[i], gain);
                up = acc;
                uw = lw[i];
                uh = lh[i];
            }
            // 回到原网格，复用已经完成下采样的底层缓冲。
            float[] energy = base;
            new BilinearGrid(uw, uh, w, h).expand(up, energy, false);

            // ---- 指数色调映射合成 → 直通 alpha ----
            // e 是线性域的累计光能。c = 1 - exp(-e × exposure) 永不硬截断：
            // 亮处渐近 1（白热），暗处按比例保留，尾巴一直拖到 0。
            int[] out = new int[w * h];
            for (int i = 0; i < out.length; i++) {
                float e = energy[i] * clamped * ROW_GLOW_EXPOSURE;
                if (e <= 1e-4f) continue;
                float c = 1f - (float) Math.exp(-e);
                int a = Math.round(Math.min(1f, c) * 255f);
                if (a <= 0) continue;
                // 暗尾没有提白，直接使用原始 8 位颜色。白光也不必重复做三通道插值。
                if (c <= .35f || (lightRgb & 0xFFFFFF) == 0xFFFFFF) {
                    out[i] = (a << 24) | (lightRgb & 0xFFFFFF);
                    continue;
                }
                // 白热：按「超出中灰的程度」做幂次提白。指数色调映射本身让亮处
                // 趋近 1，但那只把 <b>亮度</b> 拉满，光色仍留在色相上 —— 红光的
                // 字芯会停在 (255,120,110) 这种「很亮的红」而不是白。这里用
                // (c-0.35)/0.65 的平方做权重，只在真正的高能区才把三通道推向白，
                // 外圈几乎不动，色相保留。
                float over = Math.max(0f, (c - 0.35f) / 0.65f);
                float whiten = over * over * ROW_GLOW_WHITEN;
                float r = lr + (1f - lr) * whiten;
                float g = lg + (1f - lg) * whiten;
                float bl = lb + (1f - lb) * whiten;
                out[i] = (a << 24)
                        | (Math.min(255, Math.round(r * 255f)) << 16)
                        | (Math.min(255, Math.round(g * 255f)) << 8)
                        | Math.min(255, Math.round(bl * 255f));
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 行级辉光的留白（烘焙像素）：金字塔最外一层的 3σ 之外已不可见。
     *
     * <p>口径与管线严格对齐 —— 每一级的等效半径 = 本级自身低通 σ 加上「缩小
     * 前那一级的累计半径 ÷ 2」（光能随降采样等比缩进）。从第 0 级递推到最后
     * 一级即最外层半径，而不是把各级 σ 直接相加（那样会高估成 15 倍）。</p>
     */
    public static int rowGlowPadding(float fontPx, double spread) {
        float k = (float) (fontPx / 50.0 * Math.max(.05, spread));
        // 第 0 级（降 1 次后）的等效半径：原网格预低通 + 本级低通
        float sigma = (BLOOM_SIGMA_PRE * k + BLOOM_SIGMA_M1 * k) * 0.5f;
        for (int i = 1; i < ROW_GLOW_LEVELS; i++) {
            sigma = sigma * 0.5f + BLOOM_SIGMA_M1 * k;
        }
        return (int) Math.ceil(3.0 * sigma);
    }

    /**
     * 历史帐篷核的右上和左下各出现两次。复用采样但不合并权重、不改变加法顺序，
     * 保留原版色调映射前的浮点舍入。直接累加到目标级，避免逐级创建临时图。
     */
    static void addTent(float[] source, int w, int h, float[] target, int uw, int uh, float gain) {
        BilinearGrid grid = new BilinearGrid(w, h, uw, uh, true);
        Resampler above = new Resampler(grid, source);
        Resampler center = new Resampler(grid, source);
        Resampler below = new Resampler(grid, source);
        for (int y = 0; y < uh; y++) {
            above.at(y + uh);
            center.at(y);
            below.at(y + 2 * uh);
            for (int x = 0; x < uw; x++) {
                int left = x + uw, right = x + 2 * uw;
                float upperRight = above.sample(right);
                float lowerLeft = below.sample(left);
                float acc = center.sample(x) * 4f
                        + center.sample(left) + center.sample(right)
                        + upperRight + lowerLeft
                        + above.sample(left) * 2f + upperRight * 2f
                        + below.sample(right) * 2f + lowerLeft * 2f;
                target[y * uw + x] += (acc / 12f) * gain;
            }
        }
    }

    /** Interleaved Gradient Noise（Jimenez 2014）：±0.5 LSB 有序抖动，消 8bit 量化条带。 */
    private static float ing(int x, int y) {
        float v = 52.9829189f * fract(0.06711056f * x + 0.00583715f * y);
        return fract(v) - 0.5f;
    }

    private static float fract(float v) {
        return v - (float) Math.floor(v);
    }

    /** 各档的层参数：σ 比例（×字号×spread）× 层 α（×强度）。探针实测定格。 */
    private static final double[][] TIER_SIGMAS = {
            {0.26},                                              // Standard 单层宽晕
            {0.26, 0.055},                                       // HQ 外柔晕 + 内亮环
            {0.55, 0.24, 0.05, 0.02},                            // Ultra 三尺度 Bloom + 白芯
    };
    private static final double[][] TIER_ALPHAS = {
            {0.50},
            {0.34, 0.68},
            {0.14, 0.34, 0.80, 0.22},
    };

    private TextGlow() {
    }

    /** Prepare the configured blur filters during the lyric lead-in, before the first glyph is visible. */
    public static void prepareGlowMasks(double spread, int tier) {
        double scale = 64.0 * Math.max(.05, spread);
        int t = Math.max(GLOW_TIER_STANDARD, Math.min(GLOW_TIER_ULTRA, tier));
        for (double sigma : TIER_SIGMAS[t]) {
            SkijaGfx.fillBlurred(0xFFFFFFFF, (float) (scale * sigma));
        }
    }

    public static void draw(CFontRenderer font, String text, double x, double y,
                            int rgb, double alpha, double strength) {
        draw(font, text, x, y, rgb, alpha, strength, 1.0);
    }

    /**
     * @param rgb      光的颜色，低 24 位有效；一般就是字本身的颜色
     * @param alpha    这段文字的基础不透明度（0~1），淡入淡出乘在这里
     * @param strength 发光强度（0~1），0 表示整条链路跳过
     * @param spread   扩散倍率，1.0 是歌词的默认口径；调大光晕更散更远
     */
    public static void draw(CFontRenderer font, String text, double x, double y,
                            int rgb, double alpha, double strength, double spread) {
        Canvas target = SkijaGfx.canvas();
        if (target == null) {
            return;
        }
        drawOn(target, font, text, x, y, rgb, alpha, strength, spread);
    }

    /**
     * 画到<b>指定的</b>画布 —— 3D 世界歌词的纹理烘焙用：光晕与文字一起烘进一张离屏位图。
     * 语义与 {@link #draw} 完全一致（同样的三层 sigma/alpha、加色混合），只是画布由调用方给。
     */
    public static void drawOn(Canvas canvas, CFontRenderer font, String text, double x, double y,
                              int rgb, double alpha, double strength, double spread) {
        if (canvas == null || font == null || text == null || text.isEmpty()) {
            return;
        }
        double clampedStrength = clamp01(strength);
        double clampedAlpha = clamp01(alpha);
        if (clampedStrength <= .004 || clampedAlpha <= .004) {
            return;
        }
        double scale = font.sizePx * Math.max(.05, spread);
        BlendMode previousBlend = SkijaGfx.blendMode();
        SkijaGfx.setBlendMode(BlendMode.PLUS);
        try {
            // 辉光的观感关键：晕要「薄」。过去三层把文字实体重画三遍，紧贴笔画
            // 处三层 alpha 加色叠出近不透明的实色壳 —— 用户反馈「像包了一层
            // 颜色」。改法：两层都把整体 alpha 压低、只保留大 σ 的柔晕与中 σ
            // 的过渡（小 σ 层紧贴笔画、与墨色本体几乎重合，视觉上只会形成
            // 壳，删掉由墨色本体自己提供「亮边」）。晕形仍然是文字形状的
            // blur 副本，但因为 alpha 低、无小 σ 层，笔画边缘由墨色抗锯齿
            // 灰阶直接过渡到柔晕，不再是「色壳包字」。
            for (int layer = 0; layer < 2; layer++) {
                double layerAlpha = clampedAlpha * clampedStrength * LAYER_ALPHA[layer];
                if (layerAlpha <= .003) {
                    continue;
                }
                font.drawGlyphsOn(canvas, text, x, y, withAlpha(rgb, layerAlpha), 255,
                        (float) (scale * SIGMA_RATIO[layer]), null);
            }
        } finally {
            SkijaGfx.setBlendMode(previousBlend);
        }
    }

    /**
     * 3D 世界歌词<b>独立晕格</b>的烘焙口：只画高斯光形、不画墨迹。晕格与墨格
     * 在渲染层以「晕在下（加色）、墨在上（正常）」叠加 —— 这是唯一能同时得到
     * 「字锐利 + 光真发光」的合成：加色只增不减，亮背景上光晕融入、暗背景上
     * 浮出，永远不会像 alpha 混合那样把背景压成灰雾（旧「烘进同一张格」的观感
     * 问题根源，见 docs/方案-3D歌词真实发光.md）。
     *
     * <p>与 {@link #drawOn} 同样是加色（PLUS）画进烘焙位图；只是 σ 链与能量
     * 口径换用 {@link #GLOW_SIGMA_RATIO}/{@link #GLOW_LAYER_ALPHA}。调用方
     * 用 {@link #glowPadding} 计算留白。
     *
     * @param rgb      光的颜色，低 24 位有效（跟随字色模式由调用方解析后传入）
     * @param strength 发光强度（0~1），0 表示整条链路跳过
     * @param spread   扩散倍率，1.0 是默认口径
     */
    public static void drawGlowOn(Canvas canvas, CFontRenderer font, String text, double x, double y,
                                  int rgb, double strength, double spread) {
        drawGlowOn(canvas, font, text, x, y, rgb, 0, strength, spread);
    }

    /**
     * 带墨色回收的晕格绘制：内层 σ（贴字亮环）的光色向墨色回收 —— 墨→光的
     * 色相过渡由内层接通，自定义光色（尤其白光）不再以亮环形式包住彩色墨字
     * （「色壳」割裂感的来源）；外层 σ 保留纯光色弥散。ink = 本字最终墨色，
     * 0 = 无墨色可回收（两层都用光色，退回旧口径）。
     */
    public static void drawGlowOn(Canvas canvas, CFontRenderer font, String text, double x, double y,
                                  int rgb, int ink, double strength, double spread) {
        drawGlowOn(canvas, font, text, x, y, rgb, ink, strength, spread, GLOW_TIER_DEFAULT);
    }

    /**
     * 指定质量档的晕格绘制。分层语义（探针定格，见 _scratch/glowprobe）：
     * <ul>
     *   <li><b>Standard</b>：单层宽晕 —— Emission + Outer Glow，最省。</li>
     *   <li><b>High</b>（默认）：外层柔晕 + 双层 Halo（背景融合）+ 内层贴字
     *       亮环（光色向墨回收 55%，墨→光过渡无色壳）。</li>
     *   <li><b>Ultra</b>：HQ 全部 + 第三层超宽弥散（多尺度 Bloom）+ 极窄白芯
     *       （能量过曝趋白，真实发光体质感）。</li>
     * </ul>
     * ink = 本字最终墨色（0 = 无墨可回收，内层退纯光色）。
     */
    public static void drawGlowOn(Canvas canvas, CFontRenderer font, String text, double x, double y,
                                  int rgb, int ink, double strength, double spread, int tier) {
        if (canvas == null || font == null || text == null || text.isEmpty()) {
            return;
        }
        double clampedStrength = clamp01(strength);
        if (clampedStrength <= .004) {
            return;
        }
        double scale = font.sizePx * Math.max(.05, spread);
        BlendMode previousBlend = SkijaGfx.blendMode();
        SkijaGfx.setBlendMode(BlendMode.PLUS);
        try {
            int t = Math.max(GLOW_TIER_STANDARD, Math.min(GLOW_TIER_ULTRA, tier));
            double[] sigmas = TIER_SIGMAS[t];
            for (int layer = 0; layer < sigmas.length; layer++) {
                int argb = glowLayerArgb(rgb, ink, clampedStrength, t, layer);
                if (argb == 0) {
                    continue;
                }
                font.drawGlyphsOn(canvas, text, x, y, argb, 255,
                        (float) (scale * sigmas[layer]), null);
            }
        } finally {
            SkijaGfx.setBlendMode(previousBlend);
        }
    }

    /** 指定档的发光层数（{@link #glowLayerArgb}/{@link #glowLayerSigma} 的下标上限）。 */
    public static int glowLayerCount(int tier) {
        return TIER_SIGMAS[Math.max(GLOW_TIER_STANDARD, Math.min(GLOW_TIER_ULTRA, tier))].length;
    }

    /**
     * 第 layer 层的高斯 σ（与 {@link #drawGlowOn} 同口径：字号 × spread × 层比例，
     * 局部坐标 —— MaskFilter 默认随 CTM 缩放）。
     */
    public static float glowLayerSigma(double fontSizePx, double spread, int tier, int layer) {
        int t = Math.max(GLOW_TIER_STANDARD, Math.min(GLOW_TIER_ULTRA, tier));
        return (float) (fontSizePx * Math.max(.05, spread) * TIER_SIGMAS[t][layer]);
    }

    /**
     * 第 layer 层的 ARGB（光色/墨回收/白芯 + 层 alpha × 强度），与 {@link #drawGlowOn}
     * 逐层同值。层被跳过（alpha ≤ 0.003）时返回 0 —— 非跳过层 alpha 至少为 1，
     * 不会与 0 混淆。供按层选择绘制方式（缓存遮罩 / 实时模糊）的调用方使用。
     */
    public static int glowLayerArgb(int rgb, int ink, double strength, int tier, int layer) {
        int t = Math.max(GLOW_TIER_STANDARD, Math.min(GLOW_TIER_ULTRA, tier));
        double layerAlpha = clamp01(strength) * TIER_ALPHAS[t][layer];
        if (layerAlpha <= .003) {
            return 0;
        }
        int light = rgb & 0xFFFFFF;
        int inkC = ink & 0xFFFFFF;
        int layerRgb = light;
        if (t == GLOW_TIER_HIGH && layer == 1 && inkC != 0) {
            layerRgb = mixRgb(light, inkC, 0.55f);   // 内亮环：墨回收
        }
        if (t == GLOW_TIER_ULTRA && layer == 2 && inkC != 0) {
            int recovered = mixRgb(light, inkC, 0.55f);
            layerRgb = mixRgb(recovered, 0xFFFFFF, 0.35f);   // 亮环 + 白芯
        }
        if (t == GLOW_TIER_ULTRA && layer == 3) {
            layerRgb = 0xFFFFFF;                          // 极窄白芯
        }
        return withAlpha(layerRgb, layerAlpha);
    }

    /** Same glow stack as drawGlowOn, applied to one pre-positioned glyph batch. */
    public static void drawGlowBlobOn(Canvas canvas, TextBlob blob, double fontSizePx,
                                      double x, double y, int rgb, int ink,
                                      double strength, double spread, int tier) {
        if (canvas == null || blob == null) return;
        double clampedStrength = clamp01(strength);
        if (clampedStrength <= .004) return;
        double scale = fontSizePx * Math.max(.05, spread);
        BlendMode previousBlend = SkijaGfx.blendMode();
        SkijaGfx.setBlendMode(BlendMode.PLUS);
        try {
            int t = Math.max(GLOW_TIER_STANDARD, Math.min(GLOW_TIER_ULTRA, tier));
            double[] sigmas = TIER_SIGMAS[t];
            for (int layer = 0; layer < sigmas.length; layer++) {
                int argb = glowLayerArgb(rgb, ink, clampedStrength, t, layer);
                if (argb == 0) continue;
                Paint paint = SkijaGfx.fillBlurred(argb, (float) (scale * sigmas[layer]));
                canvas.drawTextBlob(blob, (float) x, (float) y, paint);
            }
        } finally {
            SkijaGfx.setBlendMode(previousBlend);
        }
    }

    /** 按通道线性混色。 */
    private static int mixRgb(int a, int b, double t) {
        int r = (int) (((a >> 16 & 255) + ((b >> 16 & 255) - (a >> 16 & 255)) * t) + 0.5);
        int g = (int) (((a >> 8 & 255) + ((b >> 8 & 255) - (a >> 8 & 255)) * t) + 0.5);
        int b2 = (int) (((a & 255) + ((b & 255) - (a & 255)) * t) + 0.5);
        return (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b2);
    }

    /**
     * 独立晕格向外扩出去多少烘焙像素。取 3σ₀：高斯尾巴在那之外已不可见。
     * 墨格与晕格的 quad 以同一 (x,y) 锚点对齐（晕格 pad ≥ 墨格 pad），晕格
     * 必须按自己的 pad 留白，否则大扩散档光晕被格边切成方块。
     */
    public static int glowPadding(CFontRenderer font, double spread) {
        return glowPadding(font, spread, GLOW_TIER_DEFAULT);
    }

    /** 指定档的晕格留白。Ultra 将三倍宽晕等效 σ 折算到晕格烘焙域。 */
    public static int glowPadding(CFontRenderer font, double spread, int tier) {
        if (font == null) {
            return 0;
        }
        int t = Math.max(GLOW_TIER_STANDARD, Math.min(GLOW_TIER_ULTRA, tier));
        if (t == GLOW_TIER_ULTRA) {
            // font.sizePx 是墨格 5× 域字号；晕格在 GLOW_BAKE_SCALE× 域烘焙，σ 随域字号等比缩放
            float sigmaGlowDomain = bloomWideSigma(font.sizePx, spread) * (GLOW_BAKE_SCALE / 5.0f);
            return (int) Math.ceil(3.0 * sigmaGlowDomain);
        }
        double widest = TIER_SIGMAS[t][0];
        return (int) Math.ceil(3.0 * font.sizePx * Math.max(.05, spread) * widest);
    }

    /**
     * 光晕向外扩出去多少像素。往离屏图层里画发光时，图层四周至少要留这么宽的白，
     * 否则边界会把光晕切成方块——sigma 比原先那个偏移半径大得多，这个坑很容易踩。
     *
     * <p>取 3σ：高斯在那之外的尾巴已经看不见了。
     */
    public static int padding(CFontRenderer font, double spread) {
        if (font == null) {
            return 0;
        }
        return (int) Math.ceil(3.0 * font.sizePx * Math.max(.05, spread) * SIGMA_RATIO[0]);
    }

    private static int withAlpha(int rgb, double alpha) {
        int a = (int) Math.round(clamp01(alpha) * 255.0);
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    private static double clamp01(double value) {
        return value < 0 ? 0 : (value > 1 ? 1 : value);
    }
}
