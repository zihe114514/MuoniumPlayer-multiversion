package com.muoniumplayer.core.ncm.music;

import java.util.Locale;

/**
 * 用户视角的「播放速度 / 音调 / 音调同步」：取值范围、彼此的换算与显示文本。
 *
 * <p>对应 SPlayer 的 {@code speed.*}。这里只有纯计算，不认识引擎也不认识界面：
 * 状态放在 {@link PlaybackSpeed}，落到声音上的事由 {@link AudioPlayer#setSpeedAndPitch} 做。</p>
 *
 * <p>速度与音调是两个独立的量，合成到引擎只有一条公式（推导见
 * {@link AudioPlayer#setSpeedAndPitch} 的注释）：读头走 {@code pitch}，伸缩层走 {@code tempo / pitch}。</p>
 */
public final class PlaybackSpeedMath {

    /** 速度下限。与 {@code WsolaTimeStretch.MIN_TEMPO} 相同，再低的值伸缩层会自己夹回来。 */
    public static final float MIN_SPEED = 0.5f;
    public static final float MAX_SPEED = 2.0f;
    /** 滑块步进。1.0 落在步进网格上（0.5 + 10 × 0.05）。 */
    public static final float SPEED_STEP = 0.05f;
    /** 音调偏移范围，单位半音。 */
    public static final int MIN_SEMITONES = -12;
    public static final int MAX_SEMITONES = 12;

    /** 快捷预设，顺序即显示顺序。 */
    public static final float[] SPEED_PRESETS = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};

    /** 读头倍率的合法区间。±12 半音是 [0.5, 2.0]，这一组同时容得下「音调 × 重采样回退」的乘积。 */
    private static final float MIN_READ_RATE = 0.25f;
    private static final float MAX_READ_RATE = 4.0f;

    /** 速度/音调与预设、与「没在变」作比较时的容差；小于它当作相等。 */
    private static final float EPSILON = 1e-3f;

    private PlaybackSpeedMath() {
    }

    /**
     * 把任意输入收成一个合法速度：NaN 与无穷按 1.0 处理，其余夹到 {@code [0.5, 2.0]} 并对齐到步进。
     *
     * <p>对齐步进是为了让界面与引擎对同一个值达成一致：0.05 的网格在浮点里并不精确
     * （1.15 存不进 float），各自「四舍五入到两位」可能在同一个输入上差出一步。</p>
     */
    public static float sanitizeSpeed(float speed) {
        if (!Float.isFinite(speed)) return 1.0f;
        float clamped = Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
        return snapToStep(clamped);
    }

    /** 对齐到 0.05 网格。假定入参已在范围内。 */
    public static float snapToStep(float speed) {
        int steps = Math.round(speed / SPEED_STEP);
        return steps * SPEED_STEP;
    }

    /** 半音数收进 {@code [-12, 12]}；NaN 时为 0。 */
    public static int sanitizeSemitones(double semitones) {
        if (Double.isNaN(semitones) || Double.isInfinite(semitones)) return 0;
        long rounded = Math.round(semitones);
        if (rounded < MIN_SEMITONES) return MIN_SEMITONES;
        if (rounded > MAX_SEMITONES) return MAX_SEMITONES;
        return (int) rounded;
    }

    /**
     * 读头倍率换半音，用于把一个已有的倍率还原成界面上的整数格。
     * 入参非正或非有限时返回 0。
     */
    public static int ratioToSemitones(double ratio) {
        if (!(ratio > 0.0) || Double.isInfinite(ratio)) return 0;
        return sanitizeSemitones(Math.log(ratio) / Math.log(2.0) * 12.0);
    }

    /** 读头倍率的夹取区间，供 {@link AudioPlayer} 回退到重采样时使用。 */
    public static float clampReadRate(float ratio) {
        if (!Float.isFinite(ratio) || ratio <= 0f) return 1.0f;
        return Math.max(MIN_READ_RATE, Math.min(MAX_READ_RATE, ratio));
    }

    // ───────────────── 合成到引擎 ─────────────────

    /**
     * 两个来源的速度与音调怎么落到引擎的两个旋钮上：读头倍率与伸缩因子。
     *
     * <p>引擎只有两个旋钮，串起来是「速度 = 伸缩 × 读头、音高 = 读头」。于是同步开时让读头只管音高、
     * 伸缩只管速度；同步关（磁带式）时让速度直接落到读头上，音高随之走、伸缩保持 1。</p>
     *
     * <p>用户值与交接曲线是<b>相乘</b>的关系（速度）和<b>相加</b>的关系（半音）：用户在 1.5× 下
     * 遇到一次把出场曲推快 3% 的交接，实际速度是 1.545×，交接结束后回到 1.5×。</p>
     */
    public static final class Engine {
        /** 读头（重采样）倍率。速度与音高一起乘上它。 */
        public final float readRate;
        /** 时间伸缩因子，只改速度不改音高。{@code 1} 表示不伸缩。 */
        public final float stretch;
        /** 合成后的总速度。 */
        public final float speed;
        /** 合成后的读头倍率，也就是音高实际被移动的量；{@code 1} 表示没动。 */
        public final float pitchRatio;
        /** 这组参数能不能保持音高：同步开，且伸缩层用得上。 */
        public final boolean pitchPreserved;
        /**
         * 同步开着、也有伸缩层，但这组「速度 × 音调」落在伸缩层够不着的角落里，音高只能取
         * <b>可达范围内离目标最近</b>的一个（见 {@link PlaybackSpeedMath#compose}）。{@code false} 表示音高精确。
         *
         * <p>与「同步关掉的磁带式」是两回事：这里伸缩层仍在工作，速度精确，只是音高有偏差。</p>
         */
        public final boolean pitchApproximated;

        private Engine(float readRate, float stretch, float speed, float pitchRatio, boolean pitchPreserved,
                       boolean pitchApproximated) {
            this.readRate = readRate;
            this.stretch = stretch;
            this.speed = speed;
            this.pitchRatio = pitchRatio;
            this.pitchPreserved = pitchPreserved;
            this.pitchApproximated = pitchApproximated;
        }
    }

    /**
     * @param userSpeed     用户设定的速度
     * @param userSemis     用户设定的音调偏移（半音）
     * @param pitchSync     用户是否开着音调同步
     * @param mixSpeed      交接曲线此刻的速度倍率；没有交接时传 1
     * @param mixPitch      交接曲线此刻的音高<b>倍率</b>（不是半音）；没有交接时传 1
     * @param canStretch    这首歌有没有伸缩层可用
     * @param mixMin        退回重采样时，交接倍率允许的下限；见下
     * @param mixMax        退回重采样时，交接倍率允许的上限
     */
    public static Engine compose(float userSpeed, int userSemis, boolean pitchSync,
                                 float mixSpeed, float mixPitch, boolean canStretch,
                                 float mixMin, float mixMax) {
        return compose(userSpeed, userSemis, pitchSync, mixSpeed, mixPitch, canStretch, mixMin, mixMax, false);
    }

    /**
     * 交接曲线专用的合成。与上面的区别只在「伸缩够不着」的那一个角落：
     *
     * <p>用户调速度时，够不着就让读头靠到最近的可达音高、速度保持精确（上面那个方法）。
     * 交接曲线不这样——它的目的是对拍，对不上拍无所谓，<b>不能让一首没在变速的歌走调</b>。
     * 所以够不着时照旧退回重采样并把交接倍率夹进 automix 的预算。AUTOMIX 的行为必须与接入
     * 用户速度之前逐位相同。</p>
     *
     * <p>用户值为默认时，这个方法在整片 {@code (mixSpeed, mixPitch)} 上都等价于旧公式；
     * {@code PlaybackSpeedMathTest.composeMatchesOldAutomixFormula} 钉的就是这一点。</p>
     */
    public static Engine composeForMix(float mixSpeed, float mixPitch, boolean canStretch,
                                       float mixMin, float mixMax) {
        // 与旧 setSpeedAndPitch 的入口逐位对齐：它先把 tempo 与 pitch <b>各自</b>夹到 [0.5, 2.0] 再合成。
        // 通用的 compose 只夹速度（用户音调进来时已经是整数半音，不用夹），这里要把音高那一半补上。
        float safeSpeed = Float.isFinite(mixSpeed) ? Math.max(MIN_SPEED, Math.min(MAX_SPEED, mixSpeed)) : 1f;
        float safePitch = Float.isFinite(mixPitch) ? Math.max(MIN_SPEED, Math.min(MAX_SPEED, mixPitch)) : 1f;
        return compose(1.0f, 0, true, safeSpeed, safePitch, canStretch, mixMin, mixMax, true);
    }

    private static Engine compose(float userSpeed, int userSemis, boolean pitchSync,
                                  float mixSpeed, float mixPitch, boolean canStretch,
                                  float mixMin, float mixMax, boolean preferNoDetune) {
        // 只夹取、不对齐步进：用户值进来时已经对齐过网格，而交接曲线的速度是连续值
        // （0.94、1.06、0.973……），吸附到 0.05 会让节拍对齐失准。
        float user = clampSpeed(userSpeed);
        float mix = Float.isFinite(mixSpeed) && mixSpeed > 0f ? mixSpeed : 1.0f;
        float mixP = Float.isFinite(mixPitch) && mixPitch > 0f ? mixPitch : 1.0f;
        // 半音在这里再夹一次：这是落到引擎前的最后一道关，不依赖调用方已经夹过。
        float pitch = semitonesToRatio(sanitizeSemitones(userSemis)) * mixP;
        if (pitchSync && canStretch) {
            float speed = user * mix;
            // 速度 = 伸缩 × 读头 => 伸缩 = 速度 / 读头。伸缩层自己的范围是 [0.5, 2.0]，
            // 落在里面时音高保得住。
            float stretch = speed / pitch;
            if (stretch >= MIN_SPEED && stretch <= MAX_SPEED) {
                return new Engine(pitch, stretch, speed, pitch, true, false);
            }
            // 够不着：伸缩 = 速度 / 音高，音高高了它就低于 0.5，音高低了它就高于 2.0。
            // 以前这里直接退回磁带式，等于把用户选的音调整个扔掉——「2× + 降 12 半音」会变成
            // 「2× + 升 12 半音」，方向都反了。合法范围里 775 种组合有 212 种踩这里。
            //
            // 其实不用扔：伸缩层仍然在工作，只是读头不能再精确落在目标音高上。把读头夹进
            // 「伸缩刚好落在范围内」的那一段，音高就是可达范围里离目标最近的那个，速度仍然精确。
            // 例：2× + 降 1 半音，以前升 12 半音，现在 0 半音（差 1）。
            if (!preferNoDetune) {
                float readRate = Math.max(speed / MAX_SPEED, Math.min(speed / MIN_SPEED, pitch));
                stretch = speed / readRate;
                return new Engine(readRate, stretch, speed, readRate, false, true);
            }
        }
        // 磁带式，或者没有伸缩层可用：只剩读头一个旋钮，速度与音高一起走。
        //
        // 交接分量在这里要夹回 automix 的预算：那一路没有保音高的手段，与其让节拍对齐、
        // 不如不走调。用户分量不夹——那是用户主动选的速度，走调是预期的磁带效果。
        float safeMix = Math.max(mixMin, Math.min(mixMax, mix * mixP));
        float readRate = clampReadRate(user * safeMix);
        return new Engine(readRate, 1.0f, readRate, readRate, false, false);
    }

    /**
     * 这组用户设定在这台 deck 上能不能<b>精确</b>做到。用于界面提示，不改引擎行为。
     *
     * @return 同步开着且能精确保持音调时为 {@code true}；磁带式或音高只能近似时为 {@code false}
     */
    public static boolean isExact(float userSpeed, int userSemis, boolean pitchSync, boolean canStretch) {
        if (!pitchSync || !canStretch) return false;
        float stretch = clampSpeed(userSpeed) / semitonesToRatio(sanitizeSemitones(userSemis));
        return stretch >= MIN_SPEED && stretch <= MAX_SPEED;
    }

    /** 只把速度夹到 {@code [0.5, 2.0]}，不对齐步进。非法值按 1.0。 */
    public static float clampSpeed(float speed) {
        if (!Float.isFinite(speed)) return 1.0f;
        return Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
    }

    /** 半音换倍率：每升一个半音频率乘 {@code 2^(1/12)}。接受带小数的半音。 */
    public static float semitonesToRatio(double semitones) {
        return (float) Math.pow(2.0, semitones / 12.0);
    }

    /** 这两个速度是否算相等。 */
    public static boolean sameSpeed(float a, float b) {
        return Math.abs(sanitizeSpeed(a) - sanitizeSpeed(b)) < EPSILON;
    }

    /** 速度是否为 1.0（没有变速）。 */
    public static boolean isNaturalSpeed(float speed) {
        return sameSpeed(speed, 1.0f);
    }

    /** 速度、音调、同步三者是否都处于默认（没有在变）。 */
    public static boolean isIdentity(float speed, int semitones, boolean pitchSync) {
        if (!isNaturalSpeed(speed)) return false;
        return !pitchSync || semitones == 0;
    }

    /** 预设里与当前速度相等的那一个的下标；没有则返回 {@code -1}。 */
    public static int presetIndex(float speed) {
        if (!Float.isFinite(speed)) return -1;
        for (int i = 0; i < SPEED_PRESETS.length; i++) {
            if (sameSpeed(SPEED_PRESETS[i], speed)) return i;
        }
        return -1;
    }

    // ───────────────── 显示文本 ─────────────────

    /** 对话框里标题右侧的数值，固定两位小数：{@code 1.25x}、{@code 1.00x}。 */
    public static String formatSpeed(float speed) {
        return String.format(Locale.ROOT, "%.2fx", sanitizeSpeed(speed));
    }

    /**
     * 预设按钮与播放条小标签上的文字，去掉尾零：{@code 1x}、{@code 0.75x}、{@code 1.25x}。
     *
     * <p>从「步数 × 5」还原百分位数字再拼字符串，而不是对 float 做格式化或裁剪：速度都是
     * 0.05 的整数倍，这个数恒为整数，拼出来的结果稳定；浮点里的 0.05 并不精确，
     * 直接拿值去裁字符串会在边界上出错。</p>
     */
    public static String formatPreset(float speed) {
        int hundredths = Math.round(sanitizeSpeed(speed) / SPEED_STEP) * 5;
        int whole = hundredths / 100;
        int fraction = hundredths % 100;
        if (fraction == 0) return whole + "x";
        // 0.5 / 1.5 只保留一位小数；0.75 / 1.25 保留两位。
        String digits = fraction % 10 == 0 ? String.valueOf(fraction / 10) : String.valueOf(fraction);
        return whole + "." + digits + "x";
    }

    public static String formatSemitones(int semitones) {
        int safe = sanitizeSemitones(semitones);
        if (safe == 0) return "0 半音";
        return (safe > 0 ? "+" : "") + safe + " 半音";
    }

    /** 播放条上那枚小标签的文字；带不带小数由调用方决定，这里恒为短格式。 */
    public static String formatTag(float speed) {
        return formatPreset(speed);
    }
}
