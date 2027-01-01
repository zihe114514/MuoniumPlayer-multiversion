package com.muoniumplayer.core.screens.ncm.panels;

/**
 * 重建侧栏时的分布式 FLIP 与差异入场动画：
 * <ul>
 *   <li>完全不变且位置未动的条目（如主页、统计）保持静止、零重绘闪烁；</li>
 *   <li>因上方增删而发生位置变化的条目（缺位自动上补 / 插入让位下移）平滑 FLIP 位移，透明度保持不闪烁；</li>
 *   <li>新插入的条目按语义角色匹配不同风格的分布式入场（轻滑入 / 浮升缩放 / 柔和缩放浮现），不死定一种动作。</li>
 * </ul>
 */
final class SidebarLayoutMotion {
    private static final double DEFAULT_MAX_TRAVEL = 48.0;
    static final double REFLOW_MAX_TRAVEL = 240.0;

    enum EntranceStyle {
        /** 原有默认进场（与单测兼容：从下方 6px 落入）。 */
        DEFAULT(0.0, 6.0, 1.0),
        /** 级联轻滑入：从左侧轻滑入并渐显（适合切源后的平台发现栏目）。 */
        SLIDE_IN(-10.0, 0.0, 1.0),
        /** 轻浮升展开：下方微升 + 轻微缩放（适合歌单与新分组插入）。 */
        RISE_SCALE(0.0, 8.0, 0.95),
        /** 柔和缩放浮现：原地微缩放 + 极轻微上升（适合提示/状态/单条功能项）。 */
        GENTLE_BLOOM(0.0, 3.0, 0.92);

        final double initialOffsetX;
        final double initialOffsetY;
        final double initialScale;

        EntranceStyle(double initialOffsetX, double initialOffsetY, double initialScale) {
            this.initialOffsetX = initialOffsetX;
            this.initialOffsetY = initialOffsetY;
            this.initialScale = initialScale;
        }
    }

    static final class Snapshot {
        final double y;
        final float alpha;
        Snapshot(double y, float alpha) {
            this.y = Double.isFinite(y) ? y : 0.0;
            this.alpha = Float.isFinite(alpha) ? Math.max(0f, Math.min(1f, alpha)) : 1f;
        }
    }
    private final Snapshot previous;
    private final boolean entering;
    private final long delayMillis;
    private final double maxTravel;
    private final EntranceStyle entranceStyle;
    private long startedAt;
    private boolean started;
    private double residual;
    private double offset;
    private double offsetX;
    private double scale = 1.0;
    private float alpha;
    private boolean finished;

    SidebarLayoutMotion(Snapshot previous) {
        this(previous, 0L, DEFAULT_MAX_TRAVEL, EntranceStyle.DEFAULT);
    }

    SidebarLayoutMotion(Snapshot previous, long delayMillis, double maxTravel, EntranceStyle entranceStyle) {
        this.previous = previous;
        this.entering = previous == null;
        this.delayMillis = Math.max(0L, delayMillis);
        this.maxTravel = Math.max(1.0, maxTravel);
        this.entranceStyle = entranceStyle == null ? EntranceStyle.DEFAULT : entranceStyle;
        this.alpha = entering ? 0f : previous.alpha;
        this.scale = entering ? this.entranceStyle.initialScale : 1.0;
    }

    void tick(long now, double targetY, double durationMillis) {
        if (finished) return;
        if (!started) {
            started = true;
            startedAt = now;
            residual = entering ? entranceStyle.initialOffsetY
                    : Math.max(-maxTravel, Math.min(maxTravel, previous.y - targetY));
            if (entering) {
                offset = residual;
                offsetX = entranceStyle.initialOffsetX;
                scale = entranceStyle.initialScale;
            }
        }
        long elapsed = now - startedAt - delayMillis;
        if (elapsed < 0L) {
            if (!entering) {
                offset = residual;
                offsetX = 0.0;
                scale = 1.0;
                alpha = previous.alpha;
            } else {
                offset = residual;
                offsetX = entranceStyle.initialOffsetX;
                scale = entranceStyle.initialScale;
                alpha = 0f;
            }
            return;
        }
        double p = Math.max(0.0, Math.min(1.0, elapsed / Math.max(1.0, durationMillis)));
        double eased = 1.0 - Math.pow(1.0 - p, 3.0);
        offset = residual * (1.0 - eased);
        offsetX = entering ? entranceStyle.initialOffsetX * (1.0 - eased) : 0.0;
        scale = entering ? entranceStyle.initialScale + (1.0 - entranceStyle.initialScale) * eased : 1.0;
        float from = entering ? 0f : previous.alpha;
        alpha = (float) (from + (1.0 - from) * eased);
        finished = p >= 1.0 || (!entering && Math.abs(residual) < .01 && from >= .999f);
        if (finished) {
            offset = 0.0;
            offsetX = 0.0;
            scale = 1.0;
            alpha = 1f;
        }
    }

    double offset() { return offset; }
    double offsetX() { return offsetX; }
    double scale() { return scale; }
    float alpha() { return alpha; }
    boolean isFinished() { return finished; }

    /** 按语义与序号为新增条目挑选分布式入场风格，避免整列死定同一种动画。 */
    static EntranceStyle entranceStyleFor(String rawKey, boolean sourceChanged, int insertionIndex) {
        if (rawKey == null) return EntranceStyle.RISE_SCALE;
        if (rawKey.startsWith("status:") || rawKey.startsWith("hint:")
                || rawKey.equals("nav:qishui-login") || rawKey.equals("nav:qishui-cloud-create")
                || rawKey.equals("nav:qq-playlist-create") || rawKey.equals("nav:bodian-playlist-create")
                || rawKey.equals("nav:spotify-devices")) {
            return EntranceStyle.GENTLE_BLOOM;
        }
        if (rawKey.startsWith("section:")) {
            return sourceChanged ? EntranceStyle.SLIDE_IN : EntranceStyle.RISE_SCALE;
        }
        if (rawKey.startsWith("nav:")) {
            return sourceChanged && (insertionIndex % 3 != 2) ? EntranceStyle.SLIDE_IN : EntranceStyle.RISE_SCALE;
        }
        if (rawKey.startsWith("account:") || rawKey.startsWith("subscribed:")
                || rawKey.startsWith("local:") || rawKey.startsWith("imported:")) {
            return (insertionIndex % 4 == 3) ? EntranceStyle.GENTLE_BLOOM : EntranceStyle.RISE_SCALE;
        }
        return EntranceStyle.RISE_SCALE;
    }

    /** 主页/统计/固定栏目/本地歌单/账号歌单标题跨音源不变；发现、平台歌单、状态行归当前内容源。 */
    static String rowKey(String key, String source) {
        if (key.equals("nav:home") || key.equals("nav:stats") || key.equals("nav:library")
                || key.equals("nav:liked") || key.equals("nav:favorites")
                || key.equals("section:account")
                || key.startsWith("local:") || key.startsWith("imported:")
                || key.equals("section:local") || key.equals("hint:local-empty")) return key;
        return source + ':' + key;
    }
}
