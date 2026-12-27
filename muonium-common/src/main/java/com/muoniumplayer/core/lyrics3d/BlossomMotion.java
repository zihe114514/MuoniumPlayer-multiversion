package com.muoniumplayer.core.lyrics3d;

/**
 * 「花信」动效数学 —— 一枝藤随唱词在句下生长，藤尖到哪里，哪里就抽叶、开花；唱到的字从花心晕开颜色；
 * 句子离场时风从左吹来，字与花化作花瓣。
 *
 * <p>全部是无状态纯函数：同一时刻永远同一画面，seek / 暂停 / 回拖免费正确。
 * 单位：时间毫秒，长度设计像素（{@link WorldLyricsState#LYRIC_SIZE} = 一个汉字），向下为正。</p>
 */
public final class BlossomMotion {

    private BlossomMotion() {
    }

    /** 换句离场的总时长；略短于宿主保留旧句的 1.2 s。 */
    public static final float EXIT_MS = 1150f;
    /** 暂停等快速淡出（宿主只保留 0.4 s）的总时长。 */
    public static final float EXIT_QUICK_MS = 380f;
    /** 藤在第一个字开唱前这么久开始生长。 */
    public static final float LEAD_MS = 520f;
    private static final float STEP_MIN_MS = 20f, STEP_MAX_MS = 1600f, SING_LAST_MS = 600f;

    // ==================== 藤 ====================

    /**
     * 一行的生长路线：{@code at[k]} 时到达 {@code x[k]}。第 0 点是藤的起点，最后一点是藤的末端，其间是各字的左缘。
     *
     * @param lefts  各字左缘
     * @param starts 各字开唱的时刻（可以相同、略有倒序）
     * @return 点数
     */
    static int route(float[] x, float[] at, float[] lefts, float[] starts, int count, float left, float right) {
        x[0] = left;
        at[0] = starts[0] - LEAD_MS;
        for (int i = 0; i < count; i++) {
            x[i + 1] = lefts[i];
            at[i + 1] = Math.max(at[i], starts[i]);
        }
        x[count + 1] = right;
        at[count + 1] = at[count] + SING_LAST_MS;
        return count + 2;
    }

    private static float step(float[] at, int k) {
        return Math.max(STEP_MIN_MS, Math.min(STEP_MAX_MS, at[k + 1] - at[k]));
    }

    /** 藤尖的位置：路线与升余弦窗口的卷积，速度永远连续，逐字时刻的抖动不会让它跳。 */
    static float tip(float[] x, float[] at, int points, float elapsedMs) {
        float tip = x[0];
        for (int k = 0; k + 1 < points; k++) {
            float duration = step(at, k), t = elapsedMs - at[k];
            tip += (x[k + 1] - x[k]) * (area(t) - area(t - duration)) / duration;
        }
        return tip;
    }

    /** 藤尖经过 {@code place} 的时刻（未平滑的路线）。 */
    static float passes(float[] x, float[] at, int points, float place) {
        if (place <= x[0]) return at[0];
        for (int k = 0; k + 1 < points; k++) {
            if (place > x[k + 1]) continue;
            float way = x[k + 1] - x[k];
            return at[k] + (way <= 1e-3f ? 0f : step(at, k) * (place - x[k]) / way);
        }
        return at[points - 1];
    }

    // ==================== 字与花 ====================

    /** 颜色从花心晕满字的进度 0…1。窄字（西文）快一些。 */
    static float sung(float ageMs, boolean wide) {
        return smooth(clamp01((ageMs + 40f) / (wide ? 620f : 420f)));
    }

    /** 唱到时轻轻一托，起止速度为零。 */
    static float lift(float ageMs) {
        float s = (float) Math.sin(Math.PI * clamp01(ageMs / 750f));
        return s * s;
    }

    /** 字后的花：盛开时浓，随后淡成底色 {@code rest}。 */
    static float bloom(float ageMs, float rest) {
        return smooth(clamp01(ageMs / 220f)) * (rest + (1f - rest) * (float) Math.exp(-Math.max(0f, ageMs - 350f) * 0.0019));
    }

    /** 舒展：柔和起步，略微过头再定住。 */
    static float unfold(float v) {
        float s = smooth(clamp01(v));
        return s + 0.10f * (float) Math.sin(Math.PI * s) * s;
    }

    /** 风把某处带走的进度 0…1：{@code order} 是它在句中的横向次序 0…1。 */
    static float gone(float exitMs, float totalMs, float order) {
        return exitMs < 0f ? 0f : clamp01((exitMs / totalMs - 0.38f * clamp01(order)) / 0.62f);
    }

    // ==================== 基础 ====================

    static float smooth(float v) {
        return v * v * (3f - 2f * v);
    }

    /** 一开始快、渐渐停住。 */
    static float settle(float v) {
        float u = 1f - v;
        return 1f - u * u * u;
    }

    static float clamp01(float v) {
        return v < 0f ? 0f : Math.min(v, 1f);
    }
    private static final float ENTRY_MS = 750f, ENTRY_STAGGER_MS = 35f, ENTRY_STAGGER_MAX_MS = 600f;
    private static final float ENTRY_LEAD_MS = 100f, ENTRY_RUSH_MS = 280f, GLIDE_MS = 320f;

    public static float entry(float elapsedMs, int index, float appearAt) {
        float own = clamp01((elapsedMs - Math.min(index * ENTRY_STAGGER_MS, ENTRY_STAGGER_MAX_MS)) / ENTRY_MS);
        float rushed = clamp01((elapsedMs - (appearAt - ENTRY_LEAD_MS - ENTRY_RUSH_MS)) / ENTRY_RUSH_MS);
        return Math.max(own, Math.min(rushed, clamp01(elapsedMs / ENTRY_RUSH_MS)));
    }

    static float area(float t) {
        if (t <= -GLIDE_MS) return 0f;
        if (t >= GLIDE_MS) return t;
        double u = t / GLIDE_MS;
        return (float) (GLIDE_MS * 0.5 * (u + 1.0 + (u * u - 1.0) * 0.5 - (Math.cos(Math.PI * u) + 1.0) / (Math.PI * Math.PI)));
    }

    public static float random(float seed) {
        float v = (float) Math.abs(Math.sin(seed * 12.9898 + 4.1) * 43758.5453);
        return v - (float) Math.floor(v);
    }
}
