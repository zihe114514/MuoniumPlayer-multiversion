package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.ncm.music.cover.CoverGradientColors;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.settings.HudConfig;

/**
 * 3D 世界歌词的设置快照门面。
 *
 * <p>各树的世界歌词桥在渲染线程从共享的 {@link HudConfig} 取一次快照。
 * 同一帧的所有行、图集预热和商籁画布共用同一份色板。</p>
 */
public final class WorldLyricsSettings implements WorldLyricsState.Params {

    @Override public double distance() { return distance; }
    @Override public boolean distanceRandom() { return distanceRandom; }
    @Override public double distanceMin() { return distanceMin; }
    @Override public double distanceMax() { return distanceMax; }
    @Override public double distanceStepPercent() { return distanceStepPercent; }
    @Override public double spreadDeg() { return spreadDeg; }
    @Override public double scale() { return scale; }
    @Override public boolean facePlayer() { return facePlayer; }
    @Override public boolean keepAway() { return keepAway; }
    @Override public boolean wordPop() { return wordPop; }
    @Override public boolean splitLines() { return splitLines; }
    @Override public boolean cadenza() { return cadenza; }
    @Override public boolean huiguang() { return huiguang; }
    @Override public boolean sonnet() { return sonnet; }
    @Override public boolean stayOnScreen() { return stayOnScreen; }
    @Override public int screenAnchor() { return screenAnchor; }
    @Override public boolean aboveGround() { return aboveGround; }
    @Override public boolean keepDistance() { return keepDistance; }
    @Override public int translationMode() { return translation; }
    @Override public boolean translationEffects() { return translationEffects; }
    @Override public int glowMode() { return glowMode; }
    @Override public boolean hudDraw() { return hudDraw; }

    public boolean enabled;
    public double distance = 10.5;
    /** 随机距离（issue #45）：每句在 [distanceMin, distanceMax] 内抽一个距离。 */
    public boolean distanceRandom;
    /** 随机距离区间（已归一：下限 ≤ 上限，且都在 3..48 内）。 */
    public double distanceMin = 10.5;
    public double distanceMax = 10.5;
    /** 相邻两句距离的单次最大变化量（上一句的百分比）；0 = 不限。 */
    public double distanceStepPercent;
    public boolean facePlayer = true;
    public boolean keepAway = true;
    public double spreadDeg = 30.0;
    public double scale = 1.0;
    /** 现代化渲染风格：Skija 超采样字形 + TextGlow 烘焙发光。关 = 原版像素字。 */
    public boolean styleModern = true;
    public boolean splitLines = true;
    public boolean glowEnabled = true;
    public float glowStrength = 0.35f;
    public float glowSpread = 1.3f;

    /** 发光质量档（TextGlow.GLOW_TIER_*）：0 Standard / 1 High / 2 Ultra(默认，HDR bloom)。 */
    public int glowTier = TextGlow.GLOW_TIER_DEFAULT;
    /** 发光形态（WorldLyricsState.GLOW_*）：0 经典（逐字晕格）/ 1 辉光（行级金字塔）。 */
    public int glowMode = WorldLyricsState.GLOW_CLASSIC;

    // 宿主逐帧声明，不能写入设置或从上一帧继承。只有逐字加色且能调节顶点 alpha 时可用。
    private boolean vertexGlow;
    private boolean glowBasis;

    public void useVertexGlow(boolean supported) {
        vertexGlow = supported && styleModern && (huiguang || cadenza) && !sonnet && !blossom
                && glowEnabled && glowMode == WorldLyricsState.GLOW_CLASSIC && glowTier == TextGlow.GLOW_TIER_ULTRA;
        glowBasis = false;
    }

    boolean vertexGlow() { return vertexGlow; }

    /** Only a pass that decodes the coefficient texture can opt in, even on the same device. */
    public void useGlowBasis(boolean supported) { glowBasis = vertexGlow && supported; }
    boolean glowBasis() { return glowBasis; }

    int glowBakeColor(int rgb, float requested) {
        return glowBasis && requested > .004f && requested <= .5f && (rgb & 0xffffff) != 0
                ? TextGlow.BLOOM_BASIS : rgb & 0xffffff;
    }

    /** 同色暗、亮、飞行三个档共用一格。保留截止值和强光的原始饱和行为。 */
    public float glowBakeStrength(float requested) {
        return vertexGlow && requested > .004f && requested <= .5f ? .5f : requested;
    }

    public int glowVertexAlpha(float alpha, float requested) {
        float baked = glowBakeStrength(requested);
        if (requested == baked) return (int) (alpha * 255f) & 255;
        return Math.round(255f * Math.min(1f, Math.max(0f, alpha * requested / baked)));
    }

    public int glowColorRgb = 0xFFFFFF;
    /** 发光颜色来源档：0 = 跟随字色（逐字联动文字色/渐变/关键字） / 1 = 自定义色板。 */
    public int glowColorMode = 1;
    public int colorRgb = 0xFFFFFF;
    /** 文字颜色是否被取色器自定义过（false = 用默认纯白）。 */
    public boolean colorCustom;
    public boolean wordPop;
    public boolean textFlash;
    /** 心象动效模式（仅现代化引擎生效）：整行分块、按块的出入场动画/呼吸/块色画。 */
    public boolean cadenza;
    /** 绘光动效模式（仅现代化引擎生效）：换句逐字飞行重排 + 径迹拖尾 + 卡拉OK点亮。 */
    public boolean huiguang;
    public boolean huiguangTrails = true;
    /** 商籁文字 PV：海报构图、词块动入场、字面回声与 hero 闪点；不绘制背景。 */
    public boolean sonnet;
    public boolean blossom;
    /** 商籁文字装饰：词块引导线、丝带和粒子。 */
    public boolean sonnetDecorations = true;
    /** 商籁字形特效：描边装饰字、空心回声与色散边缘。 */
    public boolean sonnetGlyphEffects = true;
    /** 回屏保持（stayOnScreen）：转开视角时歌词滑回视野边缘。 */
    public boolean stayOnScreen;
    /** 出现位置预设（WorldLyricsState.ANCHOR_*）：0 中心 / 1 左上 / 2 右上 / 3 左下 /
     *  4 右下 / 5 随机（每句在 NDC 安全区里换一个位置）。 */
    public int screenAnchor = WorldLyricsState.ANCHOR_CENTER;
    /** 距离保持：移动时锚点随玩家整体平移（含上下），径向距离恒收敛到设定值。 */
    public boolean keepDistance = true;
    /** Above ground：歌词中心不低于眼睛下方 0.5 格。 */
    public boolean aboveGround;
    /** 显示翻译档：0 关 / 1 整行淡入 / 2 逐字点亮（WorldLyricsState.TRANSLATION_*）。 */
    public int translation = 1;
    /** 翻译副行的绘光特效（点亮闪点 + 微飞径迹）：仅逐字点亮档有意义。 */
    public boolean translationEffects = false;
    /** 封面代表色来源档：0 关 / 1 自动提取 / 2 手动色板。 */
    public int coverColorMode = 0;
    /** 封面渐变：歌词与翻译按色板从左到右渐变（需 coverColorMode != 0）。 */
    public boolean coverColorGradient = false;
    // 只在渲染线程更新；数组发布后不再原地修改，旧帧和商籁场景可以安全借用。
    private static int[] manualPalette, automaticPalette;
    private static int automaticVersion = -1;
    private int[] palette;

    int[] coverPalette() {
        return coverColorMode == 0 ? null : palette;
    }

    private static int[] capturePalette(int mode) {
        if (mode == 0) return null;
        if (mode == 1) {
            int version = CoverGradientColors.version();
            if (automaticVersion != version) {
                int[] colors = CoverGradientColors.snapshot();
                if (colors.length == 0) automaticPalette = null;
                else if (!java.util.Arrays.equals(automaticPalette, colors)) automaticPalette = colors;
                automaticVersion = version;
            }
            return automaticPalette;
        }
        int a = HudConfig.worldLyricsCoverPaletteRgb0 & 0xFFFFFF;
        int b = HudConfig.worldLyricsCoverPaletteRgb1 & 0xFFFFFF;
        int c = HudConfig.worldLyricsCoverPaletteRgb2 & 0xFFFFFF;
        int d = HudConfig.worldLyricsCoverPaletteRgb3 & 0xFFFFFF;
        int[] last = manualPalette;
        if (last == null || last[0] != a || last[1] != b || last[2] != c || last[3] != d) {
            manualPalette = new int[] {a, b, c, d};
        }
        return manualPalette;
    }

    /** 更激进的适配（hudDraw）：光影包激活时绕开光影管线，推迟到 HUD 阶段用原版
     *  着色器画在最终画面上 —— 观感与无光影时一致，光影的打光/雾/后处理不再碰歌词。 */
    public boolean hudDraw;
    /** 绘光关键字表（folia wordColors）：格式「词:RRGGBB,词:RRGGBB,…」；空 = 无关键字。 */
    public String keywordColors = "";
    private String parsedSpec;
    private LyricKeywordTable parsedKeywords;

    LyricKeywordTable keywords() {
        if (parsedKeywords == null || parsedSpec != keywordColors) {
            parsedSpec = keywordColors;
            parsedKeywords = LyricKeywordTable.of(keywordColors);
        }
        return parsedKeywords;
    }

    /** 帧头快照（WorldLyricsBridge 调）。 */
    public static WorldLyricsSettings snapshot() {
        return buildFromConfig();
    }

    /** Only inspect the switches during an idle heartbeat. No palette or playback snapshot is needed. */
    static boolean prepareEffects() {
        return HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle && !HudConfig.worldLyricsSonnet
                && (HudConfig.worldLyricsCadenza || HudConfig.worldLyricsHuiguang)
                && HudConfig.worldLyricsGlowEnabled && HudConfig.worldLyricsGlowStrength > .02f
                && HudConfig.worldLyricsGlowTier == TextGlow.GLOW_TIER_ULTRA
                && HudConfig.worldLyricsGlowMode == WorldLyricsState.GLOW_CLASSIC;
    }

    static boolean prepareTrails() {
        return HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                && HudConfig.worldLyricsHuiguang && !HudConfig.worldLyricsSonnet;
    }

    static float prepareSpread() {
        return (float) clamp(HudConfig.worldLyricsGlowSpread, 0.0, 3.0);
    }


    private static WorldLyricsSettings buildFromConfig() {
        WorldLyricsSettings s = new WorldLyricsSettings();
        s.enabled = HudConfig.worldLyricsEnabled;
        s.distance = clamp(HudConfig.worldLyricsDistance, 3.0, 48.0);
        // 随机距离区间在这里一次性归一（上下限写反就交换、非有限值回落到固定距离），
        // 状态机拿到的恒是合法区间；「商籁」PV 走自己的锚点，不读这三个字段。
        s.distanceRandom = HudConfig.worldLyricsRandomDistance;
        double[] range = WorldLyricsState.distanceRange(HudConfig.worldLyricsDistanceMin,
                HudConfig.worldLyricsDistanceMax, s.distance);
        s.distanceMin = range[0];
        s.distanceMax = range[1];
        // 步长百分比：0–100，非法值按 0（不限）处理，保持与加入本项之前一致。
        double step = HudConfig.worldLyricsDistanceStepPercent;
        s.distanceStepPercent = Double.isFinite(step) ? Math.max(0.0, Math.min(100.0, step)) : 0.0;
        s.facePlayer = HudConfig.worldLyricsFacePlayer;
        s.keepAway = HudConfig.worldLyricsKeepAway;
        s.spreadDeg = clamp(HudConfig.worldLyricsSpreadDeg, 0.0, 60.0);
        s.scale = clamp(HudConfig.worldLyricsScale, 0.4, 6.0);
        s.styleModern = HudConfig.worldLyricsModernStyle;
        s.splitLines = HudConfig.worldLyricsSplitLines;
        s.glowEnabled = HudConfig.worldLyricsGlowEnabled;
        s.glowStrength = (float) clamp(HudConfig.worldLyricsGlowStrength, 0.0, 1.0);
        s.glowSpread = (float) clamp(HudConfig.worldLyricsGlowSpread, 0.0, 3.0);
        s.glowTier = HudConfig.worldLyricsGlowTier;
        s.glowMode = clampInt(HudConfig.worldLyricsGlowMode, 0, 1);
        s.glowColorRgb = HudConfig.worldLyricsGlowColorRgb & 0xFFFFFF;
        s.glowColorMode = clampInt(HudConfig.worldLyricsGlowColorMode, 0, 1);
        s.colorRgb = HudConfig.worldLyricsColorRgb & 0xFFFFFF;
        s.colorCustom = HudConfig.worldLyricsColorCustom;
        s.wordPop = HudConfig.worldLyricsWordPop;
        s.textFlash = HudConfig.worldLyricsTextFlash;
        s.cadenza = HudConfig.worldLyricsCadenza;
        s.huiguang = HudConfig.worldLyricsHuiguang;
        s.huiguangTrails = HudConfig.worldLyricsHuiguangTrails;
        s.sonnet = HudConfig.worldLyricsSonnet;
        s.blossom = HudConfig.worldLyricsBlossom && !s.sonnet && !s.huiguang && !s.cadenza;
        s.sonnetDecorations = HudConfig.worldLyricsSonnetDecorations;
        s.sonnetGlyphEffects = HudConfig.worldLyricsSonnetGlyphEffects;
        s.stayOnScreen = HudConfig.worldLyricsStayOnScreen;
        s.screenAnchor = clampInt(HudConfig.worldLyricsScreenAnchor,
                WorldLyricsState.ANCHOR_CENTER, WorldLyricsState.ANCHOR_MAX);
        s.keepDistance = HudConfig.worldLyricsKeepDistance;
        s.aboveGround = HudConfig.worldLyricsAboveGround;
        s.translation = HudConfig.worldLyricsTranslation;
        s.translationEffects = HudConfig.worldLyricsTransEffects;
        s.coverColorMode = HudConfig.worldLyricsCoverColorMode;
        s.palette = capturePalette(s.coverColorMode);
        s.coverColorGradient = HudConfig.worldLyricsCoverGradient;
        s.hudDraw = HudConfig.worldLyricsHudDraw;
        s.keywordColors = HudConfig.worldLyricsKeywordColors != null
                ? HudConfig.worldLyricsKeywordColors : "";
        if (!s.glowEnabled) s.glowStrength = 0f;
        return s;
    }

    /** 纯默认值（测试 / HudConfig 不可用兜底）。 */
    public static WorldLyricsSettings defaults() {
        return new WorldLyricsSettings();
    }

    private WorldLyricsSettings() {
    }

    private static double clamp(double v, double min, double max) {
        return v < min ? min : (v > max ? max : v);
    }

    private static int clampInt(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }
}
