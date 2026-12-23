package com.muoniumplayer.core.input;

/**
 * 「本 mod 自绘输入框此刻正在接收文字」的全局标记。
 *
 * <p>存在的理由：播放快捷键改由树内原始输入（{@code MusicKeybindMixin}；1.20.1 是
 * {@code MusicKeyPolling} 的键态轮询）直接消费后，
 * 不能再靠「没有界面打开」这一原版条件挡住输入框 —— 播放器搜索框、设置搜索框聚焦时，
 * Page Up / 小键盘 +/- 这些键必须照常进输入框，不能顺手切歌。
 * 原版 {@code EditBox} 能被 mixin 直接识别；本项目的 {@code TextField} 是自绘控件，
 * 只能由它自己上报。</p>
 *
 * <p>为什么带过期时间：界面关闭路径不一定都会把焦点置回 false（例如播放器直接
 * {@code displayScreen(null)}）。{@link com.muoniumplayer.core.rendering.entities.impl.TextField}
 * 每帧绘制聚焦输入框时打一次时间戳，读侧只认最近 {@value #STALE_NANOS} 纳秒内的记录，
 * 于是「界面已经不画了」等于「焦点自然失效」，不需要七棵树各自在关闭钩子里补清理。
 * 过期窗口远小于人手按键间隔，关闭界面的第一下按键也不会被吞掉。</p>
 */
public final class TextInputFocus {

    /** 一次绘制之后多久仍算「正在输入」。约 15 帧（60 fps）。 */
    private static final long STALE_NANOS = 250_000_000L;

    private static volatile boolean focused;
    private static volatile long lastDrawnNanos;

    // GUI thread only. The last focused field painted in this frame wins.
    private static boolean collecting;
    private static Caret caret;

    public record Caret(double x, double top, double bottom) {
        public Caret toGui(int scale) {
            return new Caret(Math.round(x / scale), Math.floor(top / scale), Math.ceil(bottom / scale));
        }
    }

    public static void beginFrame() {
        caret = null;
        collecting = true;
    }

    public static boolean collectingCaret() {
        return collecting;
    }

    public static void reportCaret(float[] m, double x, double top, double bottom) {
        if (!collecting) return;
        // Skija includes GUI scale, player scale, translations and panel animations.
        double px = m[0] * x + m[1] * top + m[2];
        double y0 = m[3] * x + m[4] * top + m[5];
        double y1 = m[3] * x + m[4] * bottom + m[5];
        if (Double.isFinite(px) && Double.isFinite(y0) && Double.isFinite(y1) && y1 > y0) {
            caret = new Caret(px, y0, y1);
        }
    }

    public static Caret endFrame() {
        collecting = false;
        Caret result = caret;
        caret = null;
        return result;
    }

    private TextInputFocus() {
    }

    /** 聚焦输入框每帧绘制时调用。 */
    public static void noteFocusedDrawn() {
        focused = true;
        lastDrawnNanos = System.nanoTime();
    }

    /** 输入框失焦时调用；只应由原本聚焦的那个输入框调用。 */
    public static void noteReleased() {
        focused = false;
        lastDrawnNanos = 0L;
    }

    /** 此刻是否有一个自绘输入框正在接收文字。 */
    public static boolean isActive() {
        if (!focused) {
            return false;
        }
        long drawnAt = lastDrawnNanos;
        return drawnAt != 0L && System.nanoTime() - drawnAt < STALE_NANOS;
    }
}
