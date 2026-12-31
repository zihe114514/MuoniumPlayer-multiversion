package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.screens.ncm.LyricLine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Pattern;

/**
 * 3D 世界歌词语义层 —— 行切换/暂停/seek 的状态机与逐字布局的纯函数核心。
 *
 * <p>职责划分：</p>
 * <ul>
 *   <li>{@link #updateClock} —— 推进播放时钟；</li>
 *   <li>{@link #update} —— 判断换轨、暂停和恢复，由 {@link #switchLine} 接续歌词；</li>
 *   <li>{@link #spawn} —— 新句在视线前方的落位与逐字出现时刻
 *       （{@link #charTimesOf}）；</li>
 *   <li>{@link #splitWords}/{@link #wrap} —— 拆词与按像素宽度换行；</li>
 *   <li>{@link #resolve} —— 朝向、避让与尺寸的帧布局；</li>
 *   <li>{@link #buildGlyphsInternal} —— 逐字出现和各动效的字形布局；</li>
 *   <li>{@link #seededJitter} —— 入场动画的确定性抖动（渲染层消费）；</li>
 *   <li>{@link #resumeFadeOf}/{@link #fadeAlphaOf} —— 恢复播放淡入与淡出系数。</li>
 * </ul>
 *
 * <p>时钟口径：统一取 {@code CloudMusic.getSnapshot()}（含歌词偏移的唯一时钟）；
 * 字形观感由 {@code LyricGlyphAtlas} 图集烘焙承担，发光由 TextGlow 烘焙。</p>
 */
public final class WorldLyricsState {


    // ==================== 布局与动效常量 ====================

    /** 歌词文字颜色（默认纯白；取色器可自定义）。 */
    public static final int TEXT_RGB = 0xFFFFFF;
    /** 平滑字体的字号（和 MC 字体大写字高差不多）。 */
    public static final float LYRIC_SIZE = 10f;
    /** 多行换行的行高。 */
    public static final float LINE_H = 11f;
    /** 换行最大像素宽（wrap(text, 200) 口径）。 */
    public static final float WRAP_WIDTH = 200f;
    /** 逐字出现的总时长上限：min(字符数×55ms, 行时长×0.6)，下限 250ms。 */
    private static final long REVEAL_PER_CHAR_MS = 55L;
    private static final long REVEAL_MIN_MS = 250L;
    private static final double REVEAL_LINE_RATIO = 0.6;
    /** 单个字的淡入时长（/180f）。 */
    private static final float CHAR_FADE_MS = 180f;
    /** 逐字出现时的上浮距离（(1-a)*5f）。 */
    private static final float CHAR_LIFT_PX = 5f;
    /** 淡出时长与上浮速度（0.4s、lift=t*0.4）。 */
    public static final float FADE_SECONDS = 0.4f;
    public static final float FADE_LIFT = 0.4f;
    /** 恢复播放淡入（0.3s）。 */
    public static final double RESUME_FADE_SECONDS = 0.3;
    /** 暂停多久内算「暂停」而不是「停了」（3 秒）。 */
    private static final double SILENCE_QUIT_SECONDS = 3.0;
    /** keep away 的最小距离（distance*0.6）。 */
    public static final double KEEP_AWAY_MIN_RATIO = 0.6;
    /** spawn 的 pitch 下沉（pitch-3f-random*10f，夹 -60..30）。 */
    private static final float SPAWN_PITCH_DROP = 3f;
    private static final float SPAWN_PITCH_RANDOM = 10f;
    /** 世界缩放公式（0.03*scale*(distance/6.5)）。 */
    public static final float PX_TO_WORLD = 0.03f;
    public static final float DISTANCE_NORM = 6.5f;

    // ==================== 帧间状态 ====================

    /** 正在播放的一句。单数 —— 一句一句出。 */
    private SpawnedLine active;
    /** 淡出中的句子。 */
    private final List<SpawnedLine> fading = new ArrayList<>();
    /** 当前歌曲 key（netease:{id}），换歌检测。 */
    private String currentKey;
    private long lastSeenNanos;
    /** 换行检测：上一句的行下标。 */
    private int lastIndex = -1;
    /** Timeline the last {@code update} indexed (render thread); only read for cache prewarming. */
    private List<LyricLine> lastTimelineLines;
    private long upcomingEndMs;
    private int upcomingIndex;
    private PreparedLine prepared;
    private long warmupFrameMs;

    long upcomingEndMs() { return upcomingEndMs; }

    /** 已有余光句时，花信优先让入场帧完成。短句、间奏和跳播后剩余时间不足时立即准备。 */
    boolean deferNextWarmup(long positionMs, long nextStartMs, boolean blossom) {
        if (active == null || fading.isEmpty() || nextStartMs - positionMs < (blossom ? 600 : 1000)) return false;
        long age = positionMs - active.startMs;
        return age >= 0 && age < (blossom ? 160 : 120);
    }

    /** 仅用于已就绪的后台 GL。至少给下句每个字留一帧和三帧交接余量，慢帧或短句立即准备。 */
    boolean deferHuiguangWarmup(long positionMs, LyricLine next, WorldLyricsSettings settings) {
        if (active == null || fading.isEmpty() || prepared != null || warmupFrameMs == 0) return false;
        long age = positionMs - active.startMs;
        long lead = next.timestamp - positionMs;
        if (age < 0 || age >= 120 || lead < 700 || lead >= 1000) return false;
        String secondary = settings.translation == TRANSLATION_OFF ? null : secondaryText(next);
        long letters = next.lyric.length() + (secondary == null ? 0L : secondary.length());
        return letters + 3 <= lead / warmupFrameMs;
    }

    /** Late-start allowance for the single-field GL path only. Never delay an existing job. */
    boolean deferSharedGlowWarmup(long positionMs, LyricLine next, WorldLyricsSettings settings) {
        if (!settings.glowBasis() || active == null || fading.isEmpty() || prepared != null || warmupFrameMs == 0)
            return false;
        long age = positionMs - active.startMs, lead = next.timestamp - positionMs;
        if (age < 0 || age >= 120 || lead < 420 || lead >= 1000) return false;
        // Above the shared range, flying glyphs need extra fields. The original schedule handles them.
        if (settings.glowStrength > (settings.huiguang ? .4f : .5f)) return false;
        String translation = settings.translation == TRANSLATION_OFF ? null : secondaryText(next);
        long letters = next.lyric.length() + (translation == null ? 0L : translation.length());
        // Up to two ready white cells per frame in Huiguang. Keep the stricter one-per-frame
        // estimate for Cadenza. Include measurement, worker handoff and a slow-frame reserve.
        long needed = (settings.huiguang ? (letters + 1) / 2 : letters) + 6;
        return needed <= lead / warmupFrameMs;
    }

    /** Only offer the actual active timeline entry during its first second. */
    LyricLine justStarted(long positionMs) {
        if (active == null || lastIndex < 0 || lastIndex != lastSpawnedIdx || lastTimelineLines == null
                || lastIndex >= lastTimelineLines.size()) return null;
        long elapsed = positionMs - active.startMs;
        return elapsed >= 0 && elapsed < 1000 ? lastTimelineLines.get(lastIndex) : null;
    }

    long activeEndMs() { return nextLineStartMs(lastTimelineLines, lastIndex); }

    /**
     * Next sung line after the current timeline index, or null. Render thread only;
     * a hint for idle-frame cache prewarming, never used for layout or timing decisions.
     */
    LyricLine upcomingLyric() {
        List<LyricLine> lines = lastTimelineLines;
        if (lines == null) return null;
        int end = Math.min(lines.size(), Math.max(0, lastIndex + 1) + 3);
        for (int i = Math.max(0, lastIndex + 1); i < end; i++) {
            LyricLine line = lines.get(i);
            if (line != null && !line.isBreakLine && line.lyric != null && !line.lyric.isEmpty()) {
                upcomingIndex = i;
                upcomingEndMs = nextLineStartMs(lines, i);
                return line;
            }
        }
        return null;
    }

    /** 只持有下一句的文字部分。换句时才消耗随机数，采集相机、落点和两块公告牌的投影。 */
    private static final class PreparedLine {
        final LyricLine source;
        final long revision, end;
        final int translation;
        final boolean effects;
        final String text, secondary;
        final LyricLine.Word[] words;
        final SpawnedLine line;
        int measured;

        PreparedLine(LyricLine source, int index, long end, Params params, String secondary) {
            this.source = source;
            this.end = end;
            revision = CloudMusic.lyricsRevision;
            translation = params.translationMode();
            effects = params.translationEffects();
            text = source.lyric;
            this.secondary = secondary;
            words = source.words.toArray(LyricLine.Word[]::new);
            line = prepareText(source, index, end, params, secondary);
        }

        boolean matches(LyricLine next, int index, long nextEnd, Params params) {
            return next == source && index == line.lineIndex && revision == CloudMusic.lyricsRevision
                    && line.startMs == next.timestamp && nextEnd == end && text == next.lyric
                    && translation == params.translationMode() && effects == params.translationEffects()
                    && words.length == next.words.size();
        }

        boolean stillCurrent() {
            // 译文/罗马音选项可在两帧之间修改，逐字词对象的时间字段只读。
            return (translation == TRANSLATION_OFF || java.util.Objects.equals(secondary, secondaryText(source)))
                    && (words.length == 0 || Arrays.equals(words, source.words.toArray(LyricLine.Word[]::new)));
        }
    }

    void discardPreparedLine() {
        prepared = null;
    }

    // 先等下一句排版完成。只在交接前、且当前余光句届时仍占槽时，借用末尾的空槽。
    void prepareBlossomCanvas(WorldLyricsRenderer.BlossomWarmup host, Frame frame, long leadMs, long now) {
        if (prepared == null || leadMs < 120 || leadMs > 650) return;
        TextMetrics metrics = prepared.line.textMetrics;
        if (metrics == null || metrics.geometry == null || metrics.geometry.flower == null) return;
        LyricGlyphs glyphs = metrics.geometry.flower;
        if (glyphs.canvasPrepared || glyphs.blossomSize == null) return;
        int slot = frame == null ? 0 : frame.rows.size();
        if (slot >= 4) return;
        for (int i = 0; i < slot; i++) {
            Row row = frame.rows.get(i);
            if (row.alpha <= .01f || (!row.active && fadeAlphaOf(row.floating, now + leadMs * 1_000_000L) <= .01f))
                return;
        }
        glyphs.canvasPrepared = true;
        host.prepareBlossomCanvas(glyphs.blossomSize.width(), glyphs.blossomSize.height(), slot);
    }

    /** 每帧只推进一个阶段。预排的度量仍受正式绘制的宿主和字体代际校验。 */
    void prepareUpcoming(LyricLine next, WorldLyricsSettings settings, WorldLyricsRenderer.Host host, int[] palette) {
        if (next == null || next.lyric == null || next.lyric.length() > 512 || next.words.size() > 512) {
            prepared = null;
            return;
        }
        PreparedLine plan = prepared;
        if (plan == null || !plan.matches(next, upcomingIndex, upcomingEndMs, settings)) {
            String secondary = settings.translation == TRANSLATION_OFF ? null : secondaryText(next);
            prepared = secondary != null && secondary.length() + next.lyric.length() > 512 ? null
                    : new PreparedLine(next, upcomingIndex, upcomingEndMs, settings, secondary);
            return;
        }
        SpawnedLine line = plan.line;
        int generation = LyricGlyphAtlas.fontGeneration();
        if (line.textMetricsOwner != host || line.textMetricsGeneration != generation) {
            if (!LyricGlyphAtlas.isFunctional()) return;
            cachedTextMetrics(line, WorldLyricsRenderer.smoothMetrics(host), host, generation);
            plan.measured = 0;
        }
        int main = plan.text.length();
        int length = main + (plan.secondary == null ? 0 : plan.secondary.length());
        TextMetrics metrics = line.textMetrics;
        if (plan.measured < length) {
            int limit = Math.min(length, plan.measured + 4);
            while (plan.measured < limit) {
                int i = plan.measured++;
                metrics.charWidth(i < main ? plan.text.charAt(i) : plan.secondary.charAt(i - main));
            }
            return;
        }
        if (metrics.geometry == null) {
            metrics.geometry(line);
            line.widestMainLine();
        } else if (settings.huiguang) {
            if (line.huiguangLayoutCache == null) {
                prepareHuiguangLayout(line, metrics, metrics.geometry.seed, metrics.geometry.totalWidth);
            }
        } else if (settings.cadenza) {
            prepareCadenza(line, metrics, metrics.geometry.totalWidth);
        } else if (settings.blossom) {
            blossomLayout(line, metrics, palette);
        }
    }
    /** 当前 active 句对应的行下标：同句恢复判定用（去抖窗口内换行才重 spawn）。 */
    private int lastSpawnedIdx = -1;
    /**
     * 上一句抽到的距离（格）：「随机距离 / 单次最大步长」的参照点。
     * {@code NaN} = 没有参照（还没生成过、刚换歌、随机档关着）。
     */
    private double lastSpawnDistance = Double.NaN;
    /** 暂停检测。 */
    private boolean wasPaused;
    /**
     * 上一帧的播放位置（毫秒）：同句内 seek 检测用。暂停帧也照记 —— 暂停期间
     * 位置不变，恢复后第一帧的「位置差」不会误报；恢复本身走 wasPaused 链路，
     * 与这里的重同步互不干扰。
     */
    private long lastFramePosMs = Long.MIN_VALUE;
    /** 同句内 seek 的判定阈值（毫秒）：逐帧正常推进远小于它，拖进度条必然超过。 */
    static final long SEEK_RESYNC_THRESHOLD_MS = 300L;
    /** 上一帧墙钟（纳秒）：把「位置跳幅」与「帧间隔」分开判，掉帧不误报 seek。 */
    private long lastFrameNanos;
    /**
     * 淡出去抖：最近一次看到「在播」的时间。歌曲自然结束时引擎的
     * {@code isFinished()} 在解码收尾边界可能抖动几帧（true/false 交替），
     * 没有去抖的话同一句会走「retire→同句重 spawn→再 retire」的循环 ——
     * 表现就是歌词结束时闪烁一下才消失。
     */
    private static final long PAUSE_DEBOUNCE_NANOS = 150_000_000L; // 150ms
    private long lastPlayingNanos;
    /**
     * 单句停留上限（毫秒）：当前行的播放区间超过它就正常退场。时间轴里一行
     * 挂十几秒本来正常（前奏/间奏后的长句），但末句挂到曲尾、或平台恒在的
     * 占位行漏过文本过滤时，同一句会永远占据画面 —— 超时即按换句路径淡出。
     */
    static final long ACTIVE_MAX_STAY_MS = 12_000L;
    private final Random random = new Random();

    // ==================== 数据模型 ====================

    /**
     * 一句漂浮的歌词。文本和时间轴在生成时确定，锚点会随距离保持、回屏和避让更新。
     */
    public static final class SpawnedLine {
        public final List<String> lines;      // wrap 拆行后的文本
        /** 翻译/罗马音的 wrap 拆行（与 2D 界面同一数据口 getSecondaryLyrics；
         *  null = 无翻译或开关关）。独立于 lines：不进 charTimes/爆闪规划/关键词
         *  匹配，心象模式的分块也不读它。 */
        public final List<String> translationLines;
        /** 翻译副行的逐字时刻（相对句首 ms，与 charTimes 同口径）：表意主行按
         *  进度比例插值铺满演唱区间；拉丁主行为均匀轴（主行半程展示完）。
         *  null = 无逐字副行（整行淡入档）。 */
        public final long[] translationCharTimes;
        /** 副行走逐字点亮分支的定格（显示翻译 = 逐字点亮档 && 轴非空）。
         *  buildGlyphs 只读它 —— 修掉「FADE 档因轴恒非空而从未生效」的旧问题。 */
        public final boolean transKaraokeMode;
        /** 绘光副行特效（点亮闪点 + 微飞径迹）：仅逐字点亮档有意义，spawn 时
         *  按开关定格 —— buildGlyphs/渲染层只读这个标志，不再各自查设置。 */
        public final boolean transEffects;
        public final long startMs;
        public final long revealMs;           // 逐字出现的总时长
        /** 时间线里的行下标：去抖恢复（takeFadingIfSameLine）按它认回同一句。 */
        final int lineIndex;
        public double x, y, z;
        public double spawnYawDeg, spawnPitchDeg;
        /**
         * 这一句自己的目标距离（格）：随机距离开启时是生成那一刻抽到的值，
         * 距离保持/回中/避让都收敛到它。{@code NaN} = 未记录（固定距离、以及测试里
         * 直接构造的句），消费方回落到 {@code Params.distance()}。
         */
        public double spawnDistance = Double.NaN;
        /** 回屏保持弹簧的角速度（度/秒）。 */
        public double vYaw, vPitch;
        /** 每个非空白字符出现的时间（相对这句开始，毫秒）——word pop 用。 */
        public final long[] charTimes;

        SpawnedLine(List<String> lines, List<String> translationLines, long[] translationCharTimes,
                 boolean transEffects,
                 long startMs, long revealMs,
                 int lineIndex,
                 double x, double y, double z, double spawnYawDeg, double spawnPitchDeg,
                 long[] charTimes) {
            this.lines = lines;
            this.translationLines = translationLines;
            this.translationCharTimes = translationCharTimes;
            this.transKaraokeMode = translationCharTimes != null && translationCharTimes.length > 0;
            this.transEffects = transEffects;
            this.startMs = startMs;
            this.revealMs = revealMs;
            this.lineIndex = lineIndex;
            this.x = x;
            this.y = y;
            this.z = z;
            this.spawnYawDeg = spawnYawDeg;
            this.spawnPitchDeg = spawnPitchDeg;
            this.charTimes = charTimes;
        }

        /** 测试等直接构造入口：不带时间线行下标（去抖恢复按 -1 视作不可认回），无翻译行。 */
        public SpawnedLine(List<String> lines, long startMs, long revealMs,
                        double x, double y, double z, double spawnYawDeg, double spawnPitchDeg,
                        long[] charTimes) {
            this(lines, null, null, false, startMs, revealMs, -1, x, y, z, spawnYawDeg, spawnPitchDeg, charTimes);
        }

        // 可见字形与位置会变，只有完全相同的文字前缀能跨帧复用。
        String backdropText = "";
        private TextMetrics textMetrics;
        private Object textMetricsOwner;
        private long textMetricsGeneration = Long.MIN_VALUE;
        private int screenWidthGeneration;
        private float screenWidth = -1f;

        /** 回屏弹簧只需要最宽主行。字距固定后只重算投影，字体尚未就绪时不缓存估宽。 */
        float widestMainLine() {
            int generation = LyricGlyphAtlas.fontGeneration();
            if (screenWidth >= 0 && screenWidthGeneration == generation) return screenWidth;
            float widest = 0f;
            boolean measured = true;
            for (String line : lines) {
                float width = 0f;
                for (int i = 0; i < line.length(); i++) {
                    char ch = line.charAt(i);
                    float advance = LyricGlyphAtlas.designAdvance(ch);
                    if (advance < 0f) measured = false;
                    width += advance > 0f ? advance : pixelWidthOfFallback(ch);
                }
                widest = Math.max(widest, width);
            }
            if (measured) {
                screenWidth = widest;
                screenWidthGeneration = generation;
            }
            return widest;
        }

        // 心象的分块与词云落点归本句持有，字体度量变化后重新生成。
        List<CadenzaMotion.Token> cadenzaTokens;
        CadenzaMotion.Stage cadenzaStage;
        int cadenzaHero;
        /** 布局所依据的整句渲染宽（量宽变化时布局失效重建）。 */
        float cadenzaLayoutWidth = -1f;

        // ---- 商籁文字 PV 布局缓存（只含文字，不含背景/镜头资源）----
        SonnetMotion.Layout sonnetLayout;
        float sonnetLayoutWidth = -1f;

        // ---- 绘光动效的换句交接（见 HuiguangMotion）----
        /** 入场飞行的来源句：换句瞬间的上一句（null = 无上一句，落位入场）。 */
        SpawnedLine huiguangPrev;
        /** 交接瞬间来源句的公告牌几何（世界坐标 + 朝向 + 缩放快照）。 */
        BillboardSnapshot huiguangPrevGeo;
        /** 交接瞬间本句的公告牌几何（起飞点投影的参照平面）。 */
        BillboardSnapshot huiguangOwnGeo;
        /** 入场逐字飞行定义（按非空白字符序缓存；行的纯函数，首帧构建）。 */
        HuiguangMotion.Flight[] huiguangEntry;
        /** 入场飞行定义所依据的整句渲染宽（量宽漂移 >1px 时缓存失效重建，对齐 cadenza）。 */
        float huiguangEntryLayoutWidth = -1f;
        /** 排版与词级字号倍率缓存（与 entry 同一失效守卫；每帧重算是 D11 的量宽 O(n) 热点）。 */
        float[] huiguangLayoutCache;
        float[] huiguangLayoutScalesCache;
        /** 换句交接的来源句使用 1.2 秒余光曲线。标记由换句状态决定，
         *  与是否绘制拖尾无关。未标记的句子按常规时长淡出。 */
        boolean huiguangLinger;
        /** 绘光十字爆闪触发表 {charIdx, timeMs, sizeMul, dy}（spawn 时按种子定格；
         *  null = 本句不爆闪）。 */
        float[] huiguangBursts;
        /** 关键字匹配缓存（渲染层写读；spec 串引用变化时失效）。 */
        String cachedKeywordSpecRef;
        int[] cachedKeywordResult;

        long fadeStartNanos;
        long resumedAtNanos;
    }

    /** 相机输入。宿主每帧提供，避免 common 直接碰 MC 类。 */
    public interface CameraView {
        double eyeX();
        double eyeY();
        double eyeZ();
        double lookX();
        double lookY();
        double lookZ();
        /** 视线 yaw（度，MC 口径：-180..180，0 朝 +Z）。 */
        double yawDeg();
        /** 视线 pitch（度，MC 口径：-90..90）。 */
        double pitchDeg();

        /** 视场角（度，整画面垂直 FOV；Stay on screen 算视野边界用）。默认 70。 */
        default double fovDeg() { return 70.0; }

        /** 窗口/帧缓冲宽度像素（算水平视野的宽高比用）。默认 0 = 未知（按 16:9 兜底）。 */
        default int windowWidth() { return 0; }

        /** 窗口/帧缓冲高度像素。默认 0 = 未知。 */
        default int windowHeight() { return 0; }
    }

    /** 渲染参数快照（设置门面）。 */
    public interface Params {
        double distance();
        boolean splitLines();
        double spreadDeg();
        double scale();
        boolean facePlayer();
        boolean keepAway();
        boolean wordPop();
        /** 心象动效模式（词云布局 + 弹簧镜头 + 块出入场）。 */
        default boolean cadenza() { return false; }
        /** 绘光动效模式（换句飞行重排 + 径迹拖尾 + 卡拉OK点亮）。 */
        default boolean huiguang() { return false; }
        /** 商籁文字 PV：主词构图、词块飞入、字面残影/拖尾与星芒。 */
        default boolean sonnet() { return false; }

        /** 回屏保持（stayOnScreen）：转开视角时歌词滑回视野边缘。 */
        default boolean stayOnScreen() { return false; }

        /**
         * 出现位置预设：{@link #ANCHOR_CENTER}（默认，视线正前方）、四个角或
         * {@link #ANCHOR_RANDOM}（每句在安全区里随机取点）。
         * 只决定每句<b>生成时</b>落在画面哪儿（角档贴角、随机档随机、中心档扇形散开）。
         * 生成后锚点仍钉在世界里，「回屏保持」等机制的语义不受影响。
         */
        default int screenAnchor() { return ANCHOR_CENTER; }

        /**
         * 距离保持：移动时歌词锚点随玩家整体平移（含上下），径向距离始终收敛到
         * 设定值 —— 走路/跳跃/飞行时歌词与玩家的距离恒定，不会因走近而糊脸。
         * 开启时 {@link #keepAway()} 与回屏弹簧的「距离回中」都不再参与
         * （距离已由本机制管理）。
         */
        default boolean keepDistance() { return true; }

        /**
         * 随机距离：开启后每句生成时在 {@link #distanceMin()} 与 {@link #distanceMax()}
         * 之间均匀抽一个距离，并记在这一句上；之后「距离保持」「回屏回中」「自动避让」
         * 都收敛到<b>这一句自己的</b>距离，而不是全局设定值。
         * 默认关（旧实现与测试里的匿名 Params 不必改）；关闭时一切与原先逐位相同。
         */
        default boolean distanceRandom() { return false; }

        /** 随机距离区间的下限（格）。默认等于 {@link #distance()}，即没有随机。 */
        default double distanceMin() { return distance(); }

        /** 随机距离区间的上限（格）。默认等于 {@link #distance()}，即没有随机。 */
        default double distanceMax() { return distance(); }

        /**
         * 相邻两句距离的单次最大变化量，按<b>上一句距离的百分比</b>给（0 = 不限）。
         *
         * <p>为什么是百分比而不是固定格数：区间跨度 3–48 格是 16 倍，固定「5 格」在近处
         * 等于没约束（167%）、在远处又过紧（10%）。按百分比给，「变化幅度的观感」在所有
         * 距离上是一致的，玩家一档调到底就满意。</p>
         *
         * <p>默认 0 = 不限，即每句在区间内独立均匀抽样 —— 与加入本项之前逐位相同。</p>
         */
        default double distanceStepPercent() { return 0.0; }

        /** Above ground：歌词中心不低于眼睛下方 0.5 格（不沉进地面）。 */
        default boolean aboveGround() { return false; }

        /**
         * 更激进的适配：光影包激活时歌词推迟到 HUD 阶段（光影后处理链之后）用原版
         * 着色器直画 —— 光影的打光/雾/色调映射/后处理完全碰不到歌词。只在树侧的
         * 绘制编排里读，状态机不感知。
         */
        default boolean hudDraw() { return false; }

        /**
         * 翻译副行显示档：{@link #TRANSLATION_OFF}（关）/ {@link #TRANSLATION_FADE}
         * （整行随主句淡入）/ {@link #TRANSLATION_KARAOKE}（逐字点亮 + 唱到弹出）。
         */
        default int translationMode() { return TRANSLATION_FADE; }

        /**
         * 翻译副行的绘光特效（点亮闪点 + 微飞径迹）：仅逐字点亮档有意义。
         * 径迹开销最高（每字一条贝塞尔折线逐帧重采），独立成开关。
         */
        default boolean translationEffects() { return false; }

        /**
         * 发光形态：{@link #GLOW_CLASSIC}（逐字晕格 / 经典行级高斯）或
         * {@link #GLOW_BLOOM}（行级多级金字塔 + 指数色调映射）。
         *
         * <p>两套是并列可选的观感，不是新旧替换 —— 玩家在设置里二选一：经典保留
         * 现有的「晕/墨分离」贴边亮环，辉光换成整行一团大范围柔光、字芯白热。
         * 辉光形态下逐字晕格与默认字色的行级高斯都不再参与，两套不会叠加。</p>
         */
        default int glowMode() { return GLOW_CLASSIC; }
    }

    /** 发光形态：经典（逐字晕格 + 行级高斯）。 */
    public static final int GLOW_CLASSIC = 0;
    /** 发光形态：辉光（行级多级金字塔 + 指数色调映射，字芯白热）。 */
    public static final int GLOW_BLOOM = 1;

    // ==================== 出现位置预设（screenAnchor） ====================
    // 默认的歌词出现在视线正前方（屏幕中心）；四个角档把锚点偏到该角内侧，
    // 让每一句都贴着一角出现；随机档每句换个位置。
    //
    // 角档/随机档的落点不再用「视野半角 − 字面半角 − 边距」这种角度相减，而是走
    // 「NDC 屏幕空间」：偏角先投影成 NDC（±1 = 画面边缘），在屏幕里扣掉字面半宽/
    // 半高与安全边距，再反投影回角度。原因与 slack 的含义见 anchorOffsetDeg 的注释。

    /** 出现位置：屏幕中心（默认，视线正前方）。 */
    public static final int ANCHOR_CENTER = 0;
    /** 出现位置：左上角。 */
    public static final int ANCHOR_TOP_LEFT = 1;
    /** 出现位置：右上角。 */
    public static final int ANCHOR_TOP_RIGHT = 2;
    /** 出现位置：左下角。 */
    public static final int ANCHOR_BOTTOM_LEFT = 3;
    /** 出现位置：右下角。 */
    public static final int ANCHOR_BOTTOM_RIGHT = 4;
    /** 出现位置：随机（每句在 NDC 安全区里随机取点，避开正中一小块）。 */
    public static final int ANCHOR_RANDOM = 5;

    /**
     * 角档离画面边缘留的内缩角（度）：字面贴着角但不压线。
     * 3D 出现位置已改走 NDC 安全边距（{@link #ANCHOR_NDC_MARGIN}），这个角度口径
     * 仍供商籁文字 PV 的角档构图使用（{@link #anchorRoomDeg}）。
     */
    public static final double ANCHOR_EDGE_INSET_DEG = 4.0;

    /** NDC 安全边距：字面（含动效余量）离画面边缘至少留这么多；±1 = 画面边缘。 */
    public static final double ANCHOR_NDC_MARGIN = 0.06;

    /** 随机档避开的正中死区半宽（NDC）：随机点离中心太近就重采一次。 */
    static final double ANCHOR_RANDOM_KEEPOUT_NDC = 0.18;

    /** 随机档躲正中死区的重采样上限：超了就接受当前点，别在窄安全区里空转。 */
    static final int ANCHOR_RANDOM_RETRIES = 4;

    /** 翻译副行与主块之间的空隙（行数）：与绘制层 buildGlyphs 的 0.35 行对齐。 */
    static final float TRANSLATION_GAP_LINES = 0.35f;

    /** 角档向内抖动上限（NDC 比例）：同句多行不叠成一坨字，又不会抖到角外。 */
    static final double ANCHOR_NDC_JITTER = 0.10;

    /**
     * 角档的舒适度：只走到安全区的这个比例。
     *
     * <p>安全区上限是「字面外沿离画面边 6%」，真摆到那儿整句怼着边，长时间看很累。
     * 0.72 大约等于把字面外沿再往画面里收 12~14% 屏宽，角的感觉还在，边上那股
     * 压迫感没了。用户反馈「太靠近边缘、不舒服」就是这个系数在调。</p>
     */
    static final double ANCHOR_CORNER_COMFORT = 0.72;

    /** 随机档的舒适度：比角档松一点，保留「偶尔靠边」的随机感，但不至于怼边。 */
    static final double ANCHOR_RANDOM_COMFORT = 0.86;

    /** 动效飞字的余量（slack）：按放大后的字面算 NDC 半宽，飞出去也不被边缘裁掉。 */
    static final double ANCHOR_SLACK_BASE = 1.12;
    /** 心象模式：词块位移 + 呼吸/摇摆幅度最大，余量最大。 */
    static final double ANCHOR_SLACK_CADENZA = 1.45;
    /** 绘光模式：逐字飞行 + 径迹拖尾。 */
    static final double ANCHOR_SLACK_HUIGUANG = 1.25;
    /** 商籁模式：入场拖尾 + 残影 + 字面装饰。 */
    static final double ANCHOR_SLACK_SONNET = 1.20;

    /** 出现位置上限（clamp 用；七树共用同一份设置）。 */
    public static final int ANCHOR_MAX = ANCHOR_RANDOM;

    /**
     * 角档允许的偏角：返回 {@code {yaw, pitch}}（度，MC 口径：pitch 正 = 向下）。
     * {@code yawRoom}/{@code pitchRoom} 是「字面中心还能离视线多远」（已扣掉字宽/
     * 字高与边距）。中心档恒 {@code {0,0}}，未知档也按中心处理。
     *
     * <p>3D 出现位置已改走 NDC 安全区（{@link #anchorOffsetDeg}），这里是角度口径的
     * 老算法，现由商籁文字 PV 的角档构图使用。新代码请用 {@link #anchorOffsetDeg}。</p>
     */
    static double[] anchorBiasDeg(int anchor, double yawRoom, double pitchRoom) {
        double yaw = Math.max(0.0, yawRoom);
        double pitch = Math.max(0.0, pitchRoom);
        switch (anchor) {
            case ANCHOR_TOP_LEFT: return new double[] {-yaw, -pitch};
            case ANCHOR_TOP_RIGHT: return new double[] {yaw, -pitch};
            case ANCHOR_BOTTOM_LEFT: return new double[] {-yaw, pitch};
            case ANCHOR_BOTTOM_RIGHT: return new double[] {yaw, pitch};
            default: return new double[] {0.0, 0.0};
        }
    }

    /**
     * 角档可用的偏角余量：视野半角 − 字面半角 − 边距，负数按 0 算。
     * 角度口径的老算法（商籁文字 PV 的角档构图在用）；3D 出现位置走 NDC 安全区。
     */
    static double anchorRoomDeg(double halfViewDeg, double textHalfDeg) {
        return Math.max(0.0, halfViewDeg - textHalfDeg - ANCHOR_EDGE_INSET_DEG);
    }

    /** 是否选了角档（中心档/随机档/未知档 = false）。 */
    static boolean isCornerAnchor(int anchor) {
        return anchor >= ANCHOR_TOP_LEFT && anchor <= ANCHOR_BOTTOM_RIGHT;
    }

    /** 是否选了随机档。 */
    static boolean isRandomAnchor(int anchor) {
        return anchor == ANCHOR_RANDOM;
    }

    /**
     * 相机 FOV 的合理区间兜底：NaN / 0 / 极端值一律按 70°。
     *
     * <p>宿主的 {@code fovDeg()} 可能来自设置、也可能来自实际投影矩阵反解
     * （26.3 的 {@code WorldLyricsHudDraw.effectiveVerticalFovDeg}）。任一环节给出
     * 坏值时视野边界会算成 0 或无穷 —— 角档直接落到画面外、回屏弹簧也会锁死在边上。</p>
     */
    static double saneFovDeg(WorldLyricsState.CameraView camera) {
        double fov = camera.fovDeg();
        if (!(fov > 10.0) || fov > 175.0) return 70.0;
        return fov;
    }

    // ==================== NDC 屏幕空间投影（出现位置的夹取口径） ====================
    // NDC：归一化设备坐标，±1 恰好是画面左右/上下边缘，和窗口像素、FOV 无关。
    // 偏角与 NDC 的关系是 tan 投影（本函数组就是它的正/反变换），不是线性相减 ——
    // 这正是老实现「角度相减」会越界的原因：同样 1° 在画面中心与边缘对应的像素
    // 距离差一个 tan 倍率，越靠边缘差得越多，宽 FOV/宽屏下误差能把整句推到画面外。

    /** tan(半视角) 的兜底：退化视野（极窄/极扁窗口）时不让除法炸成 Infinity。 */
    private static double tanHalf(double halfDeg) {
        double t = Math.tan(Math.toRadians(Math.max(0.0, Math.min(89.9, Math.abs(halfDeg)))));
        return t < 1e-4 ? 1e-4 : t;
    }

    /** 水平偏角（度）→ NDC 横坐标（±1 = 画面左右边缘）。 */
    static double toNdcX(double yawOffsetDeg, double hHalfDeg) {
        return Math.tan(Math.toRadians(yawOffsetDeg)) / tanHalf(hHalfDeg);
    }

    /** 垂直偏角（度，pitch 正 = 向下）→ NDC 纵坐标（+1 = 画面上边）。 */
    static double toNdcY(double pitchOffsetDeg, double vHalfDeg) {
        return -Math.tan(Math.toRadians(pitchOffsetDeg)) / tanHalf(vHalfDeg);
    }

    /** NDC 横坐标 → 水平偏角（度）；{@link #toNdcX} 的反投影。 */
    static double fromNdcYaw(double nx, double hHalfDeg) {
        return Math.toDegrees(Math.atan(nx * tanHalf(hHalfDeg)));
    }

    /** NDC 纵坐标 → 垂直偏角（度，pitch 正 = 向下）；{@link #toNdcY} 的反投影。 */
    static double fromNdcPitch(double ny, double vHalfDeg) {
        return -Math.toDegrees(Math.atan(ny * tanHalf(vHalfDeg)));
    }

    /** 字面半角（度，恒 ≥ 0）→ NDC 半宽/半高的绝对值（tan 投影，无符号）。 */
    private static double ndcHalfExtent(double halfDeg, double halfViewDeg) {
        return Math.tan(Math.toRadians(Math.max(0.0, Math.min(89.0, halfDeg))))
                / tanHalf(halfViewDeg);
    }

    /** 一行文字的设计宽度（designAdvance 不可用时按 9px/字兜底）。 */
    static float advanceOf(String text) {
        float w = 0f;
        if (text == null) return w;
        for (int i = 0; i < text.length(); i++) {
            float adv = LyricGlyphAtlas.designAdvance(text.charAt(i));
            w += adv > 0 ? adv : 9f;
        }
        return w;
    }

    /**
     * 一句歌词的字面范围（度）：{@code {半宽, 向上半高, 向下半高}}。
     *
     * <p>为什么上下不对称：主块以锚点为中心，翻译副行排在主块下方
     * （{@link #TRANSLATION_GAP_LINES} 行空隙 + 每行一整行高），只往下长。
     * 老实现只按主块的半高算落点，底角时副行就压出画面下沿；副行还可能比主行
     * 更宽（短句 + 长翻译），横向也得按两边的最大宽度算，否则左右角会裁掉它。</p>
     */
    static double[] blockExtentDeg(List<String> lines, List<String> translationLines,
                                   float sPx, double distance) {
        float maxW = 0f;
        int mainCount = lines == null ? 0 : lines.size();
        if (lines != null) {
            for (String s : lines) maxW = Math.max(maxW, advanceOf(s));
        }
        int transCount = 0;
        if (translationLines != null) {
            for (String s : translationLines) {
                if (s == null || s.isEmpty()) continue;
                maxW = Math.max(maxW, advanceOf(s));
                transCount++;
            }
        }
        double mainH = mainCount * LINE_H;
        double below = transCount == 0 ? 0.0
                : LINE_H * TRANSLATION_GAP_LINES + transCount * LINE_H;
        double d = Math.max(1e-3, distance);
        return new double[] {
                Math.toDegrees(Math.atan2(maxW * sPx / 2.0, d)),
                Math.toDegrees(Math.atan2(mainH * 0.5 * sPx, d)),
                Math.toDegrees(Math.atan2((mainH * 0.5 + below) * sPx, d))
        };
    }

    /**
     * 出现位置的实际偏角 {@code {yawOffsetDeg, pitchOffsetDeg}}（度，MC 口径：
     * pitch 正 = 向下），相对视线。中心档/未知档恒 {@code {0, 0}}。
     *
     * <p><b>为什么用 NDC 夹取而不是角度相减：</b>画面是透视投影，偏角到屏幕位置是
     * tan 关系 —— 同一个角度在画面中心占的像素宽度小、在边缘占的大。老实现按
     * 「视野半角 − 字面半角 − 边距」直接减角度，等于默认这种关系是线性的：宽 FOV、
     * 宽屏、大字号下字面中心会被算到画面外，而「回屏保持」的钳制目标本身就是边缘，
     * 于是整句停在边缘甚至压出画。改成先把偏角投影到 NDC（±1 = 画面边缘），在屏幕
     * 空间里扣掉字面半宽/半高与安全边距，再反投影回角度：FOV、窗口宽高比、距离、
     * 字号怎么变，静态字框都严格留在安全区里。</p>
     *
     * <p><b>slack 是给动效飞字留的余量：</b>心象/绘光/商籁会让字飞出自己的静态字框
     * （词块位移、逐字飞行、径迹与残影），按放大后的字面算 NDC 半宽，飞出去的部分
     * 也不会被画面边缘裁掉。基础档 {@link #ANCHOR_SLACK_BASE}。</p>
     *
     * <p>角档带 ≤10% 的向内抖动（NDC 里乘一个小系数即可，角度上做同样的缩放反而会
     * 往角外偏）；随机档不叠这道抖动 —— 它本身已经随机。随机档在安全区内均匀取点，
     * 若落进正中死区（|nx| 与 |ny| 都小于 {@link #ANCHOR_RANDOM_KEEPOUT_NDC}）就重采，
     * 最多 {@link #ANCHOR_RANDOM_RETRIES} 次，之后接受当前点。</p>
     */
    static double[] anchorOffsetDeg(int anchor, double hHalf, double vHalf,
                                    double textHalfWDeg, double textHalfHDeg,
                                    double slack, Random random) {
        return anchorOffsetDeg(anchor, hHalf, vHalf, textHalfWDeg,
                textHalfHDeg, textHalfHDeg, slack, random);
    }

    /**
     * 上下不对称的重载：{@code textUpDeg} 是锚点<b>上方</b>的字面半高、{@code textDownDeg}
     * 是<b>下方</b>的字面半高（翻译副行只往下长，见 {@link #blockExtentDeg}）。
     */
    static double[] anchorOffsetDeg(int anchor, double hHalf, double vHalf,
                                    double textHalfWDeg, double textUpDeg, double textDownDeg,
                                    double slack, Random random) {
        // 字面半角（度）→ NDC 半宽/半高：先换算成「占屏幕的比例」，后面的夹取就与
        // FOV/距离/字号都无关了。slack 只放大尺寸（动效余量），负数按 0 兜底。
        double slackAbs = Math.max(0.0, slack);
        double hx = ndcHalfExtent(textHalfWDeg, hHalf) * slackAbs;
        double hyUp = ndcHalfExtent(textUpDeg, vHalf) * slackAbs;
        double hyDown = ndcHalfExtent(textDownDeg, vHalf) * slackAbs;
        // 安全区：字面中心允许待的范围（扣掉安全边距与字面半尺寸，负数按 0）。
        // 上下各算一条 —— 翻译副行让下方更挤，底角要收得比顶角更紧。
        double limitX = Math.max(0.0, 1.0 - ANCHOR_NDC_MARGIN - hx);
        double limitUp = Math.max(0.0, 1.0 - ANCHOR_NDC_MARGIN - hyUp);
        double limitDown = Math.max(0.0, 1.0 - ANCHOR_NDC_MARGIN - hyDown);

        if (isRandomAnchor(anchor)) {
            double nx = 0.0;
            double ny = 0.0;
            for (int attempt = 0; attempt < ANCHOR_RANDOM_RETRIES; attempt++) {
                nx = (random.nextDouble() * 2.0 - 1.0) * limitX * ANCHOR_RANDOM_COMFORT;
                double sy = random.nextDouble() * 2.0 - 1.0;
                ny = sy >= 0.0 ? sy * limitUp * ANCHOR_RANDOM_COMFORT
                        : sy * limitDown * ANCHOR_RANDOM_COMFORT;
                if (Math.abs(nx) >= ANCHOR_RANDOM_KEEPOUT_NDC
                        || Math.abs(ny) >= ANCHOR_RANDOM_KEEPOUT_NDC) {
                    break;
                }
            }
            return new double[] {fromNdcYaw(nx, hHalf), fromNdcPitch(ny, vHalf)};
        }

        double sx;
        double limitY;
        switch (anchor) {
            case ANCHOR_TOP_LEFT:     sx = -1.0; limitY = limitUp; break;
            case ANCHOR_TOP_RIGHT:    sx = 1.0;  limitY = limitUp; break;
            case ANCHOR_BOTTOM_LEFT:  sx = -1.0; limitY = -limitDown; break;
            case ANCHOR_BOTTOM_RIGHT: sx = 1.0;  limitY = -limitDown; break;
            default: return new double[] {0.0, 0.0};   // 中心档 / 未知档：不偏
        }
        // 角档只走到安全区的 ANCHOR_CORNER_COMFORT：安全区上限意味着「字面外沿刚好
        // 留 6% 边距」，真摆到那儿整句是怼着画面边的，看久了很难受。往里收一档，
        // 角的感觉还在，视野边上的压迫感没了。
        // 再叠 ≤10% 向内抖动：同一档的两句不会严丝合缝叠成一行字，又始终留在角上。
        double jitter = 1.0 - random.nextDouble() * ANCHOR_NDC_JITTER;
        double k = ANCHOR_CORNER_COMFORT * jitter;
        return new double[] {
                fromNdcYaw(sx * limitX * k, hHalf),
                fromNdcPitch(limitY * k, vHalf)
        };
    }

    /**
     * 角档/随机档的动效余量：动效会把字飞出静态字框，按档位放大 NDC 半尺寸。
     * 多档同时打开（老配置）时按心象 &gt; 绘光 &gt; 商籁取最大的一档 —— 设置界面是
     * 互斥单选，正常不会同时命中；真命中时取大的一侧只会把安全区收得更紧，不会越界。
     */
    static double anchorSlackOf(Params params) {
        if (params.cadenza()) return ANCHOR_SLACK_CADENZA;
        if (params.huiguang()) return ANCHOR_SLACK_HUIGUANG;
        if (params.sonnet()) return ANCHOR_SLACK_SONNET;
        return ANCHOR_SLACK_BASE;
    }

    /** 一行歌词这一帧的最终落点与字形状态，渲染层只读。 */
    public static final class Row {
        public final SpawnedLine floating;
        /** 锚点（世界坐标）。facePlayer/keepAway 处理后的最终位置。 */
        public final double x, y, z;
        /** 本帧相机世界位置（渲染层换算镜头相对坐标用）。 */
        public final double camX, camY, camZ;
        /** 字面朝向（Face player=朝向镜头的反算角；否则 spawn 冻结角）。 */
        public final double yawDeg, pitchDeg;
        /** 世界缩放（公告牌 push 的 scale 参数）。 */
        public final float scale;
        /** 0..1 显示透明度。 */
        public final float alpha;
        /** 淡出上浮（方块）。 */
        public final float lift;
        public final boolean active;
        /** 绘光保护压暗（folia PROTECT_FLOOR=0.4）：附近有他句时本句整体乘的
         *  暗度（1 = 无压暗）。注意压暗已在 State 组帧时乘进 alpha —— 此字段仅
         *  存档供调试，渲染层不应再乘（二次相乘会过度压暗）。 */
        public final float protectDim;

        Row(SpawnedLine floating, double x, double y, double z,
            double camX, double camY, double camZ,
            double yawDeg, double pitchDeg, float scale, float alpha, float lift, boolean active) {
            this(floating, x, y, z, camX, camY, camZ, yawDeg, pitchDeg, scale, alpha, lift, active, 1f);
        }

        Row(SpawnedLine floating, double x, double y, double z,
            double camX, double camY, double camZ,
            double yawDeg, double pitchDeg, float scale, float alpha, float lift,
            boolean active, float protectDim) {
            this.floating = floating;
            this.x = x; this.y = y; this.z = z;
            this.camX = camX; this.camY = camY; this.camZ = camZ;
            this.yawDeg = yawDeg;
            this.pitchDeg = pitchDeg;
            this.scale = scale;
            this.alpha = alpha;
            this.lift = lift;
            this.active = active;
            this.protectDim = protectDim;
        }
    }

    /**
     * 公告牌几何快照（绘光交接用）：换句瞬间把双方的「牌子在世界里的摆放」定格，
     * 之后 facePlayer/keepAway 怎么动都不影响已构建的飞行曲线起止点。
     * {@link #scale} 同 {@code resolve} 的世界缩放公式。
     */
    public static final class BillboardSnapshot {
        public final double x, y, z;
        public final double yawDeg, pitchDeg;
        public final float scale;
        private final double cosYaw, sinYaw, cosPitch, sinPitch;

        BillboardSnapshot(double x, double y, double z, double yawDeg, double pitchDeg, float scale) {
            this.x = x; this.y = y; this.z = z;
            this.yawDeg = yawDeg; this.pitchDeg = pitchDeg;
            this.scale = scale;
            double yaw = Math.toRadians(yawDeg), pitch = Math.toRadians(pitchDeg);
            cosYaw = Math.cos(yaw);
            sinYaw = Math.sin(yaw);
            cosPitch = Math.cos(pitch);
            sinPitch = Math.sin(pitch);
        }

        /** 定格一句的当前摆放（keep away 不推进 —— 快照只要当时的实际位置）。 */
        static BillboardSnapshot capture(SpawnedLine f, CameraView camera, Params params) {
            double rx = f.x - camera.eyeX();
            double ry = f.y - camera.eyeY();
            double rz = f.z - camera.eyeZ();
            double len = Math.sqrt(rx * rx + ry * ry + rz * rz);
            double yaw;
            double pitch;
            if (params.facePlayer()) {
                yaw = facePlayerYaw(camera);
                pitch = facePlayerPitch(camera);
            } else {
                yaw = f.spawnYawDeg;
                pitch = f.spawnPitchDeg;
            }
            float scale = (float) (PX_TO_WORLD * params.scale() * (len / DISTANCE_NORM));
            return new BillboardSnapshot(f.x, f.y, f.z, yaw, pitch, scale);
        }

        /** 本句平面坐标 (px, py) 对应的世界坐标（push 正变换的展开）。
         * push = translate(b)·Ry(−yaw)·Rx(pitch)·S(−s,−s,s)，对 (px,py,0) 展开：
         * X = b·x + s·(−px·cosYaw + py·sinPitch·sinYaw)
         * Y = b·y − s·(py·cosPitch)
         * Z = b·z − s·(px·sinYaw + py·sinPitch·cosYaw) */
        public double[] planePointToWorld(float px, float py) {
            return new double[] {worldX(px, py), worldY(py), worldZ(px, py)};
        }

        private double worldX(float px, float py) { return x + (-cosYaw * px + (sinYaw * sinPitch) * py) * scale; }
        private double worldY(float py) { return y + (-cosPitch * py) * scale; }
        private double worldZ(float px, float py) { return z + (-sinYaw * px - (cosYaw * sinPitch) * py) * scale; }

        /** Keep the intermediate world coordinates in double precision, especially far from the origin. */
        void projectFrom(BillboardSnapshot prev, float px, float py, float[] local) {
            HuiguangMotion.projectRelative(prev.worldX(px, py) - x, prev.worldY(py) - y, prev.worldZ(px, py) - z,
                    cosYaw, sinYaw, cosPitch, sinPitch, scale, local);
        }
    }

    /**
     * 逐字形状态：每个要画的字的位置、透明度、
     * 下标（确定性随机相位与出场级联的键）与 pop 缩放。由渲染层按此直接画。
     *
     * <p>心象模式下额外携带块的姿态四量与墨色（简洁模式全零 + 行统一墨色）：
     * {@code rot/dx/dy/scale} 由 {@link CadenzaMotion} 按块的出入场动画求值，
     * {@code cadenzaGlow} 是块的发光脉冲（0..1），字色与辉光烘焙档随 tokenActive 同步切换。</p>
     */
    public static final class LyricGlyph {
        public char c;
        public float x, y;   // 字的顶部（与 MC 字体一致；入场落位已含在内）
        /** 0..1。入场淡入给出初值；整行出场时由出场级联就地缩（非 final）。 */
        public float alpha;
        public int k;        // 原文含空白的相位键；副行使用独立的负值区间。
        /** 恒生效的弹性缩放（入场飞入回弹 / word pop 回弹 / 出场收拢），1 = 无。 */
        public float pop;
        /** 字符在整句中的水平排版位置 0..1（含空白、按原始排版计）—— 封面渐变按它
         *  定色；弹出/微动/飞行只改 gx/gy/pop/rot，不改本值，同一字颜色恒定。
         *  -1 = 尚未排版。 */
        public float position = -1f;
        /** 黑色也是有效的封面色，是否覆盖单独存储。 */
        public int rgbOverride;
        boolean gradient;
        int colorSlot;

        private void setColorPosition(float left, float width, int[] lut) {
            setColorPosition(layoutPosition(left, width), lut);
        }

        private void setColorPosition(float normalized, int[] lut) {
            position = normalized;
            gradient = lut != null;
            if (gradient) {
                int index = lutIndex(lut, position);
                rgbOverride = lut[index] & 0xffffff;
                colorSlot = index + 1;
            }
        }

        int ink(int baseRgb) {
            return gradient ? rgbOverride : baseRgb & 0xffffff;
        }
        /** 心象模式：块姿态（度 / 设计像素 / 乘法项），简洁模式全零。 */
        public float rot, dx, dy, scale;
        /** 心象模式：块墨色（0xRRGGBB 已带 alpha，简洁模式 0 = 用行统一墨色）。 */
        public int tokenRgb;
        /** 心象模式：块的发光脉冲 0..1（简洁模式 0）。 */
        public float cadenzaGlow;
        /** 心象模式：块正在被唱（提亮用；简洁模式恒 false）。 */
        public boolean tokenActive;
        /** 绘光模式：卡拉OK点亮进度 0..1（渲染层据此混冷暖色档；简洁/心象模式 0）。 */
        public float huiguangLit;
        /** 绘光模式：点亮瞬间四芒闪点的包络 0..1（渲染层据此画星芒；其他模式 0）。 */
        public float huiguangFlash;
        float trailShiftX, trailShiftY;
        /** 绘光模式：字正在飞行（渲染层据此白化发光档）。 */
        public boolean flyingWhite;
        /** 绘光模式：关键字色（0xRRGGBB；0 = 无关键字，走全局墨色）。 */
        public int keywordRgb;
        /** 商籁模式：入场多重曝光残影与反向位移。 */
        public float sonnetEchoAlpha, sonnetEchoDx, sonnetEchoDy;
        /** 商籁模式：文字入场拖尾、主词闪点和发光倍率。 */
        public float sonnetTrailAlpha, sonnetSpark, sonnetGlow = 1f;
        /** 商籁模式：词块引导线和粒子的单字装饰锚点。 */
        public float sonnetGuideAlpha, sonnetGuideProgress;
        public float sonnetDecorX, sonnetDecorY, sonnetDecorWidth, sonnetDecorHeight;
        public float sonnetDecorDirection;
        public boolean sonnetHero, sonnetSemiHero, sonnetActive, sonnetTrailOwner;
        public boolean sonnetDecorationOwner;

        private LyricGlyph(char c, float x, float y, float alpha, int k, float pop) {
            reset(c, x, y, alpha, k, pop);
        }

        private void reset(char c, float x, float y, float alpha, int k, float pop) {
            this.c = c;
            this.x = x;
            this.y = y;
            this.alpha = alpha;
            this.k = k;
            this.pop = pop;
            position = -1f;
            rgbOverride = 0;
            gradient = false;
            colorSlot = 0;
            rot = dx = dy = scale = 0f;
            tokenRgb = 0;
            cadenzaGlow = 0f;
            tokenActive = false;
            huiguangLit = huiguangFlash = 0f;
            flyingWhite = false;
            keywordRgb = 0;
            sonnetEchoAlpha = sonnetEchoDx = sonnetEchoDy = 0f;
            sonnetTrailAlpha = sonnetSpark = 0f;
            sonnetGlow = 1f;
            sonnetGuideAlpha = sonnetGuideProgress = 0f;
            sonnetDecorX = sonnetDecorY = sonnetDecorWidth = sonnetDecorHeight = 0f;
            sonnetDecorDirection = 0f;
            sonnetHero = sonnetSemiHero = sonnetActive = sonnetTrailOwner = false;
            sonnetDecorationOwner = false;
        }
    }

    /** 一句歌词的全部字形布局（相对平面原点，单位：文字像素）。 */
    public static final class LyricGlyphs {
        BlossomCanvas.Size blossomSize;
        private boolean canvasPrepared;
        public final List<LyricGlyph> glyphs = new ArrayList<>();
        /** 与 glyphs 一一对应的入场相位（歌曲内 ms）——出场级联按它排「先唱先走」。 */
        public final List<Float> appearAts = new ArrayList<>();
        private final List<LyricGlyph> glyphPool = new ArrayList<>();
        private final List<TranslationFlight> translationFlightPool = new ArrayList<>();
        private float[] appearAtValues = new float[0];
        private int glyphCount;
        private int appearAtCount;
        private int translationFlightCount;
        // 只复用最近一次成功的渲染结果。度量随句身、宿主和字体代数更换。
        private LineGeometry lastGeometry;
        private int[] lastKeywords, lastGradient;
        private int lastFlags;
        private float lastAlpha;
        private final boolean reusable;
        private CadenzaMotion.Pose cadenzaPose;
        private SonnetMotion.Pose sonnetPose;
        public int seed;
        public float totalHeight;
        /** 绘光模式：与 glyphs 一一对应的入场飞行定义（null 元素 = 该字无飞行）。 */
        public final List<HuiguangMotion.Flight> huiguangFlights = new ArrayList<>();
        /** 绘光模式：本句 elapsed（songNowMs − startMs），径迹回溯求值用。 */
        public long huiguangElapsedMs;
        /** 绘光模式：本句恒定绕行偏移（字心口径；径迹点也要加上它才能连住字）。 */
        public float huiguangDriftX, huiguangDriftY;
        /** 绘光模式：行级呼吸缩放（乘法项）与摇摆旋转（度）—— folia 整行脉动。 */
        public float huiguangLineScale = 1f, huiguangLineSwayDeg;
        /** 绘光模式：本句排版（与 buildGlyphs 的 huiguangLayout 同引用），光斑取排版路径用。 */
        public float[] huiguangLayout;
        /** 绘光模式：排版逐字词级字号倍率（与 glyphs 平行；光斑尺寸/位置换算用）。 */
        public float[] huiguangLayoutScales;
        /** 绘光模式：十字爆闪触发表（句身快照转发；null = 不爆闪）。 */
        public float[] huiguangBursts;

        LyricGlyphs(int seed, float totalHeight) {
            this(seed, totalHeight, false);
        }

        LyricGlyphs(int seed, float totalHeight, boolean reusable) {
            this.reusable = reusable;
            begin(seed, totalHeight);
        }

        private void begin(int seed, float totalHeight) {
            lastGeometry = null;
            lastKeywords = lastGradient = null;
            glyphCount = 0;
            appearAtCount = 0;
            translationFlightCount = 0;
            glyphs.clear();
            appearAts.clear();
            huiguangFlights.clear();
            this.seed = seed;
            this.totalHeight = totalHeight;
            huiguangElapsedMs = 0L;
            huiguangDriftX = huiguangDriftY = 0f;
            huiguangLineScale = 1f;
            huiguangLineSwayDeg = 0f;
            huiguangLayout = null;
            huiguangLayoutScales = null;
            huiguangBursts = null;
        }

        private LyricGlyph addGlyph(char c, float x, float y, float alpha, int k, float pop) {
            LyricGlyph glyph;
            if (reusable) {
                if (glyphCount < glyphPool.size()) {
                    glyph = glyphPool.get(glyphCount);
                    glyph.reset(c, x, y, alpha, k, pop);
                } else {
                    glyph = new LyricGlyph(c, x, y, alpha, k, pop);
                    glyphPool.add(glyph);
                }
            } else {
                glyph = new LyricGlyph(c, x, y, alpha, k, pop);
            }
            glyphs.add(glyph);
            glyphCount++;
            return glyph;
        }

        private void addAppearAt(float value) {
            if (!reusable) {
                appearAts.add(value);
                return;
            }
            if (appearAtCount >= appearAtValues.length) {
                appearAtValues = java.util.Arrays.copyOf(appearAtValues,
                        Math.max(16, appearAtValues.length * 2));
            }
            appearAtValues[appearAtCount++] = value;
        }

        private static final class TranslationFlight {
            final HuiguangMotion.Flight flight = new HuiguangMotion.Flight();
            int index, seed;
            float startX, startY, endX, endY;

            HuiguangMotion.Flight move(int k, int lineSeed, float fromX, float fromY, float toX, float toY) {
                // The lift changes the endpoints, never the seeded offsets. Keep the
                // offsets before adding the origin; subtracting large coordinates loses precision.
                if (!flight.valid || index != k || seed != lineSeed) {
                    HuiguangMotion.flightInto(flight, k, lineSeed, 0, 0, 0, 0, LYRIC_SIZE * .72f, false);
                    index = k;
                    seed = lineSeed;
                    startX = flight.c1x;
                    startY = flight.c1y;
                    endX = flight.c2x;
                    endY = flight.c2y;
                } else if (flight.fromX == fromX && flight.fromY == fromY && flight.toX == toX && flight.toY == toY) {
                    return flight;
                }
                flight.fromX = fromX; flight.fromY = fromY;
                flight.toX = toX; flight.toY = toY;
                flight.c1x = fromX + startX; flight.c1y = fromY + startY;
                flight.c2x = toX + endX; flight.c2y = toY + endY;
                return flight;
            }
        }

        private void addTranslationFlight(boolean enabled, int k, int seed,
                                          float fromX, float fromY, float toX, float toY) {
            float fontPx = LYRIC_SIZE * 0.72f;
            HuiguangMotion.Flight flight = null;
            if (enabled) {
                if (reusable) {
                    if (translationFlightCount == translationFlightPool.size()) {
                        translationFlightPool.add(new TranslationFlight());
                    }
                    TranslationFlight slot = translationFlightPool.get(translationFlightCount++);
                    flight = slot.move(k, seed, fromX, fromY, toX, toY);
                } else {
                    flight = HuiguangMotion.flight(k, seed, fromX, fromY, toX, toY,
                            fontPx, false);
                }
            }
            huiguangFlights.add(flight);
        }

        public float appearAt(int index) {
            return reusable ? appearAtValues[index] : appearAts.get(index);
        }

        private int size() {
            return reusable ? glyphCount : glyphs.size();
        }

        int appearAtSize() {
            return reusable ? appearAtCount : appearAts.size();
        }

        private static final LyricGlyphs RENDER_SCRATCH = new LyricGlyphs(0, 0f, true);
    }

    // ==================== 行切换 / 暂停 / 时钟 ====================

    /**
     * 推进一帧。返回本帧要画的所有行（active + fading）。
     * {@code snapshotPlaying}/{@code snapshotPositionMs} 由宿主从 CloudMusic.getSnapshot() 取好传入。
     */
    public Frame update(CameraView camera, Params params, long nowNanos,
                        boolean snapshotPlaying, long snapshotPositionMs) {
        updateClock(snapshotPlaying, nowNanos);

        boolean paused = currentKey != null && !snapshotPlaying
                && (nowNanos - lastPlayingNanos) > PAUSE_DEBOUNCE_NANOS;
        if (snapshotPlaying) lastPlayingNanos = nowNanos;

        // 同句内 seek 重同步：上一帧位置与本帧差得远（拖了进度条）且仍在播放时，
        // 位置虽落在同一行的开唱区间内（idx 没变），但逐字点亮/出现进度已经错位
        // —— 必须把这句销毁重建（走「真·换行」同一条路径：旧句转淡出、同句重新
        // spawn，绘制交接让字从旧位飞来重排）。lastFramePosMs 每帧无条件更新
        //（含暂停帧），暂停期间位置不动、不会攒出差值；恢复播放走 wasPaused 链路，
        // 暂停帧后的恢复帧也不误报。seek 造成的交接与真实换句一致 —— active 淡出、
        // 当前行重新 spawn 是预期行为。
        boolean seekResync = false;
        warmupFrameMs = 0;
        if (snapshotPlaying && lastFramePosMs != Long.MIN_VALUE) {
            long posDelta = Math.abs(snapshotPositionMs - lastFramePosMs);
            // 墙钟门限：帧间隔本身 ≥ 阈值（重负载/掉帧）时，位置差即使超过
            // 阈值也可能是正常推进 —— 只有「位置跳幅明显大于墙钟间隔」才是
            // seek（拖进度条时间轴瞬移，与花了多久渲染无关）。
            long wallGap = Math.max(0L, nowNanos - lastFrameNanos) / 1_000_000L;
            seekResync = posDelta > SEEK_RESYNC_THRESHOLD_MS && posDelta > wallGap * 2;
            if (!seekResync) warmupFrameMs = Math.max(20, Math.max(posDelta, wallGap));
        }
        // 距离锁和回屏弹簧共享本帧采样。两次求解之间的排版、上传耗时不能改变积分步长。
        double dt = lastFramePosMs == Long.MIN_VALUE ? 0.016
                : Math.max(0.0, Math.min(0.1, (nowNanos - lastFrameNanos) / 1.0E9));
        lastFrameNanos = nowNanos;
        lastFramePosMs = snapshotPositionMs;

        // 行切换 / 暂停 / 恢复：
        // idx 即使暂停也算（indexAt 按时间戳二分），恢复时 idx==lastIndex 才算「恢复」而不是「换行」。
        List<LyricLine> lines = effectiveLines(params.splitLines());
        lastTimelineLines = lines;
        int idx = indexAtTimestamp(lines, snapshotPositionMs);
        // 单句停留门禁：一句话的「当前行」区间超过上限（时间轴稀疏/末句挂到曲尾，
        // 或平台返回恒在的占位行漏过了过滤）就正常退场 —— 走 retire 的标准淡出，
        // 与换句交接同一条路径。播放位置按 snapshotPositionMs 算句龄，暂停自然冻结。
        if (active != null && !paused
                && snapshotPositionMs - active.startMs > ACTIVE_MAX_STAY_MS) {
            retireActive(nowNanos);
            lastSpawnedIdx = -1;   // 超时退场不是「认回」素材：同句不再捞回
        }
        if (paused) {
            retireActive(nowNanos);
            wasPaused = true;
        } else if (idx != lastIndex || wasPaused || seekResync) {
            boolean resumed = wasPaused && idx == lastIndex && !seekResync;
            // seek 帧的「同句」判定必须失效：同句但逐字进度已整体错位，走重建。
            boolean sameLine = !seekResync && idx == lastSpawnedIdx && active != null;
            wasPaused = false;
            lastIndex = idx;
            if (!sameLine) {
                switchLine(lines, idx, camera, params, nowNanos, seekResync);
            }
            if (resumed && active != null) active.resumedAtNanos = nowNanos;
        }

        // 生命线防线（传送缺口）：跨维度传送/远距传送瞬间，句锚点还留在旧维度的
        // 世界坐标上，与相机相减是几十万格的巨量差值 —— 回屏/避让弹簧一步就把锚点
        // 推出发散区，之后 atan2/asin 全 NaN 且永不退出（顶点 NaN 被 GPU 剔除 =
        // 歌词「永久消失」，重进服务器也不恢复，因为 SpawnedLine 是进程级单例）。
        // 帧头扫描：锚点非有限、或离相机超过「距离上限×4 + 64」的句子直接重锚到
        // 当前视线下方（与新生成的句子同位），角速度清零，下一帧正常。
        float anchorMaxLen = (float) (params.distance() * 4.0 + 64.0);
        if (active != null) checkAnchorSanity(active, camera, params, anchorMaxLen);
        for (SpawnedLine f : fading) checkAnchorSanity(f, camera, params, anchorMaxLen);

        // 距离保持 / 回屏垂直跟随：把锚点随玩家位移整体平移（在回屏弹簧之前，
        // active 与 fading 都 follow —— 与上游同序）
        applyAnchorFollow(camera, params, dt);

        // 回屏保持 / 不沉入地面（stayOnScreen / aboveGround）：
        // 在画之前把越界句拉回视野（fading 句也 follow —— 与上游同序）
        clampIntoView(camera, params, dt);

        // 按各句的淡出时长移除，交接来源句保留得更久。
        Iterator<SpawnedLine> it = fading.iterator();
        while (it.hasNext()) {
            SpawnedLine f = it.next();
            if ((nowNanos - f.fadeStartNanos) / 1.0E9f > fadeDurationOf(f)) it.remove();
        }

        // 组帧。fading 在前、active 在后 —— 渲染层按下标顺序画，淡出中的句子先画
        // （下层），当前句后画（上层）：同屏时 active 盖在 fading 之上
        // （淡出层在先、在场层在后；深度测试已关，顺序即层级）。
        // 双向保护压暗（folia windowProtection 的 3D 等价）：两牌中心 < 8 格起
        // 渐入、< 3 格到 PROTECT_FLOOR=0.4 —— active 与 fading 双方都压（R5 审查
        // P2-7：单向压暗会出现「旧句比新句亮」的主次颠倒）。
        // 例外：交接来源句（huiguangLinger）不参与双向压暗，
        // 重叠本来就由交接动效自己管理（0.75 余光 → 0 的熄灭曲线 + 让位滑开）；
        // 而生成钳制（散开角收进可见锥、横向钳到 10.5 格基线）让相邻两句锚点
        // 常驻 8 格内，保护压暗会在整个 1.2s 余光窗口把新句摁在 0.4 档 —— 新句
        // 的逐字点亮/闪点/光晕全被压灭，观感即「上一句没消失前新句不点亮、
        // 全是暗字」。余光句自带熄灭曲线，跳过保护也不会出现 P2-7 的
        // 「旧句比新句亮」颠倒（0.75 < 新句 1.0）。
        if (active == null && fading.isEmpty()) return new Frame(List.of(), currentKey != null);
        List<Row> out = new ArrayList<>(1 + fading.size());
        float curH = active != null ? active.lines.size() * LINE_H : 0f;
        for (SpawnedLine f : fading) {
            float a = fadeAlphaOf(f, nowNanos);
            if (a > 0.01f) {
                float t = (nowNanos - f.fadeStartNanos) / 1.0E9f;
                // 上浮方向同理要朝画面内侧：顶角档的余光句再往上浮就顶出画面上沿。
                boolean aboveViewCenter = f.y < camera.eyeY();
                float lift = (aboveViewCenter ? -1f : 1f) * t * FADE_LIFT;
                if (active != null && !f.huiguangLinger) {
                    float dim = protectDimBetween(f, active);
                    if (dim < 0.999f) a *= dim;
                }
                float shift = 0;
                // 旧句让位：交接来源句在淡出期间沿世界 Y 轴
                // 滑开「两行厚度一半 + 间隙」的距离，确保与新句不重叠；
                // 1.2s 内 easeOutSine 滑完。
                // 滑开方向必须朝画面内侧：出现在顶角的句子再往上滑就出了画面顶边
                //（旧版恒向上滑，顶角档会把余光句整句推出去）。按这一行相对视线的
                // 上下位置判方向 —— 在视线上方就往下让，反之往上让。
                if (f.huiguangLinger && active != null) {
                    float slide = (curH + f.lines.size() * LINE_H) / 2f
                            + LINGER_GAP_FONTS * LYRIC_SIZE;
                    float up = Math.min(1f, t / 1.2f);
                    up = (float) Math.sin(up * Math.PI / 2);
                    shift = slide * up;
                }
                out.add(resolveInternal(f, camera, params, a, false, lift, false, shift, null));
            }
        }
        if (active != null) {
            out.add(resolveInternal(active, camera, params, resumeFadeOf(active, nowNanos),
                    true, 0f, true, 0, fading));
        }
        return new Frame(out, currentKey != null);
    }

    /** 旧行让位时额外留出的行间距，以字号为单位。 */
    private static final float LINGER_GAP_FONTS = 0.735f;

    /** 先让当前句淡出，再认回或生成下一句。跳转必须重建，不能沿用跳转前的飞行进度。 */
    private void switchLine(List<LyricLine> lines, int index, CameraView camera, Params params,
                            long nowNanos, boolean seekResync) {
        SpawnedLine replaced = active;
        retireActive(nowNanos);
        lastSpawnedIdx = index;
        if (!seekResync) active = takeFadingIfSameLine(index, nowNanos);
        if (active == null) {
            if (index < 0 || index >= lines.size()) return;
            LyricLine line = lines.get(index);
            if (line == null || line.isBreakLine || line.lyric == null || line.lyric.isEmpty()) return;
            PreparedLine plan = prepared;
            prepared = null;
            if (plan != null && plan.matches(line, index, nextLineStartMs(lines, index), params)
                    && plan.stillCurrent()) {
                active = spawn(plan.line, camera, params, random, lastSpawnDistance);
            } else {
                active = spawn(line, lines, index, camera, params, random, lastSpawnDistance);
            }
            lastSpawnDistance = active.spawnDistance;
        }
        // 恢复播放时保留已有飞行。跨过间奏时，上一个仍在淡出的句子也可作为来源。
        if (active == replaced || active.huiguangPrev != null) return;
        SpawnedLine source = replaced != null ? replaced : fading.isEmpty() ? null : fading.get(fading.size() - 1);
        if (source == null || source == active) return;
        source.huiguangLinger = true;
        active.huiguangPrev = source;
        active.huiguangOwnGeo = BillboardSnapshot.capture(active, camera, params);
        active.huiguangPrevGeo = BillboardSnapshot.capture(source, camera, params);
        active.huiguangEntry = null;
        // 来源句靠已缓存的轨迹完成淡出，不再持有更早的句子。
        source.huiguangPrev = null;
        source.huiguangPrevGeo = null;
        source.huiguangOwnGeo = null;
    }

    /** 时钟推进（超 3 秒没在放就清掉）。 */
    private void updateClock(boolean playing, long nowNanos) {
        String key = CloudMusic.lyricsTrackKey;
        boolean hasTrack = key != null && CloudMusic.lyricsMatchCurrentTrack();
        if (!hasTrack) {
            if (currentKey != null && (nowNanos - lastSeenNanos) / 1.0E9 > SILENCE_QUIT_SECONDS) {
                currentKey = null;
                retireActive(nowNanos);
                lastIndex = -1;
                lastSpawnedIdx = -1;
                // 静默退出：下一首的第一句不该受上一首的距离约束
                lastSpawnDistance = Double.NaN;
            }
            return;
        }
        lastSeenNanos = nowNanos;
        // 用 equals 而不是 !=（引用比较会误判）：trackKey 内容相同
        // 但实例不同（重新提交的同一首歌）不应触发换歌重置。
        if (!java.util.Objects.equals(key, currentKey)) {
            currentKey = key;
            retireActive(nowNanos);
            lastIndex = -1;
            lastSpawnedIdx = -1;
            // 换歌：步长参照点作废，新歌第一句独立随机，不继承上一首的距离
            lastSpawnDistance = Double.NaN;
            // 换歌后位置从新歌的起点重新起算：旧歌的位置基线作废，
            // 否则新歌第一帧就会被误判成 seek。
            lastFramePosMs = Long.MIN_VALUE;
        }
    }

    /** 最后一句开始时间 &lt;= pos 的下标（二分查找，供暂停时也算 idx）。 */
    private static int indexAtTimestamp(List<LyricLine> lines, long positionMs) {
        if (lines == null || lines.isEmpty()) return -1;
        int lo = 0, hi = lines.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            LyricLine l = lines.get(mid);
            if (l != null && l.timestamp <= positionMs) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    // ==================== 回屏保持 / 不沉入地面（stayOnScreen / aboveGround） ====================

    /** Above ground：歌词中心最低在眼睛下面多少格（站着时离地还有一格多）。 */
    static final double GROUND_MARGIN = 0.5;

    /** Stay on screen 回屏弹簧的快慢（越大跟得越紧；12 ≈ 0.3s 回到位，临界阻尼）。 */
    static final double STAY_SPRING = 12.0;

    /** Above ground 的最低高度，平滑地跟着镜头走（NaN = 未启用）。 */
    private double groundFloor = Double.NaN;

    /**
     * 距离保持/回屏垂直跟随的上一帧眼位（NaN = 首帧或刚失效，只记录不平移）。
     * 距离保持记全 XYZ；仅回屏保持只用到 Y —— 同一组字段复用，功能切换时
     * 由 applyAnchorFollow 的失效分支重置，不会拿旧维度的数据乱平移。
     */
    private double followEyeX = Double.NaN, followEyeY, followEyeZ;

    /**
     * 单句锚点的生命线检查：坐标非有限、或离相机远超合理范围（传送/维度切换的
     * 残留锚点）时，把句子重锚到当前视线的生成位（等价于这句话刚生成），
     * 角速度一并清零 —— 弹簧从静止状态重新收敛。
     */
    private void checkAnchorSanity(SpawnedLine f, WorldLyricsState.CameraView camera,
                                   Params params, float maxLen) {
        double rx = f.x - camera.eyeX();
        double ry = f.y - camera.eyeY();
        double rz = f.z - camera.eyeZ();
        boolean insane = !Double.isFinite(rx) || !Double.isFinite(ry) || !Double.isFinite(rz)
                || (rx * rx + ry * ry + rz * rz) > (double) maxLen * maxLen;
        if (!insane) return;
        // 重锚回「这一句自己的」距离（随机距离下各句不同）；没有记录值的句仍是设定值
        double d = targetDistanceOf(f, params);
        double yaw = camera.yawDeg();
        double pitch = Math.max(-60.0, Math.min(30.0, camera.pitchDeg() - 5.0));
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        f.x = camera.eyeX() - Math.sin(yr) * Math.cos(pr) * d;
        f.y = camera.eyeY() - Math.sin(pr) * d;
        f.z = camera.eyeZ() + Math.cos(yr) * Math.cos(pr) * d;
        f.spawnYawDeg = (float) yaw;
        f.spawnPitchDeg = (float) pitch;
        f.vYaw = 0;
        f.vPitch = 0;
    }

    /** 角度归一到 -180..180。 */
    private static double wrapDegrees(double d) {
        double v = d % 360.0;
        if (v >= 180.0) v -= 360.0;
        if (v < -180.0) v += 360.0;
        return v;
    }

    /**
     * Above ground：换算成距离 d 处最多能往下偏的 pitch（度；MC pitch 向下为正）。
     * 歌词中心最低只到眼睛下面 {@link #GROUND_MARGIN} 格。
     */
    static double maxPitchFor(double d) {
        double s = Math.max(0.0, Math.min(1.0, GROUND_MARGIN / Math.max(1e-6, d)));
        return Math.toDegrees(Math.asin(s));
    }

    // ==================== 随机距离区间（issue #45） ====================

    /** 随机距离区间允许的上下限（格）：与固定距离滑条同一范围。 */
    public static final double DISTANCE_MIN = 3.0;
    public static final double DISTANCE_MAX = 48.0;

    /**
     * 把用户填的区间整理成 {@code {下限, 上限}}：各自钳到 {@link #DISTANCE_MIN}..
     * {@link #DISTANCE_MAX}，上下限写反就交换，非有限值回落到 {@code fallback}。
     * 纯函数，设置快照与测试共用。
     */
    static double[] distanceRange(double min, double max, double fallback) {
        double lo = sanitizeDistance(min, fallback);
        double hi = sanitizeDistance(max, fallback);
        if (lo > hi) {
            double t = lo;
            lo = hi;
            hi = t;
        }
        return new double[] {lo, hi};
    }

    private static double sanitizeDistance(double value, double fallback) {
        // NaN / ±Infinity 没有「钳一下」的语义，只能回落到固定距离。
        // 有限值一律钳进 [DISTANCE_MIN, DISTANCE_MAX]：用户填 0.5 应得 3，而不是被整段忽略。
        if (!Double.isFinite(value)) {
            return Double.isFinite(fallback) ? fallback : DISTANCE_MIN;
        }
        return Math.max(DISTANCE_MIN, Math.min(DISTANCE_MAX, value));
    }

    /**
     * 在 {@code [lo, hi]} 内均匀抽一个距离。{@code lo == hi}（以及任何退化区间）
     * 直接返回 {@code lo}，<b>不消费随机数</b> —— 固定距离与「上下限相等」的随机档
     * 因此不改变后面角度抖动的随机序列。
     */
    static double sampleDistance(double lo, double hi, Random random) {
        if (!(hi > lo)) return lo;
        return lo + (hi - lo) * random.nextDouble();
    }

    /** 这一句收敛用的目标距离：行内记录值优先，没有（NaN）就回落到设定值。 */
    static double targetDistanceOf(SpawnedLine f, Params params) {
        double own = f.spawnDistance;
        return Double.isFinite(own) ? own : params.distance();
    }

    /**
     * 把本句抽到的距离限制在「上一句 ± 上一句×percent%」之内，再与区间求交。
     *
     * <p>{@code percent <= 0}（默认）、上一句没有记录、或窗口与区间完全不交时原样返回
     * {@code sampled} —— 后者出现在用户刚改过区间、上一句的距离已落在新区间之外的场合，
     * 此时按上一句约束没有意义，交给区间本身。</p>
     *
     * <p>用「钳制」而不是「重抽到满足」：重抽会消费不确定个随机数，把后面角度抖动的
     * 序列整体挪位；钳制的随机数消耗恒为 1 次，可预测也可测。</p>
     */
    static double limitDistanceStep(double sampled, double previous,
                                    double lo, double hi, double percent) {
        if (!(percent > 0.0) || !Double.isFinite(previous)) return sampled;
        double pct = Math.min(100.0, percent) / 100.0;
        double maxStep = Math.max(0.0, previous) * pct;
        double lower = Math.max(lo, previous - maxStep);
        double upper = Math.min(hi, previous + maxStep);
        if (!(upper >= lower)) return sampled;
        return Math.max(lower, Math.min(upper, sampled));
    }

    /**
     * 距离保持（keepDistance）：把本帧玩家位移量整体平移到每句锚点上（含 fading），
     * 偏移向量（锚点−眼睛）精确守恒 —— 移动中「玩家↔歌词」距离零偏差、上下精确
     * 跟随、方向不随视角甩。随后 {@link #glideLen} 把径向长度收敛到设定值，处理
     * 开关刚打开/中途改距离/传送重锚这类离散事件（平时恒等，锁空转）。
     *
     * <p>仅回屏保持（keepDistance 关、stayOnScreen 开）时只平移 Y：玩家跳跃/上高山
     * 歌词跟上来，水平方向仍由回屏弹簧的距离回中管理。Y 平移保持「锚点−眼睛」的
     * 纵向相对关系不变，弹簧的角度误差不被平移激发，两者零冲突。</p>
     *
     * <p>眼位位移模长超过 {@code 16} 格（传送、或 renderGuarded 短路若干帧后恢复）
     * 视作非连续移动：跳过平移只重记录眼位，由 sanity/滑锁各自收敛。</p>
     */
    private void applyAnchorFollow(WorldLyricsState.CameraView camera, Params params, double dtFrame) {
        boolean followAll = params.keepDistance();
        boolean followY = !followAll && params.stayOnScreen();
        if (Double.isNaN(followEyeX)) {
            // 首帧 / 刚被失效：只记录基准眼位，本帧不平移（无跳变）
            followEyeX = camera.eyeX();
            followEyeY = camera.eyeY();
            followEyeZ = camera.eyeZ();
            return;
        }
        double dx = camera.eyeX() - followEyeX;
        double dy = camera.eyeY() - followEyeY;
        double dz = camera.eyeZ() - followEyeZ;
        followEyeX = camera.eyeX();
        followEyeY = camera.eyeY();
        followEyeZ = camera.eyeZ();
        if (!followAll && !followY) {
            // 两个机制都没开：失效记录，恢复开启时从当前眼位重新起算
            followEyeX = Double.NaN;
            return;
        }
        double dispSq = dx * dx + dy * dy + dz * dz;
        if (dispSq > 16.0 * 16.0) return; // 传送 / 断流恢复：不平移

        if (active != null) followAnchor(active, camera, params, dx, dy, dz, followAll, dtFrame);
        for (SpawnedLine f : fading) followAnchor(f, camera, params, dx, dy, dz, followAll, dtFrame);
    }

    /** 单句的跟随平移 + 径向滑锁。translateAll=false = 仅回屏保持的 Y 平移。 */
    private void followAnchor(SpawnedLine f, WorldLyricsState.CameraView camera, Params params,
                              double dx, double dy, double dz,
                              boolean translateAll, double dtFrame) {
        if (translateAll) {
            f.x += dx;
            f.y += dy;
            f.z += dz;
            double rx = f.x - camera.eyeX();
            double ry = f.y - camera.eyeY();
            double rz = f.z - camera.eyeZ();
            double len = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (len < 1e-6) return;
            // 收敛到「这一句自己的」距离：随机距离开启时每句抽到的值不同
            double target = targetDistanceOf(f, params);
            double newLen = glideLen(len, target, dtFrame);
            if (newLen != len) {
                double k = newLen / len;
                f.x = camera.eyeX() + rx * k;
                f.y = camera.eyeY() + ry * k;
                f.z = camera.eyeZ() + rz * k;
                len = newLen;
            }
            // 不沉入地面：地面约束优先于距离锁（夹 y，径向长度随之微变，下帧锁回）。
            // 不读 groundFloor —— 它只在 stayOnScreen 开启时由 clampIntoView 维护，
            // 单独开 aboveGround 时恒 NaN；跟随趟里锚点 Y 本就随眼平移、相对几何
            // 不变，用即时眼高夹持同样平滑，不会抽动。
            if (params.aboveGround()) {
                double floor = camera.eyeY() - GROUND_MARGIN;
                if (f.y < floor) f.y = floor;
            }
        } else {
            f.y += dy;
        }
    }

    /**
     * 距离保持的径向滑锁：指数收敛到目标距离，无死区 —— 平移已保证移动中距离
     * 不变，锁只处理离散事件（开关打开瞬间、改距离、传送重锚），τ=0.2s 观感上
     * 是一次轻推而不是跳变。纯静态供单测。
     */
    static double glideLen(double len, double target, double dt) {
        if (len <= 1e-6) return len;
        if (Math.abs(len - target) < 1e-4) return target;
        double k = 1.0 - Math.exp(-dt / 0.2);
        return len + (target - len) * k;
    }

    /**
     * 回屏弹簧的距离回中（keepDistance 关闭时管理距离的唯一防线）：死区 0.5 格
     * （走路视差抖动不触发），常规 τ=0.3s；len 低于避让线（0.6×目标）时进入
     * 临界区 τ=0.12s —— 距离设得很近时快速拉出，糊脸窗口从秒级压到百毫秒级。
     * 纯静态供单测。
     */
    static double recenteredLen(double len, double target, double dt) {
        double deadZone = 0.5;
        if (Math.abs(len - target) <= deadZone) return len;
        boolean critical = len < target * KEEP_AWAY_MIN_RATIO;
        double tau = critical ? 0.12 : 0.3;
        double k = 1.0 - Math.exp(-dt / tau);
        return len + (target - len) * k;
    }

    /**
     * Stay on screen：歌词（连同字宽）超出视野时，沿离视线最近的方向滑回屏幕边上。
     * 视野按设置的 FOV 与窗口宽高比算；离镜头距离不变。回屏用临界阻尼弹簧
     * （有速度、平滑加减速；子步长 1/240s，低帧率也稳定）。Above ground 的
     * 最低高度同样折算成边界交给同一个弹簧；地板高度用指数插值平滑跟镜头
     * （上慢 0.3s / 下快 0.15s，跳跃时不抽动）。
     */
    private void clampIntoView(WorldLyricsState.CameraView camera, Params params, double dt) {
        boolean stay = params.stayOnScreen();
        boolean ground = params.aboveGround();
        if (!stay) {
            if (!ground) {
                groundFloor = Double.NaN;
                for (SpawnedLine f : fading) { f.vYaw = 0; f.vPitch = 0; }
                if (active != null) { active.vYaw = 0; active.vPitch = 0; }
            }
            return;
        }

        if (ground) {
            double target = camera.eyeY() - GROUND_MARGIN;
            groundFloor = Double.isNaN(groundFloor) ? target
                    : groundFloor + (target - groundFloor) * (1.0 - Math.exp(-dt / (target > groundFloor ? 0.3 : 0.15)));
        } else {
            groundFloor = Double.NaN;
        }

        double vHalf = saneFovDeg(camera) / 2.0;
        int wPx = camera.windowWidth();
        int hPx = camera.windowHeight();
        double aspect = (wPx > 0 && hPx > 0) ? (double) wPx / Math.max(1, hPx) : 16.0 / 9.0;
        double hHalf = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(vHalf)) * aspect));
        // 回屏字面半角按「到镜头的实际距离」算（见 springTowardView），与设定值无关；
        // 这里只需要一个非零的像素/world 比例基准，沿用设定距离即可。
        double s = PX_TO_WORLD * params.scale() * (params.distance() / DISTANCE_NORM);
        double playerYaw = camera.yawDeg();
        double playerPitch = camera.pitchDeg();

        // active 与 fading 都 follow（上游同序；fading 句被 turn away 时也要回屏）
        // keepDistance 开启时距离由跟随趟管理，弹簧跳过距离回中（只管角度）
        boolean skipRecenter = params.keepDistance();
        if (active != null) springTowardView(active, camera, targetDistanceOf(active, params), s, vHalf, hHalf, playerYaw, playerPitch, dt, skipRecenter);
        for (SpawnedLine f : fading) springTowardView(f, camera, targetDistanceOf(f, params), s, vHalf, hHalf, playerYaw, playerPitch, dt, skipRecenter);
    }

    /** 单句的回屏弹簧步进。dt 是本帧秒数。skipRecenter = 距离交由距离保持管理。 */
    private void springTowardView(SpawnedLine f, WorldLyricsState.CameraView camera,
                                double targetLen, double s, double vHalf, double hHalf,
                                double playerYaw, double playerPitch, double dt,
                                boolean skipRecenter) {
        double rx = f.x - camera.eyeX();
        double ry = f.y - camera.eyeY();
        double rz = f.z - camera.eyeZ();
        double len = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (len < 1e-4) return;

        // 距离回中：玩家走远/走近后，句子还钉在旧的世界锚点上，越挂越远
        //（实测手机档 48~56 格，又小又淡像"位置错了"）。回屏保持的语义是
        // "跟着玩家屏幕"—— 沿视线方向把句子平滑拉回/推回设定距离（keepDistance
        // 关闭时它管理距离：死区 0.5 格，临界区 0.12s 快拉，见 recenteredLen）。
        // 距离保持开启时这里空转 —— 距离由跟随趟的滑锁管，双重收敛既浪费又
        // 不可预测。
        if (!skipRecenter) {
            double newLen = recenteredLen(len, targetLen, dt);
            if (newLen != len) {
                double k = newLen / len;
                rx *= k;
                ry *= k;
                rz *= k;
                f.x = camera.eyeX() + rx;
                f.y = camera.eyeY() + ry;
                f.z = camera.eyeZ() + rz;
                len = newLen;
            }
        }

        // 字本身占的角度：留一半宽/高，再多留 2 度边距
        float maxW = f.widestMainLine();
        double halfW = Math.toDegrees(Math.atan2(maxW * s / 2.0, len));
        double halfH = Math.toDegrees(Math.atan2(f.lines.size() * LINE_H * s / 2.0, len));
        double hLim = Math.max(0.0, hHalf - halfW - 2.0);
        double vLim = Math.max(0.0, vHalf - halfH - 2.0);

        double curYaw = Math.toDegrees(Math.atan2(-rx, rz));
        double curPitch = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, -ry / len))));
        double dYaw = wrapDegrees(curYaw - playerYaw);
        double dPitch = curPitch - playerPitch;

        // 往下最多到哪：屏幕下边 vs（Above ground）地面高度，哪个更靠上用哪个
        double lowLim = vLim;
        if (!Double.isNaN(groundFloor)) {
            double floorPitch = Math.toDegrees(Math.asin(Math.max(-1.0,
                    Math.min(1.0, (camera.eyeY() - groundFloor) / len))));
            lowLim = Math.min(lowLim, floorPitch - playerPitch);
        }
        // 回屏目标收进边缘内侧 4°：钳制目标若正好是视野边缘，视野外的句子会被
        // 拉到边缘「停住」——用户看到的是它停在画面边缘线上而不是回到画面里。
        // 收进内侧让它明显回到视野中，之后由正常的边缘钳制接管。
        double innerH = Math.max(0.0, hLim - 4.0);
        double innerV = Math.max(0.0, vLim - 4.0);
        // 回屏目标与「出现位置」无关：越界后一律拉回最近的视野边上，
        // 出现位置只决定 spawn 时落在画面哪儿（见 spawn 的角档分支）。
        double tYaw = Math.max(-innerH, Math.min(innerH, dYaw));
        double tPitch = lowLim >= -innerV
                ? Math.max(-innerV, Math.min(lowLim, dPitch))
                : lowLim;

        // 偏出去多少（边界以内就是 0）
        double eYaw = dYaw - tYaw;
        double ePitch = dPitch - tPitch;
        if (eYaw == 0.0 && ePitch == 0.0 && Math.abs(f.vYaw) < 0.05 && Math.abs(f.vPitch) < 0.05) {
            f.vYaw = 0;
            f.vPitch = 0;
            return;
        }

        // 临界阻尼弹簧，子步 1/240s 积分（帧率低时也稳定）
        double moveYaw = 0, movePitch = 0;
        double left = dt;
        while (left > 1e-6) {
            double h = Math.min(left, 1.0 / 240.0);
            left -= h;
            f.vYaw += (-STAY_SPRING * STAY_SPRING * (eYaw - moveYaw) - 2.0 * STAY_SPRING * f.vYaw) * h;
            f.vPitch += (-STAY_SPRING * STAY_SPRING * (ePitch - movePitch) - 2.0 * STAY_SPRING * f.vPitch) * h;
            moveYaw += f.vYaw * h;
            movePitch += f.vPitch * h;
        }

        double newYaw = curYaw + moveYaw;
        double newPitch = Math.max(-89.0, Math.min(89.0, curPitch + movePitch));
        double yr = Math.toRadians(newYaw);
        double pr = Math.toRadians(newPitch);
        f.x = camera.eyeX() - Math.sin(yr) * Math.cos(pr) * len;
        f.y = camera.eyeY() - Math.sin(pr) * len;
        f.z = camera.eyeZ() + Math.cos(yr) * Math.cos(pr) * len;
        // 非朝向玩家模式下，字的朝向跟着一起转，免得斜着看
        f.spawnYawDeg = (float) (f.spawnYawDeg + wrapDegrees(newYaw - curYaw));
        f.spawnPitchDeg = (float) Math.max(-90.0, Math.min(90.0,
                f.spawnPitchDeg + (newPitch - curPitch)));
    }

    /** 量宽兜底（designAdvance 不可用时按像素字近似：全角 9 / 半角 5）。 */
    private static float pixelWidthOfFallback(char c) {
        return c >= 0x2E80 ? 9f : 5f;
    }

    /** 当前句转淡出。 */
    private void retireActive(long nowNanos) {
        if (active != null) {
            active.fadeStartNanos = nowNanos;
            fading.add(active);
            active = null;
        }
    }

    /**
     * 淡出列表里认回指定时间线行的句子（有则从 fading 移除、复位淡出时间戳），
     * 没有返回 null。调用方必须已把现 active retire 过（见换行分支）：认回与
     * retire 的顺序保证任何句子要么在 active、要么在 fading，绝无第三种状态，
     * 也就不存在「捞回时把满 alpha 的现句直接覆盖丢弃」的硬切。
     */
    private SpawnedLine takeFadingIfSameLine(int idx, long nowNanos) {
        if (idx < 0) return null;
        for (Iterator<SpawnedLine> it = fading.iterator(); it.hasNext(); ) {
            SpawnedLine f = it.next();
            if (f.lineIndex == idx) {
                it.remove();
                f.fadeStartNanos = 0L;
                f.resumedAtNanos = nowNanos;
                return f;
            }
        }
        return null;
    }

    /** 恢复播放淡入系数。 */
    public static float resumeFadeOf(SpawnedLine f, long nowNanos) {
        return f.resumedAtNanos == 0L ? 1f
                : (float) clamp01((nowNanos - f.resumedAtNanos) / 1.0E9 / RESUME_FADE_SECONDS);
    }

    /** 常规淡出系数为 1 - t/0.4，交接来源句走
     *  「前 0.7s 停在 0.75 → 再 0.5s 熄灭」的长曲线（folia passedDim 的 3D 等价）。 */
    public static float fadeAlphaOf(SpawnedLine f, long nowNanos) {
        float t = (nowNanos - f.fadeStartNanos) / 1.0E9f;
        if (f.huiguangLinger) {
            // 余光 0.7s：唱完后旧句停在 0.75（folia passedDim 的 3D 等价），
            // 0.7s 后 0.5s 熄灭 —— 旧句短暂与新句同屏后让位
            if (t <= 0.7f) return 0.75f;
            return (float) clamp01(0.75 * (1.0 - (t - 0.7) / 0.5));
        }
        return (float) clamp01(1.0 - t / FADE_SECONDS);
    }

    /** 淡出总时长（移除时机与余光曲线共用）。 */
    static float fadeDurationOf(SpawnedLine f) {
        return f.huiguangLinger ? 1.2f : FADE_SECONDS;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    /** 绘光飞行的姿态 scratch（渲染线程单线程使用）。 */
    private static final float[] HUIGUANG_POSE = new float[4];
    /** 行级绕行 scratch（每句求值一次、逐字复用；渲染线程单线程）。 */
    private static final float[] LINE_ORBIT_SCRATCH = new float[2];
    /** 逐字呼吸的复用输出（glyphBreathInto；渲染线程单线程）。 */
    private static final float[] BREATH_SCRATCH = new float[2];

    /** yaw/pitch（度，MC 口径）→ 视线单位向量。spawn 与测试共用。 */
    static double[] yawPitchDirectionStatic(double yawDeg, double pitchDeg) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        return new double[] {
                -Math.sin(yaw) * Math.cos(pitch),
                -Math.sin(pitch),
                Math.cos(yaw) * Math.cos(pitch)
        };
    }

    /** 公告牌姿态抵消相机根旋转，使文字面始终朝向屏幕观察者。 */
    static double facePlayerYaw(CameraView camera) {
        return camera.yawDeg();
    }

    static double facePlayerPitch(CameraView camera) {
        return camera.pitchDeg();
    }

    // ==================== 一句歌词（spawn / charTimes / wrap） ====================

    /**
     * spawn：把这句钉在「当时视线前方」——
     * yaw 带 spread 随机偏角、pitch 下沉 3~13°，之后位置不再变。
     */
    static SpawnedLine spawn(LyricLine line, List<LyricLine> lines, int lineIndex, CameraView camera,
                          Params params, Random random) {
        return spawn(line, lines, lineIndex, camera, params, random, Double.NaN);
    }

    /**
     * @param previousDistance 上一句抽到的距离（「单次最大步长」的参照点）；
     *                         {@code NaN} = 没有参照（第一句、刚换歌、随机档关着），
     *                         此时不做步长限制
     */
    static SpawnedLine spawn(LyricLine line, List<LyricLine> lines, int lineIndex, CameraView camera,
                          Params params, Random random, double previousDistance) {
        String secondary = params.translationMode() == TRANSLATION_OFF ? null : secondaryText(line);
        SpawnedLine f = prepareText(line, lineIndex, nextLineStartMs(lines, lineIndex), params, secondary);
        return spawn(f, camera, params, random, previousDistance);
    }

    private static SpawnedLine prepareText(LyricLine line, int lineIndex, long nextMs, Params params, String secondary) {
        List<String> wrapped = wrap(line.lyric, WRAP_WIDTH);
        long[] charTimes = charTimesOf(line, nextMs);

        long chars = 0;
        for (String s : wrapped) chars += s.length();
        long lineDur = Math.max(400L, nextMs - line.timestamp);
        long reveal = (long) Math.min(
                Math.max(REVEAL_MIN_MS, chars * REVEAL_PER_CHAR_MS),
                lineDur * REVEAL_LINE_RATIO);

        List<String> transLines = secondary == null || secondary.trim().isEmpty() ? null : wrap(secondary, WRAP_WIDTH);
        boolean karaoke = transLines != null && params.translationMode() == TRANSLATION_KARAOKE;
        SpawnedLine f = new SpawnedLine(wrapped, transLines,
                karaoke ? translationCharTimesOf(line, wrapped, transLines, charTimes, nextMs) : null,
                karaoke && params.translationEffects(), line.timestamp, reveal, lineIndex, 0, 0, 0, 0, 0, charTimes);
        int nonWs = 0;
        for (String row : wrapped) nonWs += visibleChars(row);
        f.huiguangBursts = HuiguangMotion.planBursts(lineIndex, charTimes, nonWs, line.lyric.hashCode(), 0.32f, 2);
        return f;
    }

    private static SpawnedLine spawn(SpawnedLine f, CameraView camera, Params params, Random random,
                                     double previousDistance) {
        double d = params.distance();
        double spawnDistance = Double.NaN;
        // 随机距离（issue #45）：开启时这一句的距离在区间内均匀抽一次并记在句上。
        // 区间退化（上下限相等）时 sampleDistance 直接返回端点、<b>不消费随机数</b>，
        // 但这时仍要记下来 —— 否则 targetDistanceOf 会回落到固定距离滑条的值，
        // 用户把区间设成「14..14」却看到 6.5 格。默认配置（开关关着）整段不执行，
        // 随机序列与落点因此逐位不变。
        if (params.distanceRandom()) {
            double[] range = distanceRange(params.distanceMin(), params.distanceMax(), d);
            d = sampleDistance(range[0], range[1], random);
            // 单次最大步长：与上一句的差不超过「上一句 × 步长百分比」。默认 0 = 不限，
            // 此时 limitDistanceStep 原样返回，随机数消耗与落点都不变。
            d = limitDistanceStep(d, previousDistance, range[0], range[1],
                    params.distanceStepPercent());
            spawnDistance = d;
        }
        // 散开角随距离收缩：spreadDeg 是为默认 10.5 格标定的（±30° 在近处都在视野内），
        // 同样的角度放到 48 格外字占的视角小一半以上，再叠 ±30° 就有一半句子生成在
        // 视野边缘之外 —— 回屏弹簧只能把它们拉到视野边缘停住（钳制目标就是边缘），
        // 看起来就是「字生成在背后/拉不回来」。这里把散开角钳到「该距离下可见锥内」：
        // 视野半角 − 字占半角 − 2° 边距，下限 4°（贴着视线也有散落感）。
        double vHalf = saneFovDeg(camera) / 2.0;
        double aspect = camera.windowWidth() > 0 && camera.windowHeight() > 0
                ? (double) camera.windowWidth() / Math.max(1, camera.windowHeight())
                : 16.0 / 9.0;
        double hHalf = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(vHalf)) * aspect));
        // 翻译副行要提前算：它排在主块下方、字号 0.72 但仍按整行 advance 排版，
        // 落点必须把「更宽的副行」和「向下多出来的高度」一起算进去，否则左右角会
        // 裁掉副行、底角会把副行压出画面下沿。
        double sPx = PX_TO_WORLD * params.scale() * (d / DISTANCE_NORM);
        // {半宽, 向上半高, 向下半高}（度）：主块居中，副行只往下长，所以上下不对称
        double[] extent = blockExtentDeg(f.lines, f.translationLines, (float) sPx, d);
        double halfW = extent[0];
        // 散开角再乘一道「等视觉散布」钳制：spreadDeg 是为默认 10.5 格标定的观感
        //（横向 ±5.25 格），距离拉远后同样的角度会散出 ±24 格 —— 在宽屏上就是
        // 「字生成在玩家左右侧」。横向偏移钳到 10.5 格基线的量级。
        double lateralCap = Math.toDegrees(Math.asin(Math.min(1.0,
                10.5 * Math.sin(Math.toRadians(params.spreadDeg())) / d)));
        double spreadLimit = Math.max(2.0, Math.min(hHalf - halfW - 2.0, lateralCap));
        double yaw = camera.yawDeg()
                + (random.nextDouble() * 2.0 - 1.0) * Math.min(params.spreadDeg(), spreadLimit);
        // pitch = player.pitch − 3 − rnd×10（不下沉时随视线，整体略低），
        // 再夹 -60..30。之前把 player.pitch 也取了负 —— 平视时看不出，抬头/低头时歌词会跑到另一侧。
        double vLimSpawn = Math.max(4.0, vHalf - 2.0);
        double pitchDrop = Math.min(SPAWN_PITCH_DROP
                + random.nextDouble() * SPAWN_PITCH_RANDOM, vLimSpawn);
        double pitch = clampPitch(camera.pitchDeg() - pitchDrop);
        // 出现位置预设：角档/随机档把上面算出的「中心 + 扇形散开」生成方向整个
        // 换成 NDC 安全区里的落点（见 anchorOffsetDeg）。中心档（默认）走上面
        // 的原逻辑 —— 表达式与随机数取用顺序一行没动，观感逐字不变。
        int anchor = params.screenAnchor();
        if (isCornerAnchor(anchor) || isRandomAnchor(anchor)) {
            // extent 上下不对称（翻译副行只往下长），交给 anchorOffsetDeg 分别夹取；
            // slack 按动效放大（心象/绘光/商籁的字会飞出静态字框）。
            double[] off = anchorOffsetDeg(anchor, hHalf, vHalf, halfW,
                    extent[1], extent[2], anchorSlackOf(params), random);
            yaw = camera.yawDeg() + off[0];
            // 角档/随机档不走 clampPitch 的 -60..30 观感带：宽 FOV 下底边能到 45°
            // 以上，再夹回 30° 就不是「贴底角」了。NDC 安全区已经把落点约束在
            // 画面内，这里只兜住奇异值。
            pitch = Math.max(-89.0, Math.min(89.0, camera.pitchDeg() + off[1]));
        }
        double[] dir = yawPitchDirectionStatic(yaw, pitch);
        // 不沉入地面（aboveGround）：生成时就不让歌词沉到地面下，
        // 之后的回屏弹簧继续把约束维持住
        if (params.aboveGround()) {
            pitch = (float) Math.min(pitch, maxPitchFor(d));
            dir = yawPitchDirectionStatic(yaw, pitch);
        }
        f.x = camera.eyeX() + dir[0] * d;
        f.y = camera.eyeY() + dir[1] * d;
        f.z = camera.eyeZ() + dir[2] * d;
        f.spawnYawDeg = yaw;
        f.spawnPitchDeg = pitch;
        f.spawnDistance = spawnDistance;
        return f;
    }

    /**
     * 翻译行采集：与 2D 界面同一数据口（getSecondaryLyrics —— 有翻译给翻译、
     * 日语歌开了罗马音给罗马音、空行给 ""）。wrap 拆行后独立存放，不混入
     * 主文本流（charTimes/爆闪/关键词/心象分块都只数主文本）。档位关闭或无
     * 翻译返回 null（句身零开销）。
     */
    static String secondaryText(LyricLine line) {
        try {
            return CloudMusic.getSecondaryLyrics(line);
        } catch (Throwable t) {
            // 宿主尚未装配时，正式布局与提前准备都只处理主行。
            return null;
        }
    }

    /** 拉丁主行判定阈值：非空白字符中拉丁字母（含扩展拉丁）占比 ≥ 此值即按
     *  「表音文字行」处理副行轴（英文歌等）。与 splitWords 的 CJK 判定位同口径。 */
    private static final double LATIN_RATIO_THRESHOLD = 0.7;
    /** 拉丁主行副行的逐字间隔下限（ms）：与主行 charTimesOf 的 80ms/字口径对齐。 */
    private static final long TRANS_LATIN_PER_CHAR_MS = 90L;
    /** 拉丁主行副行的铺开时长占演唱区间比例：主行唱到约一半时副行全部展示完。 */
    private static final double TRANS_LATIN_SPAN_RATIO = 0.5;

    /**
     * 主行是否以拉丁字母为主（英文歌等表音文字行）：非空白字符中「字母且非
     * CJK/谚文/表意区间」的占比 ≥ {@link #LATIN_RATIO_THRESHOLD}。空串/纯标点
     * 返回 false（退回插值轴）。中日韩混唱行（如「Say so 远くまで」）占比不足，
     * 维持逐字插值 —— 每句独立判定。
     */
    private static boolean isMostlyLatin(String text) {
        if (text == null) return false;
        int latin = 0, total = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) continue;
            total++;
            if (Character.isLetter(c) && c < 0x2E80) latin++;
        }
        return total > 0 && (double) latin / total >= LATIN_RATIO_THRESHOLD;
    }

    /**
     * 翻译副行的逐字时刻。两种口径：
     * <ul>
     *   <li><b>表意主行（日/韩/中）</b>：把主行演唱区间按进度比例铺到翻译字符上
     *       —— 翻译第 i 字时刻 = 主行同比例进度处的时刻（线性插值，两端对齐）。
     *       主行逐字与翻译逐字一一对应感强；主行无逐字轴时主 charTimes 本身就是
     *       均分轴，映射结果同为均分。</li>
     *   <li><b>拉丁主行（英文歌）</b>：主轴是「词内快滑 + 词间停顿」的字母轴，
     *       按比例插值会让中文点亮时刻落在英文单词内部、逐字蹦跳。改用<b>均匀轴</b>：
     *       时刻等间隔铺满 [0, span]，span = min(演唱区间×0.5, 字数×90ms) ——
     *       副行在主行演唱约一半时全部展示完，入场曲线不变，观感为「字连续流入
     *       浮现」。</li>
     * </ul>
     */
    private static long[] translationCharTimesOf(LyricLine line, List<String> wrapped,
                                                 List<String> transLines, long[] mainTimes,
                                                 long nextMs) {
        int mainCount = mainTimes != null ? mainTimes.length : 0;
        if (mainCount == 0) return null;
        // 主行非空白总长（含标点 —— charTimes 按非空白序，与主字形一致）
        int total = 0;
        for (String w : wrapped) {
            for (int i = 0; i < w.length(); i++) {
                if (!Character.isWhitespace(w.charAt(i))) total++;
            }
        }
        if (total == 0) return null;
        int transCount = 0;
        for (String t : transLines) {
            for (int i = 0; i < t.length(); i++) {
                if (!Character.isWhitespace(t.charAt(i))) transCount++;
            }
        }
        if (transCount == 0) return null;
        long[] out = new long[transCount];
        if (isMostlyLatin(line.lyric)) {
            // 拉丁主行：均匀轴。span 封顶「字数×90ms」（超长行不无限拉长）、
            // 「主轴末字一半」（主行唱到中段副行已全部就位）与「演唱区间一半」。
            long span = Math.min(
                    Math.min(Math.max(400L, nextMs - line.timestamp) / 2L,
                            TRANS_LATIN_PER_CHAR_MS * transCount),
                    mainTimes[mainCount - 1] / 2L);
            for (int i = 0; i < transCount; i++) {
                out[i] = transCount > 1 ? span * i / (transCount - 1) : 0L;
            }
            return out;
        }
        for (int i = 0; i < transCount; i++) {
            // 进度比例 → 主轴下标（浮点）→ 相邻两字时刻线性插值
            double p = total > 1 ? (double) i * (total - 1) / Math.max(1, transCount - 1) : 0;
            int lo = (int) Math.floor(p);
            int hi = Math.min(mainCount - 1, lo + 1);
            double frac = p - lo;
            out[i] = (long) (mainTimes[lo] + (mainTimes[hi] - mainTimes[lo]) * frac);
        }
        return out;
    }

    /** 按字框左缘在原排版行中的位置取色，超出部分由采样端钳制。 */
    private static float layoutPosition(float charX, float rowWidth) {
        if (rowWidth <= 0f) return 0f;
        return (charX + rowWidth / 2f) / rowWidth;
    }

    /** 渐变 LUT 采样：position∈[0,1] → 0xRRGGBB。 */
    private static int lutIndex(int[] lut, float position) {
        float p = Math.max(0f, Math.min(1f, position));
        int idx = (int) (p * (lut.length - 1));
        return Math.min(idx, lut.length - 1);
    }

    /** 预热与上屏共用折行、绘光落点和采样公式。重复字在不同位置可能需要不同的格子。 */
    record GradientLine(String characters, int[] colors, boolean[] highlights, int seed) {}

    static GradientLine gradientLine(String text, int[] lut, boolean huiguang, PixelWidthOf metrics) {
        return planLine(text, lut, huiguang, metrics, 0, null);
    }

    /** 有心象时间轴时用正式分块计算颜色和高亮资格，无需预跑布局或动画。 */
    static GradientLine planLine(String text, int[] lut, boolean huiguang, PixelWidthOf metrics,
                                 int ink, long[] cadenzaTimes) {
        List<String> rows = wrap(text, WRAP_WIDTH);
        List<CadenzaMotion.Token> tokens = cadenzaTimes == null ? null : buildLineTokens(rows, cadenzaTimes);
        boolean[] highlights = tokens == null ? null : new boolean[text.length()];
        int hero = tokens == null ? 0 : heroIndexOf(tokens);
        int block = 0;
        int seed = huiguang ? rows.hashCode() : 0;
        float[] layout = huiguang && lut != null ? huiguangLayoutChars(rows, metrics, seed) : null;
        StringBuilder chars = new StringBuilder(text.length());
        int[] colors = new int[text.length()];
        int visible = 0;
        for (String row : rows) {
            float w = lut == null ? 0f : metrics.widthOf(row);
            float x = -w / 2f;
            for (int i = 0; i < row.length(); i++) {
                char ch = row.charAt(i);
                if (!Character.isWhitespace(ch)) {
                    int rgb = ink;
                    if (tokens != null) {
                        CadenzaMotion.Token token = tokens.get(block);
                        if (lut == null) rgb = CadenzaMotion.tokenColor(token, hero, row.hashCode(), TEXT_RGB);
                        highlights[visible] = token.endMs > token.startMs;
                        if (visible + 1 == token.charOffset + token.charCount) block++;
                    }
                    if (lut != null) {
                        float left = layout == null ? x : layout[visible * 4];
                        rgb = lut[lutIndex(lut, layoutPosition(left, w))] & 0xffffff;
                    }
                    colors[visible++] = rgb & 0xFFFFFF;
                    chars.append(ch);
                }
                if (lut != null) x += metrics.charWidth(ch);
            }
        }
        return new GradientLine(chars.toString(), colors, highlights, seed);
    }

    /** 中西文标点集（词字号压小档用）。 */
    private static final String PUNCTUATION_CHARS = "!?,.;:()[]{}<>-—…\"'‘’“”";
    /** 虚词/语气字（folia wordStyle 的功能词压小档；中文常用集）。 */
    private static final String HUIGUANG_PARTICLES = "的了着吗呢吧啊呀哦嘛么之乎者也把被和与或是";
    /** 词字号档位（folia wordStyle.ts）：重点词 1.45、虚词/标点 0.62、其余 0.85+rng×0.35。 */
    private static final float HUIGUANG_HERO_SCALE = 1.45f;
    private static final float HUIGUANG_PARTICLE_SCALE = 0.62f;

    /**
     * 绘光排版：把一句歌词的非空白字符排进公告牌平面（横排，与主循环同轴），
     * 带 folia wordStyle 的词级字号差异与错落 —— 重点词（句内最长实词）1.45、
     * 虚词/标点 0.62、其余 0.85~1.2；小字沿基线下沉 (1−scale)×0.32 字号并带
     * 错落抖动（folia 同式），行距放宽到 1.3 字号。
     *
     * @return 每非空白字符 {x, y, rotDeg, scale}（字顶坐标 + 姿态角 + 字号倍率；
     *         中心原点、按非空白字符序号乘四取值）
     */
    static float[] huiguangLayoutChars(List<String> lines, PixelWidthOf widthOf, int seed) {
        int count = 0;
        for (String line : lines) {
            for (int i = 0; i < line.length(); i++) {
                if (!Character.isWhitespace(line.charAt(i))) count++;
            }
        }
        float[] out = new float[Math.max(1, count) * 4];
        float rowPitch = LYRIC_SIZE * 1.3f;
        int i4 = 0;
        float y = -(lines.size() * rowPitch) / 2f;
        for (String line : lines) {
            List<String> words = splitWords(line);
            float[] wordScale = new float[words.size()];
            int hero = -1, heroLen = 1;
            for (int w = 0; w < words.size(); w++) {
                String word = words.get(w);
                boolean particle = word.length() == 1
                        && (HUIGUANG_PARTICLES.indexOf(word.charAt(0)) >= 0
                            || isPunctuation(word.charAt(0)));
                if (particle) {
                    wordScale[w] = HUIGUANG_PARTICLE_SCALE;
                } else {
                    wordScale[w] = 0.85f + (seededJitter(w, 0L, 81, seed + line.hashCode()) * 0.5f + 0.5f) * 0.35f;
                    if (word.length() > heroLen) {
                        heroLen = word.length();
                        hero = w;
                    }
                }
            }
            if (hero >= 0) wordScale[hero] = HUIGUANG_HERO_SCALE;
            float lineW = 0f;
            for (int w = 0; w < words.size(); w++) {
                String word = words.get(w);
                for (int i = 0; i < word.length(); i++) {
                    char c = word.charAt(i);
                    if (!Character.isWhitespace(c)) lineW += widthOf.charWidth(c) * wordScale[w];
                }
                if (w < words.size() - 1) lineW += widthOf.charWidth(' ') * 0.6f * wordScale[w];
            }
            float x = -lineW / 2f;
            for (int w = 0; w < words.size(); w++) {
                String word = words.get(w);
                float scale = wordScale[w];
                for (int i = 0; i < word.length(); i++) {
                    char c = word.charAt(i);
                    if (Character.isWhitespace(c)) continue;
                    float jagAmp = scale >= HUIGUANG_HERO_SCALE - 0.01f ? 0f
                            : (scale <= HUIGUANG_PARTICLE_SCALE + 0.01f ? 0.32f : 0.2f);
                    float jag = seededJitter(i4, 0L, 83, seed + line.hashCode()) * jagAmp * LYRIC_SIZE;
                    out[i4++] = x + 0f;
                    out[i4++] = y + (1f - scale) * LYRIC_SIZE * 0.32f + jag;
                    out[i4++] = 0f;
                    out[i4++] = scale;
                    x += widthOf.charWidth(c) * scale;
                }
                if (w < words.size() - 1) x += widthOf.charWidth(' ') * 0.6f * scale;
            }
            y += rowPitch;
        }
        return out;
    }

    /** 中西文标点判定（词字号压小档用）。 */
    private static boolean isPunctuation(char c) {
        return (c >= 0x2000 && c <= 0x206F) || (c >= 0x3000 && c <= 0x303F)
                || (c >= 0xFF00 && c <= 0xFF65) || PUNCTUATION_CHARS.indexOf(c) >= 0;
    }

    private static long nextLineStartMs(List<LyricLine> lines, int lineIndex) {
        if (lines != null && lineIndex + 1 < lines.size()) {
            LyricLine next = lines.get(lineIndex + 1);
            if (next != null) return next.timestamp;
        }
        LyricLine cur = lines != null && lineIndex >= 0 && lineIndex < lines.size()
                ? lines.get(lineIndex) : null;
        return cur != null ? cur.timestamp + 5000L : 0L;
    }

    private static double clampPitch(double deg) {
        // 夹取：coerceIn(-60f, 30f)
        return Math.max(-60.0, Math.min(30.0, deg));
    }

    /**
     * 每个非空白字符的出现时间（charTimes）：
     * 有逐字歌词用真实时间，没有就把一句平均分给每个词（每词 330ms、最多占行 75%）。
     */
    static long[] charTimesOf(LyricLine line, long nextMs) {
        if (line.hasTimedWords() && !line.words.isEmpty()) {
            // 拆句、标点或空格可能让词表与行文本长度不同，按词表自己的非空白字符数分配。
            LyricLine.Word[] words = line.words.toArray(LyricLine.Word[]::new);
            int count = 0;
            for (LyricLine.Word w : words) {
                if (w != null && w.word != null) count += visibleChars(w.word);
            }
            long[] times = new long[count];
            int offset = 0;
            for (LyricLine.Word w : words) {
                if (w == null || w.word == null) continue;
                long at = Math.max(0L, w.timestamp - line.timestamp);
                // 逐字均摊词时长，首尾字对齐两端；时长下限按非空白字符数计算。
                int chars = visibleChars(w.word);
                long dur = Math.max(80L * Math.max(1, chars), w.duration);
                for (int ci = 0; ci < chars; ci++) {
                    times[offset++] = at + (chars > 1 ? dur * ci / (chars - 1) : 0L);
                }
            }
            return times;
        }
        List<String> toks = splitWords(line.lyric);
        if (toks.isEmpty()) return new long[0];
        long dur = Math.max(300L, nextMs - line.timestamp);
        double span = Math.min(dur * 0.75, toks.size() * 330.0);
        long[] times = new long[textLength(toks)];
        int offset = 0;
        for (int i = 0; i < toks.size(); i++) {
            long at = (long) (span * i / toks.size());
            int end = offset + toks.get(i).length();
            Arrays.fill(times, offset, end, at);
            offset = end;
        }
        return times;
    }

    private static int visibleChars(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) count++;
        }
        return count;
    }

    /** 拆词（splitWords）：英文按空格，中日韩每两个字一组。 */
    static List<String> splitWords(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int cjk = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                if (sb.length() > 0) {
                    out.add(sb.toString());
                    sb.setLength(0);
                }
                cjk = 0;
            } else if (c >= 0x2E80) {
                if (sb.length() > 0 && cjk == 0) {
                    out.add(sb.toString());
                    sb.setLength(0);
                }
                sb.append(c);
                cjk++;
                if (cjk >= 2) {
                    out.add(sb.toString());
                    sb.setLength(0);
                    cjk = 0;
                }
            } else {
                if (cjk > 0) {
                    if (sb.length() > 0) {
                        out.add(sb.toString());
                        sb.setLength(0);
                    }
                    cjk = 0;
                }
                sb.append(c);
            }
        }
        if (sb.length() > 0) out.add(sb.toString());
        return out;
    }

    /** 按原有全角 9px、半角 5px 估宽，累计到最近空格，避免逐字复制和重扫前缀。 */
    static List<String> wrap(String text, float maxWidth) {
        List<String> out = new ArrayList<>();
        int start = 0, lastSpace = -1;
        float width = 0, widthThroughSpace = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            float advance = pixelWidthOfFallback(c);
            width += advance;
            if (c == ' ') {
                lastSpace = i;
                widthThroughSpace = width;
            }
            if (width > maxWidth && i > start) {
                boolean atSpace = lastSpace > start;
                String row = text.substring(start, atSpace ? lastSpace : i).trim();
                if (!row.isEmpty()) out.add(row);
                start = atSpace ? lastSpace + 1 : i;
                width = atSpace ? width - widthThroughSpace : advance;
                lastSpace = -1;
            }
        }
        String tail = text.substring(start).trim();
        if (!tail.isEmpty()) out.add(tail);
        return out;
    }

    // ==================== 帧布局 ====================

    /** 一次世界渲染要画的全部内容。 */
    public static final class Frame {
        public final List<Row> rows;
        public final boolean available;

        Frame(List<Row> rows, boolean available) {
            this.rows = rows;
            this.available = available;
        }
    }

    /**
     * 两句公告牌中心的保护压暗系数：距离 ≥8 格 = 1（不压）、≤3 格 = 0.4
     * （folia PROTECT_FLOOR），中间线性渐入。
     */
    private static float protectDimBetween(SpawnedLine a, SpawnedLine b) {
        double dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z;
        double square = dx * dx + dy * dy + dz * dz;
        if (square >= 64.0) return 1f;
        if (square <= 9.0) return 0.4f;
        double d = Math.sqrt(square);
        float k = (float) Math.max(0.0, Math.min(1.0, (d - 3.0) / 5.0));
        return 0.4f + 0.6f * k;
    }

    /** 绘光交接用的世界缩放快照（同一缩放公式，不修改句位置）。 */
    static double resolveScale(SpawnedLine f, CameraView camera, Params params) {
        double rx = f.x - camera.eyeX();
        double ry = f.y - camera.eyeY();
        double rz = f.z - camera.eyeZ();
        double len = Math.sqrt(rx * rx + ry * ry + rz * rz);
        return PX_TO_WORLD * params.scale() * (len / DISTANCE_NORM);
    }

    /**
     * 由 SpawnedLine 组装渲染行：
     * keep away 硬推、face player 从镜头→歌词方向反算朝向、尺寸随实际距离。
     */
    static Row resolve(SpawnedLine f, CameraView camera, Params params,
                       float alpha, boolean isActive, float lift) {
        return resolveInternal(f, camera, params, alpha, isActive, lift, true, 0, null);
    }

    /** 淡出中的句子用：不推进 keepAway（冻结 spawn 位置，滑开让位不被污染）。 */
    static Row resolveFrozen(SpawnedLine f, CameraView camera, Params params,
                             float alpha, boolean isActive, float lift) {
        return resolveInternal(f, camera, params, alpha, isActive, lift, false, 0, null);
    }

    private static Row resolveInternal(SpawnedLine f, CameraView camera, Params params,
                                       float alpha, boolean isActive, float lift,
                                       boolean allowKeepAway, float shift, List<SpawnedLine> dimmers) {
        double rx = f.x - camera.eyeX();
        double ry = f.y - camera.eyeY();
        double rz = f.z - camera.eyeZ();
        double len = Math.sqrt(rx * rx + ry * ry + rz * rz);

        // keep away：太近就沿方向推回最小距离，位置从此改变。
        // 距离保持开启时跳过 —— 距离由跟随趟的滑锁平滑收敛，这里再硬推会把
        // 平滑锁的中间态瞬间跳掉（观感抽动），且 len 恒 >= 0.6×distance 它本来
        // 也轮不到触发。
        double minD = targetDistanceOf(f, params) * KEEP_AWAY_MIN_RATIO;
        if (allowKeepAway && params.keepAway() && !params.keepDistance()
                && len > 1e-4 && len < minD) {
            double k = minD / len;
            f.x = camera.eyeX() + rx * k;
            f.y = camera.eyeY() + ry * k;
            f.z = camera.eyeZ() + rz * k;
            rx *= k; ry *= k; rz *= k;
            len = minD;
        }

        double yaw;
        double pitch;
        if (params.facePlayer()) {
            yaw = facePlayerYaw(camera);
            pitch = facePlayerPitch(camera);
        } else {
            yaw = f.spawnYawDeg;
            pitch = f.spawnPitchDeg;
        }

        // 尺寸：0.03 × scale × (distance/6.5)
        float scale = (float) (PX_TO_WORLD * params.scale() * (len / DISTANCE_NORM));

        double y = f.y + lift;
        if (shift != 0) y += (pitch < camera.pitchDeg() ? -shift : shift) * scale;
        // 在避让后的实际位置上算保护压暗。先确定最终姿态，再构造一次不可变行快照。
        float dim = 1f;
        if (dimmers != null) {
            for (int i = 0; i < dimmers.size(); i++) {
                SpawnedLine other = dimmers.get(i);
                if (!other.huiguangLinger) dim = Math.min(dim, protectDimBetween(other, f));
            }
            if (!(dim < .999f)) dim = 1f;
        }
        return new Row(f, f.x, y, f.z,
                camera.eyeX(), camera.eyeY(), camera.eyeZ(),
                yaw, pitch, scale, alpha * dim, lift, isActive, dim);
    }

    // ==================== 逐字形布局（drawAnimated 的精化版） ====================

    /** 入场动画时长（ms）：淡入 + 上浮 + 回弹共用这一条时间轴。 */
    private static final float ENTER_MS = 320f;
    /** 入场上浮距离（设计像素）：从下方 8px 处落位，比旧 5px 更有「飞入」感。 */
    private static final float ENTER_LIFT_PX = 8f;
    /** 入场回弹的过冲幅度（ease-out-back，c1=1.70158 的标准曲线）。 */
    private static final float ENTER_BACK = 1.70158f;
    /** 出场逐字级联的窗口（ms）：行开始淡出后，先唱的字先走。 */
    private static final float EXIT_STAGGER_MS = 220f;
    /** 出场缩小下限：字缩到 0.85 再随行 alpha 一起消失。 */
    private static final float EXIT_SCALE_MIN = 0.85f;
    /** 翻译副行字形相位键基值：负空间与主字（0..N）完全隔离，抖动/级联互不影响。 */
    private static final int TRANSLATION_KEY_BASE = -1_000_000;
    /** 翻译副行显示档：关。 */
    public static final int TRANSLATION_OFF = 0;
    /** 翻译副行显示档：整行随主句进度淡入（无逐字点亮）。 */
    public static final int TRANSLATION_FADE = 1;
    /** 翻译副行显示档：逐字点亮 + 唱到弹出（扫光按主行演唱进度同步推进）。 */
    public static final int TRANSLATION_KARAOKE = 2;

    /** ease-out-back：先过冲再落回，比 smoothstep 多一分弹性与华丽感。 */
    private static float easeOutBack(float t) {
        // c3 = c1 + 1
        float u = t - 1f;
        return 1f + (ENTER_BACK + 1f) * u * u * u + ENTER_BACK * u * u;
    }

    /**
     * 构建一句的字形布局与动画状态。
     *
     * <h2>入场（每个字一条 ENTER_MS 时间轴）</h2>
     * <ul>
     *   <li>相位：有逐字轴时用逐字时刻（词被唱到的瞬间起舞），否则按字序均分
     *       reveal 窗口，再叠 ±20ms 的 seededJitter 抖动 —— 群像错落，不像阅兵；</li>
     *   <li>位置：从下方 {@link #ENTER_LIFT_PX}px 处按 ease-out-back 落位
     *       （过冲 2px 再回落），alpha 前 60% 时间用 smoothstep 亮起来；</li>
     *   <li>缩放：0.6 → 1 的 ease-out-back（字从「远处飞来」），落到 1 后由
     *       word pop 的回弹接管（有逐字轴时）。</li>
     * </ul>
     *
     * <h2>出场（整行淡出 0.4s 的精化）</h2>
     * 行 alpha 统一淡出的同时，每个字按自身序号级联提前退场（先唱的先走，
     * 窗口 {@link #EXIT_STAGGER_MS}），并缩到 {@link #EXIT_SCALE_MIN} ——
     * 行的消失变成一串涟漪而不是一整块突然熄灭。
     *
     * <p>坐标以平面中心为原点、单位是文字像素（渲染层乘 scale 进世界）。
     * pop 语义：恒生效的弹性缩放系数，宿主绕字中心应用。</p>
     *
     * @param pixelWidthOf 单行像素宽（与绘制通道同源）
     * @param exiting      该行正在整行淡出（出场级联只在这一态生效；
     *                     恢复播放的整行淡入 alphaMul 同样 <1,不能误触发退场）
     * @param cadenza      心象动效模式（现代化引擎的可选开关）：整行分块、按块的
     *                     出入场动画/呼吸/墨色画（见 {@link CadenzaMotion}），
     *                     简洁模式的落位飞入与出场级联在该模式下不参与
     */
    public static LyricGlyphs buildGlyphs(SpawnedLine f, long songNowMs, float alphaMul,
                                          boolean wordPop, boolean exiting, PixelWidthOf pixelWidthOf,
                                          boolean cadenza) {
        return buildGlyphsInternal(f, songNowMs, alphaMul, wordPop, exiting, pixelWidthOf,
                cadenza, false, false, null, null, null);
    }

    public static LyricGlyphs buildGlyphs(SpawnedLine f, long songNowMs, float alphaMul,
                                          boolean wordPop, boolean exiting, PixelWidthOf pixelWidthOf,
                                          boolean cadenza, boolean huiguang, int[] keywordMatch) {
        return buildGlyphsInternal(f, songNowMs, alphaMul, wordPop, exiting, pixelWidthOf,
                cadenza, huiguang, false, keywordMatch, null, null);
    }

    public static LyricGlyphs buildGlyphs(SpawnedLine f, long songNowMs, float alphaMul,
                                          boolean wordPop, boolean exiting, PixelWidthOf pixelWidthOf,
                                          boolean cadenza, boolean huiguang, int[] keywordMatch,
                                          int[] gradientLut) {
        return buildGlyphsInternal(f, songNowMs, alphaMul, wordPop, exiting, pixelWidthOf,
                cadenza, huiguang, false, keywordMatch, gradientLut, null);
    }

    static LyricGlyphs buildGlyphsForRender(SpawnedLine f, long songNowMs, float alphaMul,
                                            boolean wordPop, boolean exiting, PixelWidthOf pixelWidthOf,
                                            boolean cadenza, boolean huiguang, int[] keywordMatch,
                                            int[] gradientLut) {
        return buildGlyphsForRender(f, songNowMs, alphaMul, wordPop, exiting, pixelWidthOf,
                cadenza, huiguang, false, keywordMatch, gradientLut);
    }

    static LyricGlyphs buildGlyphsForRender(SpawnedLine f, long songNowMs, float alphaMul,
                                            boolean wordPop, boolean exiting, PixelWidthOf pixelWidthOf,
                                            boolean cadenza, boolean huiguang, boolean sonnet,
                                            int[] keywordMatch, int[] gradientLut) {
        LyricGlyphs reuse = LyricGlyphs.RENDER_SCRATCH;
        // 像素字体由宿主动态量宽，只有带字体代际的现代字体可以直接复用。
        if (pixelWidthOf != f.textMetrics || f.textMetrics == null) {
            return buildGlyphsInternal(f, songNowMs, alphaMul, wordPop, exiting, pixelWidthOf,
                    cadenza, huiguang, sonnet, keywordMatch, gradientLut, reuse);
        }
        LineGeometry geometry = f.textMetrics.geometry(f);
        // 换句时新旧两行交替提交。只在稳定度量的生命周期内分开保存姿态。
        reuse = geometry.scratch;
        long elapsedMs = songNowMs - f.startMs;
        int flags = (wordPop ? 1 : 0) | (exiting ? 2 : 0) | (cadenza ? 4 : 0)
                | (huiguang ? 8 : 0) | (sonnet ? 16 : 0) | (huiguang && exiting && f.huiguangLinger ? 32 : 0);
        if (reuse.lastGeometry == geometry && (!huiguang || f.huiguangEntry != null)
                && reuse.lastFlags == flags && reuse.lastAlpha == alphaMul
                && reuse.lastKeywords == keywordMatch && reuse.lastGradient == gradientLut
                && (elapsedMs == reuse.huiguangElapsedMs
                || (!cadenza && !huiguang && !sonnet && elapsedMs >= geometry.settledAt
                    && reuse.huiguangElapsedMs >= geometry.settledAt))) {
            reuse.huiguangElapsedMs = elapsedMs;
            return reuse;
        }
        buildGlyphsInternal(f, songNowMs, alphaMul, wordPop, exiting, pixelWidthOf,
                cadenza, huiguang, sonnet, keywordMatch, gradientLut, reuse);
        reuse.lastGeometry = geometry;
        reuse.lastFlags = flags;
        reuse.lastAlpha = alphaMul;
        reuse.lastKeywords = keywordMatch;
        reuse.lastGradient = gradientLut;
        return reuse;
    }

    private static LyricGlyphs buildGlyphsInternal(SpawnedLine f, long songNowMs, float alphaMul,
                                                   boolean wordPop, boolean exiting,
                                                   PixelWidthOf pixelWidthOf, boolean cadenza,
                                                   boolean huiguang, boolean sonnet, int[] keywordMatch,
                                                   int[] gradientLut, LyricGlyphs reuse) {
        List<String> lines = f.lines;
        long elapsedMs = songNowMs - f.startMs;
        sonnet = sonnet && !huiguang;
        cadenza = cadenza && !huiguang && !sonnet;
        // 逐字点亮按词轴推进，wordPop 只控制回弹。
        boolean flashMode = f.charTimes != null && f.charTimes.length > 0;
        boolean lingerFade = huiguang && exiting && f.huiguangLinger;
        // 只有带宿主、字体世代的度量才能跨帧保存。原版动态量宽仍逐帧读取。
        LineGeometry geometry = pixelWidthOf == f.textMetrics && f.textMetrics != null
                ? f.textMetrics.geometry(f) : null;
        int total = geometry == null ? textLength(lines) : geometry.advances.length;
        int seed = geometry == null ? lines.hashCode() : geometry.seed;

        // 心象分块与词云布局：都是行的纯函数，缓存于句身（量宽变化时布局重建）。
        // 分块按「时刻变化」切词，行界即块界；布局把块
        // 散布到「行的文字像素平面」上（心象 assignAnchors/place 一比一），放不下时
        // 舞台横向扩张 —— 3D 公告牌没有 2D 视口裁剪，扩舞台就是让牌子更宽。
        List<CadenzaMotion.Token> cadenzaTokens = null;
        // 三种动效互斥。现代字体的排版宽度与逐字 advance 同时失效，动态量宽仍按帧求和。
        float layoutWidth = geometry == null ? 0f : geometry.totalWidth;
        if (geometry == null && (cadenza || huiguang || sonnet)) {
            for (String line : lines) layoutWidth += pixelWidthOf.widthOf(line);
        }
        if (cadenza) {
            prepareCadenza(f, pixelWidthOf, layoutWidth);
            cadenzaTokens = f.cadenzaTokens;
        }
        SonnetMotion.Layout sonnetLayout = null;
        if (sonnet) {
            if (f.sonnetLayout == null || Math.abs(f.sonnetLayoutWidth - layoutWidth) > 1.0f) {
                f.sonnetLayout = SonnetMotion.layout(buildLineTokens(lines, f.charTimes),
                        c -> pixelWidthOf.charWidth(c), WRAP_WIDTH, LINE_H * 6f, LINE_H, seed);
                f.sonnetLayoutWidth = layoutWidth;
            }
            sonnetLayout = f.sonnetLayout;
        }
        int cadenzaIndex = 0;
        CadenzaMotion.Token block = null;
        float inBlockX = 0f, blockAlpha = 0f, blockGlow = 0f;
        int blockColor = 0;
        int sonnetIndex = 0;
        int lastSonnetSlot = -1;
        float sonnetTokenCursor = 0f;

        if (huiguang) prepareFlights(f, pixelWidthOf, seed, total, layoutWidth);

        LyricGlyphs out;
        if (reuse == null) {
            out = new LyricGlyphs(seed, lines.size() * LINE_H);
        } else {
            reuse.begin(seed, lines.size() * LINE_H);
            out = reuse;
        }
        // 两种 pose() 都在每次求值前 reset，最终字形仅保留各字段的值。
        if (cadenza && out.cadenzaPose == null) out.cadenzaPose = new CadenzaMotion.Pose();
        if (sonnet && out.sonnetPose == null) out.sonnetPose = new SonnetMotion.Pose();
        CadenzaMotion.Pose cadenzaPose = out.cadenzaPose;
        SonnetMotion.Pose sonnetPose = out.sonnetPose;
        out.huiguangElapsedMs = elapsedMs;
        if (huiguang) {
            out.huiguangLayout = f.huiguangLayoutCache;
            out.huiguangLayoutScales = f.huiguangLayoutScalesCache;
            out.huiguangBursts = f.huiguangBursts;
            // 字形与拖尾共用同一次绕行求值，输出只保留标量，不持有临时数组。
            float orbitPhase = geometry == null ? orbitPhase(seed) : geometry.orbitPhase;
            float t = elapsedMs / 1000f;
            HuiguangMotion.lineOrbitInto(t, LYRIC_SIZE, orbitPhase, LINE_ORBIT_SCRATCH);
            out.huiguangDriftX = LINE_ORBIT_SCRATCH[0];
            out.huiguangDriftY = LINE_ORBIT_SCRATCH[1];
            out.huiguangLineScale = 1f + 0.025f * (float) Math.sin(t * 0.43f + orbitPhase);
            out.huiguangLineSwayDeg = (float) Math.toDegrees(
                    0.03f * (float) Math.sin(t * 0.23f + orbitPhase * 0.7f));
        }
        float y = -(lines.size() * LINE_H) / 2f;
        int k = 0;      // 字形下标（含空白）
        int nonWhitespace = 0; // 逐字时刻、关键词、飞行和词块共用，不随是否有逐字轴变化。
        if (huiguang && geometry != null) {
            var plan = geometry.flights;
            if (plan == null || plan.entry != f.huiguangEntry || plan.layout != f.huiguangLayoutCache)
                geometry.flights = plan = new FlightPlan(f, geometry, flashMode);
            for (int i = 0; i < plan.count; i++) {
                int unit = plan.indices[i];
                appendFlyingGlyph(out, f, elapsedMs, alphaMul, keywordMatch, gradientLut,
                        plan.chars[i], unit, i, geometry.appearAt[unit], geometry.advances[unit],
                        plan.positions[i], plan.starts[i], plan.windows[i], plan.decayStarts[i], plan.landings[i]);
            }
            k = total;
            y = plan.bottom;
        } else for (int row = 0; row < lines.size(); row++) {
            String line = lines.get(row);
            float w = geometry == null ? pixelWidthOf.widthOf(line) : geometry.widths[row];
            float x = -w / 2f;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                float advance = geometry == null ? pixelWidthOf.charWidth(c) : geometry.advances[k];
                if (!Character.isWhitespace(c)) {
                    int charIndex = nonWhitespace++;
                    float appearAt = geometry == null
                            ? appearance(f, charIndex, k, total, seed) : geometry.appearAt[k];

                    if (huiguang) {
                        var flight = f.huiguangEntry[charIndex];
                        float start = flashMode ? f.charTimes[Math.min(charIndex, f.charTimes.length - 1)] : appearAt;
                        appendFlyingGlyph(out, f, elapsedMs, alphaMul, keywordMatch, gradientLut,
                                c, k, charIndex, appearAt, advance, layoutPosition(f.huiguangLayoutCache[4 * charIndex], w),
                                start, flashMode ? HuiguangMotion.lightWindow(f.charTimes, charIndex, start)
                                        : HuiguangMotion.LIGHT_UP_MS,
                                (appearAt + flight.decayDelayMs) / 1000f,
                                (flight.delay + flight.duration) * HuiguangMotion.ENTRY_WINDOW_MS);
                        x += advance;
                        k++;
                        continue;
                    }

                    if (sonnet) {
                        while (sonnetLayout != null && sonnetIndex < sonnetLayout.slots.size()) {
                            SonnetMotion.Slot current = sonnetLayout.slots.get(sonnetIndex);
                            if (charIndex < current.token.charOffset + current.token.charCount) break;
                            sonnetIndex++;
                            lastSonnetSlot = -1;
                            sonnetTokenCursor = 0f;
                        }
                        SonnetMotion.Slot slot = sonnetLayout != null
                                && sonnetIndex < sonnetLayout.slots.size()
                                ? sonnetLayout.slots.get(sonnetIndex) : null;
                        if (slot != null && charIndex >= slot.token.charOffset) {
                            if (lastSonnetSlot != slot.index) {
                                lastSonnetSlot = slot.index;
                                sonnetTokenCursor = 0f;
                            }
                            int localChar = charIndex - slot.token.charOffset;
                            float charWidth = advance;
                            float gx;
                            float gy;
                            if (slot.vertical) {
                                gx = slot.x - charWidth * slot.fontScale * 0.5f;
                                gy = slot.y - slot.height * 0.5f
                                        + localChar * LINE_H * 0.88f * slot.fontScale;
                            } else {
                                gx = slot.x - slot.width * 0.5f + sonnetTokenCursor * slot.fontScale;
                                gy = slot.y - LYRIC_SIZE * slot.fontScale * 0.5f;
                            }
                            SonnetMotion.pose(slot, localChar, elapsedMs, appearAt,
                                    alphaMul, exiting, sonnetPose);
                            if (sonnetPose.alpha > 0.02f) {
                                LyricGlyph g = out.addGlyph(c, gx, gy, sonnetPose.alpha, k,
                                        slot.fontScale * sonnetPose.scale);
                                g.setColorPosition(x, w, gradientLut);
                                g.rot = sonnetPose.rotation + slot.rotation;
                                g.dx = sonnetPose.dx;
                                g.dy = sonnetPose.dy;
                                g.sonnetHero = slot.hero;
                                g.sonnetSemiHero = slot.semiHero;
                                g.sonnetActive = sonnetPose.active;
                                g.sonnetEchoAlpha = sonnetPose.echoAlpha;
                                g.sonnetEchoDx = sonnetPose.echoDx;
                                g.sonnetEchoDy = sonnetPose.echoDy;
                                g.sonnetTrailAlpha = sonnetPose.trailAlpha;
                                g.sonnetTrailOwner = sonnetPose.trailOwner;
                                g.sonnetSpark = sonnetPose.spark;
                                g.sonnetGlow = sonnetPose.glowMul;
                                g.sonnetDecorationOwner = sonnetPose.decorationOwner;
                                g.sonnetGuideAlpha = sonnetPose.guideAlpha;
                                g.sonnetGuideProgress = sonnetPose.guideProgress;
                                g.sonnetDecorX = slot.x;
                                g.sonnetDecorY = slot.y;
                                g.sonnetDecorWidth = slot.width * sonnetPose.scale;
                                g.sonnetDecorHeight = slot.height * sonnetPose.scale;
                                g.sonnetDecorDirection = slot.direction;
                                out.addAppearAt(appearAt);
                            }
                            sonnetTokenCursor += charWidth;
                        } else {
                            float progress = (elapsedMs - appearAt) / ENTER_MS;
                            if (progress > 0f) {
                                float alpha = (float) clamp01(progress / 0.6f) * alphaMul;
                                if (alpha > 0.02f) {
                                    LyricGlyph g = out.addGlyph(c, x, y, alpha, k, 1f);
                                    g.setColorPosition(x, w, gradientLut);
                                    out.addAppearAt(appearAt);
                                }
                            }
                        }
                        x += advance;
                        k++;
                        continue;
                    }

                    if (cadenza) {
                        // 分块按非空白字符连续排列。每帧每块只求一次姿态，块内偏移从零开始。
                        if (block == null || charIndex >= block.charOffset + block.charCount) {
                            block = cadenzaTokens.get(cadenzaIndex++);
                            inBlockX = 0f;
                            CadenzaMotion.pose(block, cadenzaPose, elapsedMs, alphaMul, exiting, LYRIC_SIZE);
                            blockAlpha = (float) (cadenzaPose.enterAlpha * (1.0 - cadenzaPose.exitAlpha)) * alphaMul;
                            blockColor = CadenzaMotion.tokenColor(block, f.cadenzaHero, line.hashCode(), TEXT_RGB);
                            blockGlow = (float) CadenzaMotion.glowPulse(block, elapsedMs);
                        }
                        if (blockAlpha > 0.02f) {
                            float gx = (float) (block.homeX - block.width * .5) + inBlockX;
                            float gy = y + (float) block.homeY;
                            LyricGlyph g = out.addGlyph(c, gx, gy, blockAlpha, k, (float) cadenzaPose.scale);
                            g.setColorPosition(x, w, gradientLut);
                            g.rot = (float) cadenzaPose.rotation;
                            g.dx = (float) cadenzaPose.dx;
                            g.dy = (float) cadenzaPose.dy;
                            g.tokenRgb = blockColor;
                            g.cadenzaGlow = blockGlow;
                            g.tokenActive = block.endMs > block.startMs
                                    && elapsedMs >= block.startMs && elapsedMs <= block.endMs;
                            out.addAppearAt(appearAt);
                        }
                        inBlockX += advance;
                        x += advance;
                        k++;
                        continue;
                    }

                    float enterT = (elapsedMs - appearAt) / ENTER_MS;

                    if (enterT > 0f) {
                        // ---- 入场曲线 ----
                        float landed = (float) clamp01(enterT);                       // 0..1 时间进度
                        float back = easeOutBack(landed);                             // 过冲再回落的位置/缩放曲线
                        float fadeT = (float) clamp01(enterT / 0.6f);                 // alpha 用前 60% 时间
                        float fade = fadeT * fadeT * (3f - 2f * fadeT);               // smoothstep

                        // 位置：从下 8px 落位（ease-out-back 过冲 2px 再回来）
                        float gy = y + (1f - back) * ENTER_LIFT_PX;
                        // 缩放：0.6 → 过冲 1.06 → 1.0
                        float scale = 0.6f + 0.4f * back;
                        // word pop（有逐字轴时）：入场完成后由唱到时刻的回弹接管。
                        // 弹跳仍归 wordPop 开关门控（与逐字点亮解耦 —— 那是有轴
                        // 即启用；这里尊重用户的弹跳开关，关了就不弹）
                        if (flashMode && wordPop) {
                            float popT = (elapsedMs - appearAt) / 160f;
                            float back01 = (float) clamp01(1f - popT);
                            scale *= 1f + 0.55f * back01 * back01;
                        }
                        float a = fade * alphaMul;
                        if (a > 0.02f) {
                            LyricGlyph g = out.addGlyph(c, x, gy, a, k, scale);
                            g.setColorPosition(x, w, gradientLut);
                            out.addAppearAt(appearAt);
                        }
                    }
                }
                x += advance;
                k++;
            }
            y += LINE_H;
        }

        if (!cadenza && !sonnet && f.translationLines != null) {
            appendTranslation(out, f, elapsedMs, alphaMul, wordPop, huiguang, pixelWidthOf, gradientLut, k, y, geometry);
        }

        // ---- 出场级联：行 alpha 已经是统一淡出系数（alphaMul），
        //      这里按「真实出现序」把退场提前量摊进 EXIT_STAGGER_MS —— 先唱的字先走。
        //      出现序不是排版序 k：逐字歌词（flashMode）的时间戳可能非单调（副歌重叠），
        //      级联必须按每字自己的 appearAt 归一，否则退场顺序和演唱顺序会拧着。
        //      心象模式不走级联（块自己的退场动画接手）。
        if (!cadenza && !lingerFade && exiting && alphaMul < 1f
                && out.size() > 0 && out.appearAtSize() > 0) {
            float first = out.appearAt(0);
            float last = out.appearAt(out.appearAtSize() - 1);
            float span = Math.max(1f, last - first);
            for (int i = 0; i < out.size(); i++) {
                LyricGlyph g = out.glyphs.get(i);
                // 出现序归一 0..1 → 级联延迟 0..EXIT_STAGGER_MS
                float stagger = (out.appearAt(i) - first) / span * EXIT_STAGGER_MS;
                float exitT = (1f - alphaMul) * (FADE_SECONDS * 1000f) - stagger;
                if (exitT > 0f) {
                    float exitFade = (float) clamp01(1f - exitT / (FADE_SECONDS * 1000f * 0.75f));
                    g.alpha *= exitFade * exitFade * (3f - 2f * exitFade);
                    // 退场缩小：向 EXIT_SCALE_MIN 收拢（乘在 pop 上，宿主同一入口）
                    float exitShrink = EXIT_SCALE_MIN + (1f - EXIT_SCALE_MIN) * exitFade;
                    g.pop *= exitShrink;
                }
            }
        }
        return out;
    }

    private static void prepareCadenza(SpawnedLine f, PixelWidthOf widths, float layoutWidth) {
        if (f.cadenzaTokens != null && Math.abs(f.cadenzaLayoutWidth - layoutWidth) <= 1f) return;
        List<CadenzaMotion.Token> tokens = buildLineTokens(f.lines, f.charTimes);
        f.cadenzaHero = heroIndexOf(tokens);
        f.cadenzaStage = CadenzaMotion.layout(tokens, widths::charWidth, LINE_H, Math.max(layoutWidth, 1.0));
        f.cadenzaTokens = tokens;
        f.cadenzaLayoutWidth = layoutWidth;
    }

    private static void prepareHuiguangLayout(SpawnedLine f, PixelWidthOf widths, int seed, float layoutWidth) {
        if (f.huiguangLayoutCache != null && Math.abs(f.huiguangEntryLayoutWidth - layoutWidth) <= 1f) return;
        f.huiguangLayoutCache = huiguangLayoutChars(f.lines, widths, seed);
        f.huiguangLayoutScalesCache = new float[f.huiguangLayoutCache.length / 4];
        for (int i = 0; i < f.huiguangLayoutScalesCache.length; i++) {
            f.huiguangLayoutScalesCache[i] = f.huiguangLayoutCache[i * 4 + 3];
        }
        f.huiguangEntryLayoutWidth = layoutWidth;
        f.huiguangEntry = null;
    }

    /** 只有飞行起点需要等到交接时采集，两个终点布局都可以复用。 */
    private static void prepareFlights(SpawnedLine f, PixelWidthOf pixelWidthOf, int seed, int total,
                                       float layoutWidth) {
        List<String> lines = f.lines;
        prepareHuiguangLayout(f, pixelWidthOf, seed, layoutWidth);
        float[] huiguangLayout = f.huiguangLayoutCache;
        if (f.huiguangEntry == null) {
            // layout 缓存已在上文按同一守卫刷新，直接用
            // 每句必有飞行：有交接几何 → 从上一句对应字的位置飞来（重排）；
            // 无几何（首句/seek）或投影退化 → 从四周散点聚合飞入（folia gather
            // 的加强版：gather 也拖径迹）。量宽漂移才重建，fading 句消费缓存。
            int cap = Math.max(1, total);
            HuiguangMotion.Flight[] flights = new HuiguangMotion.Flight[cap];
            int kk = 0, textIndex = 0;
            // 上一句只排一次，随后按非空白字符序投影起飞点。
            SpawnedLine prev = f.huiguangPrev;
            float[] prevLayout = null;
            if (prev != null && f.huiguangOwnGeo != null
                    && Math.abs(f.huiguangOwnGeo.scale) >= 1e-5f && f.huiguangPrevGeo != null) {
                boolean sameMetrics = pixelWidthOf == f.textMetrics && f.textMetricsOwner != null
                        && prev.textMetricsOwner == f.textMetricsOwner && prev.textMetricsGeneration == f.textMetricsGeneration;
                prevLayout = sameMetrics && prev.huiguangLayoutCache != null ? prev.huiguangLayoutCache
                        : huiguangLayoutChars(prev.lines, pixelWidthOf, prev.lines.hashCode());
            }
            char[] prevChars = prevLayout == null ? null : nonWsChars(prev.lines);
            float[] point = prevLayout == null ? null : new float[2];
            for (String line : lines) {
                for (int i = 0; i < line.length(); i++, textIndex++) {
                    char c = line.charAt(i);
                    if (!Character.isWhitespace(c)) {
                        // 落点：本句排版的字心。控制点/终点都是「字心」口径 ——
                        // drawSmoothGlyph 的姿态四量 (dx,dy) 是字顶坐标的平移量、
                        // 绕字中心应用；落位后转换：顶点 = 字心 − 半宽/半高。
                        float cScale = huiguangLayout[kk * 4 + 3];
                        float tx = huiguangLayout[kk * 4]
                                + pixelWidthOf.charWidth(c) * cScale * 0.5f;
                        float ty = huiguangLayout[kk * 4 + 1] + LYRIC_SIZE * 0.5f;
                        float fx, fy;
                        if (point != null) {
                            projectFromPrev(f, kk, pixelWidthOf, prevLayout, prevChars, point);
                            fx = point[0];
                            fy = point[1];
                        } else {
                            // 首句或投影退化时，从落点周围的确定性散点飞入。
                            float ang = seededJitter(kk, 0L, 59, seed) * 2f * (float) Math.PI;
                            float rad = (1.2f + (seededJitter(kk, 0L, 61, seed) + 1f) * 0.5f) * LYRIC_SIZE;
                            fx = tx + (float) Math.cos(ang) * rad;
                            fy = ty + (float) Math.sin(ang) * rad;
                        }
                        flights[kk] = HuiguangMotion.flight(kk, seed,
                                fx, fy, tx, ty, LYRIC_SIZE, false);
                        flights[kk].prepareDecay(textIndex, seed);
                        kk++;
                    }
                }
            }
            f.huiguangEntry = flights;
        }
    }

    private static void appendFlyingGlyph(LyricGlyphs out, SpawnedLine f, long elapsedMs, float alphaMul,
                                          int[] keywordMatch, int[] gradientLut,
                                          char c, int k, int charIndex, float appearAt, float advance,
                                          float position, float lightStart, float lightWindow,
                                          float decayStart, float landingAt) {
        HuiguangMotion.Flight fl = f.huiguangEntry[charIndex];
        float[] huiguangLayout = f.huiguangLayoutCache;
        int offset = charIndex * 4;
        float layoutX = huiguangLayout[offset];
        float layoutY = huiguangLayout[offset + 1];
        float layoutRot = huiguangLayout[offset + 2];
        float layoutScale = huiguangLayout[offset + 3];
        // 字形落位后拖尾仍有收拢时间，确保最后一笔不被截断。
        boolean flying = fl.valid
                && elapsedMs <= HuiguangMotion.ENTRY_WINDOW_MS
                        + HuiguangMotion.TRACK_TIME_S * 1000f;
        float gx = layoutX;
        float gy = layoutY;
        float rot = layoutRot;
        float scale = layoutScale;
        if (flying) {
            // 逐字贝塞尔飞行（含甩出弧线与途中自旋）—— folia poseAt 同构。
            // 曲线全程是「字心」口径（构建侧起止点都取字心），而 g.x/g.y
            // 与姿态四量 dx/dy 是「字顶」口径 —— 落位时把字心换回字顶。
            float[] ps = HUIGUANG_POSE;
            HuiguangMotion.poseAt(fl, elapsedMs, HuiguangMotion.ENTRY_WINDOW_MS, ps);
            gx = ps[0] - advance * layoutScale * 0.5f;
            gy = ps[1] - LYRIC_SIZE * 0.5f;
            rot = layoutRot + (float) Math.toDegrees(ps[2]);
            scale = (1f - HuiguangMotion.FLIGHT_SHRINK * ps[3]) * layoutScale;
        }
        // ---- 永不停止的微动（folia 漂移/绕行/呼吸/崩解的 3D 版）----
        float elapsedSec = elapsedMs / 1000f;
        float breathPhase = fl.wobblePhase;
        float[] breath = BREATH_SCRATCH;
        HuiguangMotion.glyphBreathInto(elapsedSec, LYRIC_SIZE, breathPhase, breath);
        gx += out.huiguangDriftX + breath[0];
        gy += out.huiguangDriftY + breath[1];
        // 崩解：点亮 delay 秒后沿各自方向缓慢漂离（多数向上）、
        // 可见自转（folia rotation += spin×amount×0.18 的度数口径）
        // 逐字速度倍率（folia drift.speed 0.6~1.5）——散开有快有慢
        float litAgeSec = elapsedSec - decayStart;
        float decay = HuiguangMotion.decayAmount(litAgeSec) * fl.decaySpeed;
        if (decay > 0.001f) {
            gx += fl.decayX * decay * LYRIC_SIZE;
            gy += fl.decayY * decay * LYRIC_SIZE;
            rot += (float) Math.toDegrees(fl.decaySpin * decay * 0.18f);
        }
        // 行级呼吸缩放/摇摆：整句统一脉动（folia 整行脉动一比一）
        scale *= out.huiguangLineScale;
        rot += out.huiguangLineSwayDeg;
        // 点亮：卡拉OK渐变（无逐字轴时按均分时刻同款渐变）；
        // 未唱 = 冷色半亮（渲染层走暗色烘焙档），已唱 = 暖白满亮。
        float lit = HuiguangMotion.smooth01((elapsedMs - lightStart) / lightWindow);
        // 四芒闪点包络（folia flashEnvelope）：点亮瞬间爆一下再指数衰减。
        // 出场增强：转正句的逐字飞行落位也爆一下（先唱到才点亮 ——
        // 落位闪与点亮闪共用包络，取较大者，出场更有节奏感）
        float flash = HuiguangMotion.flashEnvelope(elapsedMs - appearAt);
        if (fl.valid) {
            float landingAge = elapsedMs - landingAt;
            if (landingAge > 0f && elapsedMs < appearAt) {
                float landingFlash = HuiguangMotion.flashEnvelope(landingAge);
                flash = Math.max(flash, landingFlash * 0.8f);
            }
        }
        // 回拖到淡出句的起点之前时保留整行亮度。
        float enterFade;
        if (elapsedMs < 0f) {
            enterFade = 1f;
        } else {
            enterFade = Math.max(HuiguangMotion.UNLIT_ALPHA,
                    HuiguangMotion.smooth01((elapsedMs - appearAt) / CHAR_FADE_MS + 0.35f));
        }
        // 飞行加亮（folia revealed += flying×0.4）：字在空中比落定后亮
        float flyingGlow = flying ? HUIGUANG_POSE[3] * 0.45f : 0f;
        float a = Math.max(enterFade, flyingGlow) * alphaMul;
        if (a > 0.02f) {
            LyricGlyph g = out.addGlyph(c, gx, gy, a, k, scale);
            g.rot = rot;
            g.setColorPosition(position, gradientLut);
            g.huiguangLit = lit;
            g.huiguangFlash = flash;
            g.trailShiftX = out.huiguangDriftX + breath[0];
            g.trailShiftY = out.huiguangDriftY + breath[1];
            g.flyingWhite = flying && HuiguangMotion.flyingWhite(flyingGlow);
            g.keywordRgb = gradientLut == null && keywordMatch != null && charIndex < keywordMatch.length
                    ? keywordMatch[charIndex] : 0;
            out.addAppearAt(appearAt);
            out.huiguangFlights.add(flying ? fl : null);
        }
    }

    private static void appendTranslation(LyricGlyphs out, SpawnedLine f, long elapsedMs, float alphaMul,
                                          boolean wordPop, boolean huiguang, PixelWidthOf pixelWidthOf,
                                          int[] gradientLut, int k, float y, LineGeometry geometry) {
        // 整行淡入档的淡入曲线：用主行真实演唱进度 —— 有逐字轴时以主轴末字
        // 时刻为准（revealMs 是 chars×55ms 的估算，与真实演唱进度无关，
        // 有轴歌在 33% 进度就全亮）；无轴歌维持 revealMs 口径。
        float secFadeBase = 1f;
        if (f.charTimes != null && f.charTimes.length > 0
                && f.charTimes[f.charTimes.length - 1] > 0) {
            secFadeBase = (float) clamp01((double) elapsedMs
                    / f.charTimes[f.charTimes.length - 1]);
        } else if (f.revealMs > 0) {
            secFadeBase = (float) clamp01((double) elapsedMs / f.revealMs);
        }
        float secAlphaMul = alphaMul * 0.95f * (0.5f + 0.5f * secFadeBase);
        if (!(secAlphaMul > .02f)) return;
        float ty = y + LINE_H * TRANSLATION_GAP_LINES;
        int key = TRANSLATION_KEY_BASE + k;
        if (geometry != null) {
            TranslationLayout layout = geometry.translation;
            if (layout == null) geometry.translation = layout = new TranslationLayout(f, pixelWidthOf);
            int index = 0;
            for (int end : layout.ends) {
                for (; index < end; index++) {
                    if (layout.ordered && elapsedMs <= layout.start[index]) return;
                    appendTranslatedGlyph(out, f, elapsedMs, alphaMul, secAlphaMul, wordPop, huiguang, gradientLut,
                            key + index, layout.chars[index], layout.left[index], ty, layout.position[index],
                            layout.start[index], layout.window[index]);
                }
                ty += LINE_H;
            }
            return;
        }
        // The pixel font has no generation counter. Continue measuring its live advances.
        int index = 0;
        for (String text : f.translationLines) {
            float width = pixelWidthOf.widthOf(text), tx = -width / 2f;
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (!Character.isWhitespace(ch)) {
                    int ti = f.transKaraokeMode ? Math.min(index, f.translationCharTimes.length - 1) : -1;
                    float start = ti < 0 ? 0 : f.translationCharTimes[ti];
                    appendTranslatedGlyph(out, f, elapsedMs, alphaMul, secAlphaMul, wordPop, huiguang, gradientLut,
                            key + index, ch, tx, ty, layoutPosition(tx, width), start, lightWindow(f, ti, start));
                    index++;
                }
                tx += pixelWidthOf.charWidth(ch);
            }
            ty += LINE_H;
        }
    }

    private static float lightWindow(SpawnedLine f, int ti, float start) {
        return ti >= 0 && ti + 1 < f.translationCharTimes.length
                ? Math.max(HuiguangMotion.LIGHT_UP_MS, f.translationCharTimes[ti + 1] - start)
                : HuiguangMotion.LIGHT_UP_MS;
    }

    private static void appendTranslatedGlyph(LyricGlyphs out, SpawnedLine line, long elapsed, float alpha,
                                               float rowAlpha, boolean wordPop, boolean huiguang, int[] lut,
                                               int key, char ch, float x, float y, float position, float start,
                                               float window) {
        if (!line.transKaraokeMode) {
            out.addGlyph(ch, x, y, rowAlpha, key, .72f).setColorPosition(position, lut);
            out.addAppearAt(0f);
            if (huiguang) out.huiguangFlights.add(null);
            return;
        }
        float age = elapsed - start;
        if (age <= 0f) return;
        float lit = age >= window ? 1f : HuiguangMotion.smooth01(age / window);
        if (lit <= .001f) return;
        float gy = y, pop = .72f, opacity = alpha * .95f;
        if (age < ENTER_MS) {
            float enter = age / ENTER_MS;
            gy += (1f - easeOutBack(enter)) * (CHAR_LIFT_PX * .5f);
            opacity *= HuiguangMotion.smooth01(enter / .6f);
            if (wordPop && age < 160f) {
                float back = 1f - age / 160f;
                pop *= 1f + .35f * back * back;
            }
        }
        if (opacity <= .02f) return;
        LyricGlyph glyph = out.addGlyph(ch, x, gy, opacity, key, pop);
        glyph.setColorPosition(position, lut);
        glyph.huiguangLit = lit;
        out.addAppearAt(start);
        if (huiguang) {
            if (line.transEffects) glyph.huiguangFlash = HuiguangMotion.flashEnvelope(age);
            out.addTranslationFlight(line.transEffects, key, out.seed, x, y - LYRIC_SIZE * .6f, x, gy);
        }
    }

    /**
     * 绘光入场起飞点：上一句第 n 个非空白字符的字心，经两步投影落到本句平面 ——
     * 上一句平面坐标 → 世界（prevGeo 正变换）→ 本句平面（ownGeo 逆变换）。
     * 任何一侧退化（scale 过小）返回 null，调用方退回落位入场。
     */
    /** 上一句排版（prevLayout）由调用方 hoist 出逐字循环 —— 本方法只做投影。 */
    private static void projectFromPrev(SpawnedLine f, int n, PixelWidthOf widthOf,
                                        float[] pl, char[] prevChars, float[] local) {
        // 上一句的第 n 个非空白字符落位（与构建侧同轴；pl 已由调用方备好）
        int prevCount = pl.length / 4;
        float cx, cy;
        if (n < prevCount) {
            // 字心 = 字顶 + 半宽×倍率/半高（与构建侧飞行终点同一口径，词缩放同源）
            char c = prevChars[n];
            cx = pl[n * 4] + widthOf.charWidth(c) * pl[n * 4 + 3] * 0.5f;
            cy = pl[n * 4 + 1] + LYRIC_SIZE * 0.5f;
        } else {
            // 上一句比本句短：取上一句整面的随机散点（字面中心 ± 行高），仍成「从上一句飞来」
            cx = 0f;
            cy = (seededJitter(n, 0L, 43, f.huiguangPrev.lines.hashCode()) * 0.5f)
                    * Math.max(2, f.huiguangPrev.lines.size()) * LINE_H;
        }
        f.huiguangOwnGeo.projectFrom(f.huiguangPrevGeo, cx, cy, local);
        // 两牌相距很远时起飞点会落到本句平面极远处：按比例把偏移缩到半径 260px 内
        //（保持方向、等比缩距 —— clamp 逐轴夹取会改变方向让相邻字的起飞点挤在同一条
        // 边线上，等比缩放则整组起飞点形状不变，只是整体变近）。
        float lim = 260f;
        float d2 = local[0] * local[0] + local[1] * local[1];
        if (d2 > lim * lim) {
            float k = lim / (float) Math.sqrt(d2);
            local[0] *= k;
            local[1] *= k;
        }
    }

    /** Flatten once per handoff instead of scanning the previous line for every glyph. */
    private static char[] nonWsChars(List<String> lines) {
        int count = 0;
        for (String line : lines) {
            for (int i = 0; i < line.length(); i++) {
                if (!Character.isWhitespace(line.charAt(i))) count++;
            }
        }
        char[] chars = new char[count];
        int index = 0;
        for (String line : lines) {
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (!Character.isWhitespace(c)) chars[index++] = c;
            }
        }
        return chars;
    }

    /** 把块的非空白偏移平移到整句字符流（多行 wrap 时逐行累加行长）。 */
    private static CadenzaMotion.Token shiftToken(CadenzaMotion.Token t, int nonWsShift) {
        if (nonWsShift == 0) return t;
        return new CadenzaMotion.Token(t.text, t.startMs, t.endMs, t.hero,
                t.enter, t.exit, t.direction, t.angle,
                t.charOffset + nonWsShift, t.charCount);
    }

    /** 心象和逐字商籁按物理行切时轴，返回的块偏移仍相对整句。 */
    private static List<CadenzaMotion.Token> buildLineTokens(List<String> lines, long[] charTimes) {
        List<CadenzaMotion.Token> tokens = new ArrayList<>();
        int nonWsOffset = 0;
        for (String line : lines) {
            int lineNonWs = 0;
            for (int i = 0; i < line.length(); i++) {
                if (!Character.isWhitespace(line.charAt(i))) lineNonWs++;
            }
            long[] lineTimes = null;
            if (charTimes != null) {
                int from = Math.min(nonWsOffset, charTimes.length);
                int to = Math.min(charTimes.length, from + lineNonWs);
                lineTimes = Arrays.copyOfRange(charTimes, from, to);
            }
            for (CadenzaMotion.Token token : CadenzaMotion.splitTokens(line, lineTimes, line)) {
                tokens.add(shiftToken(token, nonWsOffset));
            }
            nonWsOffset += lineNonWs;
        }
        return tokens;
    }

    /** 心象 hero 块下标（渲染层配色用同一函数，保持一致）。 */
    private static int heroIndexOf(List<CadenzaMotion.Token> tokens) {
        if (tokens == null) return 0;
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).hero) return i;
        }
        return 0;
    }

    private static int textLength(List<String> lines) {
        int length = 0;
        for (String line : lines) length += line.length();
        return Math.max(1, length);
    }

    private static float appearance(SpawnedLine line, int visible, int k, int total, int seed) {
        float time = line.charTimes != null && line.charTimes.length > 0
                ? line.charTimes[Math.min(visible, line.charTimes.length - 1)]
                : (float) ((double) k / total * line.revealMs);
        return time + seededJitter(k, 0L, 7, seed) * 20f;
    }

    /** Measured once for the wrapped subtitle and font generation. Time can move in either direction. */
    private static final class TranslationLayout {
        final char[] chars;
        final float[] left, position, start, window;
        final int[] ends;
        final boolean ordered;

        TranslationLayout(SpawnedLine line, PixelWidthOf metrics) {
            int capacity = textLength(line.translationLines);
            chars = new char[capacity];
            left = new float[capacity];
            position = new float[capacity];
            start = new float[capacity];
            window = new float[capacity];
            ends = new int[line.translationLines.size()];
            boolean sorted = line.transKaraokeMode;
            int index = 0, row = 0;
            for (String text : line.translationLines) {
                float width = metrics.widthOf(text), x = -width / 2f;
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (!Character.isWhitespace(c)) {
                        chars[index] = c;
                        left[index] = x;
                        position[index] = layoutPosition(x, width);
                        if (line.transKaraokeMode) {
                            int ti = Math.min(index, line.translationCharTimes.length - 1);
                            start[index] = line.translationCharTimes[ti];
                            window[index] = lightWindow(line, ti, start[index]);
                            if (index != 0 && start[index] < start[index - 1]) sorted = false;
                        }
                        index++;
                    }
                    x += metrics.charWidth(c);
                }
                ends[row++] = index;
            }
            ordered = sorted;
        }
    }

    private static float orbitPhase(int seed) {
        return seededJitter(0, 0L, 73, seed) * 2f * (float) Math.PI;
    }

    /** One immutable schedule per line, metric generation and entry geometry.
     * Do not drop unsung or settled characters: their drift, light and fade are still live. */
    private static final class FlightPlan {
        final HuiguangMotion.Flight[] entry;
        final float[] layout;
        final int count;
        final char[] chars;
        final int[] indices;
        final float[] positions, starts, windows, decayStarts, landings;
        final float bottom;

        FlightPlan(SpawnedLine line, LineGeometry geometry, boolean timed) {
            entry = line.huiguangEntry;
            layout = line.huiguangLayoutCache;
            int total = geometry.advances.length;
            chars = new char[total];
            indices = new int[total];
            positions = new float[total];
            starts = new float[total];
            windows = new float[total];
            decayStarts = new float[total];
            landings = new float[total];
            int k = 0, visible = 0;
            float y = -(line.lines.size() * LINE_H) / 2f;
            for (int row = 0; row < line.lines.size(); row++) {
                String text = line.lines.get(row);
                for (int i = 0; i < text.length(); i++, k++) {
                    char c = text.charAt(i);
                    if (Character.isWhitespace(c)) continue;
                    int j = visible++;
                    var flight = entry[j];
                    indices[j] = k;
                    chars[j] = c;
                    positions[j] = layoutPosition(layout[j * 4], geometry.widths[row]);
                    starts[j] = timed ? line.charTimes[Math.min(j, line.charTimes.length - 1)] : geometry.appearAt[k];
                    windows[j] = timed ? HuiguangMotion.lightWindow(line.charTimes, j, starts[j])
                            : HuiguangMotion.LIGHT_UP_MS;
                    decayStarts[j] = (geometry.appearAt[k] + flight.decayDelayMs) / 1000f;
                    landings[j] = (flight.delay + flight.duration) * HuiguangMotion.ENTRY_WINDOW_MS;
                }
                y += LINE_H;
            }
            count = visible;
            bottom = y;
        }
    }

    /** 随句身的字体度量一起失效。k 包括空白，逐字时间轴仅按非空白字符推进。 */
    private static final class LineGeometry {
        private TranslationLayout translation;
        private FlightPlan flights;
        final float orbitPhase;
        final int seed;
        final float totalWidth;
        final float[] widths, advances, appearAt;
        final float settledAt;

        final LyricGlyphs scratch = new LyricGlyphs(0, 0f, true);
        private LyricGlyphs flower;
        private int[] flowerPalette;

        LineGeometry(SpawnedLine line, TextMetrics metrics) {
            seed = line.lines.hashCode();
            orbitPhase = orbitPhase(seed);
            widths = new float[line.lines.size()];
            int total = textLength(line.lines);
            advances = new float[total];
            appearAt = new float[total];
            int k = 0, visible = 0;
            float last = 0;
            float sum = 0f;
            for (int row = 0; row < widths.length; row++) {
                String text = line.lines.get(row);
                widths[row] = metrics.widthOf(text);
                sum += widths[row];
                for (int i = 0; i < text.length(); i++, k++) {
                    char c = text.charAt(i);
                    advances[k] = metrics.charWidth(c);
                    if (!Character.isWhitespace(c)) {
                        appearAt[k] = appearance(line, visible++, k, total, seed);
                        last = Math.max(last, appearAt[k]);
                    }
                }
            }
            totalWidth = sum;
            // 非单调时间轴也要等最后一个字和翻译副行都落位。
            if (line.translationLines != null) {
                last = Math.max(last, line.revealMs);
                if (line.charTimes != null) for (long t : line.charTimes) last = Math.max(last, t);
                if (line.translationCharTimes != null) {
                    for (long t : line.translationCharTimes) last = Math.max(last, t);
                }
            }
            settledAt = last + Math.max(ENTER_MS, Math.max(160f, HuiguangMotion.LIGHT_UP_MS));
        }
    }

    /** 花信先显示未唱的字。排版与点亮分离，换字体、换行或换色才重新排版。 */
    static LyricGlyphs blossomLayout(SpawnedLine line, PixelWidthOf metrics, int[] palette) {
        if (metrics != line.textMetrics || line.textMetrics == null) return null;
        LineGeometry layout = line.textMetrics.geometry(line);
        if (layout.flower != null && layout.flowerPalette == palette) return layout.flower;
        float y = -line.lines.size() * LINE_H * .5f;
        LyricGlyphs out = new LyricGlyphs(layout.seed, -2 * y, true);
        int k = 0, row = 0;
        for (String text : line.lines) {
            float width = layout.widths[row++], x = -width * .5f;
            for (int j = 0; j < text.length(); j++, k++) {
                char ch = text.charAt(j);
                if (!Character.isWhitespace(ch)) {
                    out.addGlyph(ch, x, y, 1, k, 1).setColorPosition(x, width, palette);
                    out.addAppearAt(layout.appearAt[k]);
                }
                x += layout.advances[k];
            }
            y += LINE_H;
        }
        if (line.translationLines != null) {
            y += LINE_H * TRANSLATION_GAP_LINES;
            int index = 0;
            for (String text : line.translationLines) {
                float width = metrics.widthOf(text), x = -width * .5f;
                for (int j = 0; j < text.length(); j++) {
                    char ch = text.charAt(j);
                    if (!Character.isWhitespace(ch)) {
                        out.addGlyph(ch, x, y, .95f, TRANSLATION_KEY_BASE + index, .72f)
                                .setColorPosition(x, width, palette);
                        out.addAppearAt(line.transKaraokeMode ? line.translationCharTimes[
                                Math.min(index, line.translationCharTimes.length - 1)] : 0);
                        index++;
                    }
                    x += metrics.charWidth(ch);
                }
                y += LINE_H;
            }
        }
        layout.flowerPalette = palette;
        out.blossomSize = BlossomCanvas.size(line, metrics);
        return layout.flower = out;
    }

    /** 句内度量只在宿主和字体代数都未改变时可复用。 */
    private static final class TextMetrics implements PixelWidthOf {
        final PixelWidthOf source;
        final Map<String, Float> widths = new HashMap<>();
        // 多语言短句经常只用到一个 Unicode 高字节区间的一两个字，按 16 字分配。
        final float[][][] advances = new float[256][][];
        private LineGeometry geometry;

        LineGeometry geometry(SpawnedLine line) {
            if (geometry == null) geometry = new LineGeometry(line, this);
            return geometry;
        }

        TextMetrics(PixelWidthOf source) {
            this.source = source;
        }

        @Override
        public float charWidth(char c) {
            int block = c >>> 8, group = (c >>> 4) & 15, index = c & 15;
            float[][] groups = advances[block];
            if (groups == null) advances[block] = groups = new float[16][];
            float[] cached = groups[group];
            if (cached == null) {
                cached = new float[16];
                java.util.Arrays.fill(cached, Float.NaN);
                groups[group] = cached;
            }
            if (Float.isNaN(cached[index])) cached[index] = source.charWidth(c);
            return cached[index];
        }

        @Override
        public float widthOf(String text) {
            if (text.length() == 1) return charWidth(text.charAt(0));
            Float cached = widths.get(text);
            if (cached != null) return cached;
            float width = source.widthOf(text);
            widths.put(text, width);
            return width;
        }
    }

    static PixelWidthOf cachedTextMetrics(SpawnedLine line, PixelWidthOf source,
                                          Object owner, long generation) {
        if (line.textMetrics == null || line.textMetricsOwner != owner
                || line.textMetricsGeneration != generation) {
            line.textMetrics = new TextMetrics(source);
            line.textMetricsOwner = owner;
            line.textMetricsGeneration = generation;
            // 字体变化后，整行等宽不代表每个字的步进也相同。
            line.cadenzaTokens = null;
            line.cadenzaStage = null;
            line.sonnetLayout = null;
            line.sonnetLayoutWidth = -1f;
            line.huiguangLayoutCache = null;
            line.huiguangLayoutScalesCache = null;
            line.huiguangEntry = null;
        }
        return line.textMetrics;
    }

    static PixelWidthOf smoothMetrics(SpawnedLine line, WorldLyricsRenderer.Host host) {
        int generation = LyricGlyphAtlas.fontGeneration();
        if (line.textMetrics != null && line.textMetricsOwner == host && line.textMetricsGeneration == generation)
            return line.textMetrics;
        return cachedTextMetrics(line, WorldLyricsRenderer.smoothMetrics(host), host, generation);
    }

    /** 宿主量像素宽的回调（MC 字体或纹理缓存的度量）。 */
    public interface PixelWidthOf {
        float widthOf(String s);

        default float charWidth(char c) {
            return widthOf(String.valueOf(c));
        }
    }

    // ==================== seededJitter（入场动画相位用） ====================

    /**
     * 由 (字序号, 第几帧, 种类, 种子) 得到一个固定的 -1..1 随机数
     * （确定性哈希）：同一帧里取同一个值。
     */
    public static float seededJitter(int k, long frame, int salt, int seed) {
        int h = k * 73856093 ^ (int) (frame * 19349663L) ^ (salt * 83492791) ^ seed;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        return (h & 0xFFFF) / 32767.5f - 1f;
    }

    // ==================== 入口 ====================


    /** 拆句开关生效后的行列表，按歌词版本缓存。 */
    private List<LyricLine> cachedSplitLines;
    private long cachedSplitRevision = -1;
    private List<LyricLine> cachedSplitSource;

    static List<LyricLine> effectiveLines(boolean splitLines) {
        List<LyricLine> raw = CloudMusic.lyrics;
        if (raw == null || raw.isEmpty()) return raw;
        // 每个拆分开关共用同一个已过滤底表；先过滤再拆句，缓存命中也不会绕过行规则。
        List<LyricLine> filtered = filteredLines(raw);
        if (!splitLines) return filtered;
        WorldLyricsState s = INSTANCE;
        long revision = CloudMusic.lyricsRevision;
        // Filter is evaluated every frame but is version-cached; do not reuse a split view
        // derived from an older filter result at the same lyric revision.
        if (s.cachedSplitLines != null && s.cachedSplitRevision == revision
                && s.cachedSplitSource == filtered) {
            return s.cachedSplitLines;
        }
        List<LyricLine> out = new ArrayList<>(filtered.size());
        for (LyricLine l : filtered) {
            if (l == null) continue;
            out.addAll(SplitLines.split(l, true));
        }
        s.cachedSplitLines = out;
        s.cachedSplitRevision = revision;
        s.cachedSplitSource = filtered;
        return out;
    }

    // ==================== 商业元数据行过滤（歌曲开头的制作人员表等） ====================

    /**
     * 冒号锚定的制作人员表行：一行以「作词：」「作曲：」「Lyricist:」这类
     * <b>职务词开头且紧跟冒号</b>的，无论挂载多久、行长多少都直接剔除。
     * 这是过滤的<b>第一层</b>——无条件、零误伤：真实歌词行几乎不会以
     * 「作词：」开头，因此不需要时长/行长这些保守条件。行首锚定 + 必须跟
     * 冒号是双保险：句中出现「回：「作曲」」或唱到「吉他」这类词都不命中。
     */
    private static final Pattern CREDIT_LINE = Pattern.compile(
            "^\\s*(作词|作詞|作曲|编曲|編曲|填詞|填词|制作人|製作人|混音|母带|母帶|監製|监制"
                    + "|和声|和聲|吉他|贝斯|貝斯|键盘|鍵盤|鼓手|录音师|錄音師|作词人|作詞人|作词|作詞|作曲"
                    + "|编曲|編曲|填词|填詞|鼓|弦乐|弦樂|配唱|录音|錄音|录混|錄混"
                    + "|录音棚|錄音棚|混音师|混音師|母带师|母帶師|企划|企劃|出品|发行|發行|版权|版權"
                    + "|独家|獨家|OP|SP|Lyricist|Composer|Producer|Arranger|Mixing|Mastering)"
                    + "\\s*[:：]",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
                    | Pattern.UNICODE_CHARACTER_CLASS);

    /** 歌曲开头三秒内常见的歌手署名标签；要求字段锚定，避免误伤歌词正文。 */
    private static final Pattern OPENING_PERFORMER_LINE = Pattern.compile(
            "^\\s*(歌手|歌者|演唱者|演唱|艺人|藝人|主唱|原唱|Singer|Artists?|Vocalist|Vocals?|Performer)"
                    + "\\s*[:：]\\s*\\S.*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
                    | Pattern.UNICODE_CHARACTER_CLASS);
    private static final long OPENING_METADATA_WINDOW_MS = 3000L;
    private static final int OPENING_PERFORMER_MAX_CHARS = 48;

    /**
     * 判定一行是不是「冒号锚定的制作人员表」（如「作词：某某」）。
     * 纯函数：只看行文本本身，与挂载时长无关 —— 供 filteredLines 第一层与测试用。
     */
    static boolean isCreditLine(String text) {
        if (text == null || text.isEmpty()) return false;
        return CREDIT_LINE.matcher(text).find();
    }

    /** 仅在前 3 秒过滤短小、字段锚定的歌手署名，不按时间戳隐藏真实歌词。 */
    static boolean isOpeningPerformerLine(LyricLine line) {
        if (line == null || line.timestamp < 0L || line.timestamp >= OPENING_METADATA_WINDOW_MS
                || line.lyric == null || line.lyric.length() > OPENING_PERFORMER_MAX_CHARS) {
            return false;
        }
        return OPENING_PERFORMER_LINE.matcher(line.lyric).matches();
    }

    /**
     * 纯音乐占位行：没填词的歌会被平台塞进「纯音乐，请欣赏」这类恒在的提示行
     * （与快闪的商业行不同 —— 它从头挂到尾，永远占据「当前行」）。判据是
     * <b>去掉全部非字母数字字符并归一小写后</b>恰好等于这些固定口吻之一：
     * 加了标点/空格/全半角变体的提示词也能命中，而「纯音乐的电池」这类碰巧
     * 含词的真实歌名不会。
     */
    static boolean isPlaceholderLine(String text) {
        if (text == null) return false;
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) sb.append(Character.toLowerCase(c));
        }
        if (sb.length() == 0) return false;
        String t = sb.toString();
        return t.equals("纯音乐") || t.equals("纯音乐请欣赏") || t.equals("纯音乐请您欣赏")
                || t.equals("没有填词的纯音乐") || t.equals("instrumental")
                || t.equals("暂无歌词") || t.equals("无歌词") || t.equals("没有歌词")
                || t.equals("暂时没有歌词") || t.equals("还没有歌词") || t.equals("歌词暂缺")
                || t.equals("等待填词") || t.equals("等待歌词") || t.equals("未填词")
                || t.equals("lyrics") || t.equals("nolyrics") || t.equals("nolyric")
                || t.equals("nolysics") || t.equals("music");
    }

    /**
     * 常见商业附加信息行（「xxx平台独家」「作词/作曲/编曲：…」「出品人/监制…」
     * 一整张制作人员表）—— 通常挤在歌曲开头 0.1~0.5s 一行地快速闪过。绘光模式
     * 下每行都是一次「整句字形烘焙风暴 + 飞入重排」，连续快闪就是连续掉帧尖峰，
     * 且观感是满屏字影乱闪。
     *
     * <p>特征识别（宁缺毋滥：三个条件都满足才过滤）：① 命中制作人员/平台运营的
     * 关键词表；② 行极短（≤30 字，正常歌词行很少整行都是职务表）；③ 该行挂载
     * 时长极短（&lt;1.2s，按下一行时间戳差算 —— 商业行总是一扫而过）。纯歌词行
     * 即使偶尔含「回：「作曲」」这类字眼，靠 ②③ 双保险不会误伤。这是过滤的
     * <b>第二层</b>：专抓「xx平台独家」这类<b>无冒号</b>的声明行 —— 冒号锚定的
     * 职务表已由 {@link #CREDIT_LINE} 第一层无条件处理。</p>
     */
    static final String[] METADATA_KEYWORDS = {
            "作词", "作詞", "作曲", "编曲", "編曲", "填詞", "填词",
            "出品", "发行", "發行", "企划", "企劃", "监制", "監製", "制作人", "製作人",
            "混音", "母带", "母帶", "录音", "錄音", "和声", "和聲", "吉他", "贝斯",
            "键盘", "弦乐", "弦樂", "配唱", "录音棚", "錄音棚", "混音师", "母带师",
            "独家", "獨家", "版权", "版權", "未经许可", "未經許可", "禁止翻唱",
            "音乐平台", "音樂平台", "云音乐", "雲音樂", "官方渠道", "正版授权", "正版的音樂",
    };

    /** 判定一行是不是「快速闪过的商业附加信息」。lineIndex 用于取下一行时间戳。 */
    static boolean isFlashMetaLine(List<LyricLine> lines, int lineIndex) {
        LyricLine l = lines.get(lineIndex);
        if (l == null || l.lyric == null) return false;
        String text = l.lyric;
        if (text.isEmpty() || text.length() > 30) return false;
        boolean hit = false;
        for (String kw : METADATA_KEYWORDS) {
            if (text.contains(kw)) {
                hit = true;
                break;
            }
        }
        if (!hit) return false;
        long next = nextLineStartMs(lines, lineIndex);
        long dur = Math.max(0L, next - l.timestamp);
        return dur < 1200L;
    }

    /**
     * 过滤后的行表（带 revision 缓存 —— 与拆句缓存同一失效边界）。两级商业过滤为
     * 制作人员字段和纯音乐占位词，另外仅在歌词时间轴开头 3 秒过滤短小、字段锚定的
     * 歌手署名。无冒号商业声明仍需关键词、行长和时长条件；真实的零秒开场歌词保留。
     * 过滤只改变 3D 消费视图，不修改共享时间线。
     */
    static List<LyricLine> filteredLines(List<LyricLine> raw) {
        WorldLyricsState s = INSTANCE;
        long revision = CloudMusic.lyricsRevision;
        if (s.cachedFilteredLines != null && s.cachedFilteredRevision == revision) {
            return s.cachedFilteredLines;
        }
        List<LyricLine> out = null;
        for (int i = 0; i < raw.size(); i++) {
            LyricLine l = raw.get(i);
            if (l == null) continue;
            if (isCreditLine(l.lyric) || isPlaceholderLine(l.lyric) || isOpeningPerformerLine(l)) {
                if (out == null) {
                    out = new ArrayList<>(raw.size());
                    for (int j = 0; j < i; j++) out.add(raw.get(j));
                }
                continue;
            }
            if (isFlashMetaLine(raw, i)) {
                if (out == null) {
                    out = new ArrayList<>(raw.size());
                    for (int j = 0; j < i; j++) out.add(raw.get(j));
                }
                continue;
            }
            if (out != null) out.add(l);
        }
        List<LyricLine> result = out != null ? out : raw;
        s.cachedFilteredLines = result;
        s.cachedFilteredRevision = revision;
        return result;
    }

    private List<LyricLine> cachedFilteredLines;
    private long cachedFilteredRevision = -1;

    private WorldLyricsState() {
    }

    /** 单例：3D 歌词是全局唯一的常驻渲染。 */
    private static final WorldLyricsState INSTANCE = new WorldLyricsState();

    /** 诊断用（TRACE）：当前句的世界锚点；无活动句返回空串。 */
    public static String activeLineDebugPos() {
        SpawnedLine a = INSTANCE.active;
        return a == null ? "" : (a.x + "," + a.y + "," + a.z);
    }

    public static WorldLyricsState get() {
        return INSTANCE;
    }

    /** 歌词不可用时整体隐藏（无词、无歌）。供渲染层快速短路。 */
    public static boolean hasLyrics() {
        return CloudMusic.lyrics != null && !CloudMusic.lyrics.isEmpty()
                && CloudMusic.lyricsMatchCurrentTrack();
    }

    /** End a client session at a render-thread boundary. A new session can play the
     * very same song, so a changed track id cannot be relied on to discard its anchors. */
    public void releaseSession() {
        prepared = null;
        upcomingEndMs = warmupFrameMs = lastFrameNanos = 0L;
        upcomingIndex = 0;
        lastTimelineLines = null;
        active = null;
        fading.clear();
        currentKey = null;
        lastSeenNanos = 0;
        lastIndex = -1;
        lastSpawnedIdx = -1;
        lastSpawnDistance = Double.NaN;
        lastPlayingNanos = 0;
        wasPaused = false;
        lastFramePosMs = Long.MIN_VALUE;
        groundFloor = Double.NaN;
        followEyeX = Double.NaN;
        cachedSplitLines = null;
        cachedSplitRevision = -1;
        cachedSplitSource = null;
        cachedFilteredLines = null;
        cachedFilteredRevision = -1;
    }

    void resetForTest() {
        releaseSession();
    }
}
