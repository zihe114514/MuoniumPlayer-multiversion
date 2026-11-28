package com.muoniumplayer.core.ncm.music;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 用户设定的播放速度、音调与音调同步——<b>播放器的状态，不是某一首歌的</b>。
 *
 * <p>对应 SPlayer 的 {@code status.speed / pitch / pitchSync}。切歌后继续生效，与参考实现一致；
 * 不持久化，重启回到默认。</p>
 *
 * <h3>与 {@link AudioPlayer} 上速度的关系</h3>
 * <p>deck 上实际生效的速度可能不等于这里的值：AUTOMIX 交接会把出场曲的速度拉弯到进场曲的节拍。
 * 所以这里存的是<b>用户想要的</b>，deck 存的是<b>此刻在放的</b>；交接结束、deck 被复位时回到用户值，
 * 而不是被写死成 1.0。一起听房间里则整套不生效，见 {@link CloudMusic#applyPlaybackSpeedToActiveDecks()}。</p>
 *
 * <h3>线程</h3>
 * <p>界面线程写、任意线程读，三个字段都是 {@code volatile}。监听器在写入线程上同步回调，
 * 所以回调里不要做重活。本类只是一个带监听器的值容器：不认识 deck，也不认识房间、直播这些
 * 播放运行态——那些判定在 {@link CloudMusic}，把值推到声音上的也是它登记的监听器。</p>
 */
public final class PlaybackSpeed {

    /** 用户速度、音调或同步开关变了。参数是变化后的三个值。 */
    @FunctionalInterface
    public interface Listener {
        void onChanged(float speed, int semitones, boolean pitchSync);
    }

    private static volatile float speed = 1.0f;
    private static volatile int semitones = 0;
    private static volatile boolean pitchSync = true;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private PlaybackSpeed() {
    }

    public static void addListener(Listener listener) {
        if (listener != null) LISTENERS.addIfAbsent(listener);
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    /** 用户设定的速度，恒在 {@code [0.5, 2.0]} 且对齐 0.05。 */
    public static float speed() {
        return speed;
    }

    /** 用户设定的音调偏移，单位半音，恒在 {@code [-12, 12]}。 */
    public static int semitones() {
        return semitones;
    }

    /** 变速时是否保持原音调。 */
    public static boolean isPitchSynced() {
        return pitchSync;
    }

    /** 速度、音调、同步是否全为默认。 */
    public static boolean isIdentity() {
        return PlaybackSpeedMath.isIdentity(speed, semitones, pitchSync);
    }

    /** 设定速度。非法值按 1.0 处理，范围外夹到边界。返回是否发生了变化。 */
    public static boolean setSpeed(float value) {
        float next = PlaybackSpeedMath.sanitizeSpeed(value);
        if (PlaybackSpeedMath.sameSpeed(next, speed)) return false;
        speed = next;
        notifyChanged();
        return true;
    }

    /** 设定音调偏移（半音）。返回是否发生了变化。 */
    public static boolean setSemitones(int value) {
        int next = PlaybackSpeedMath.sanitizeSemitones(value);
        if (next == semitones) return false;
        semitones = next;
        notifyChanged();
        return true;
    }

    /** 开关音调同步。返回是否发生了变化。 */
    public static boolean setPitchSynced(boolean value) {
        if (value == pitchSync) return false;
        pitchSync = value;
        notifyChanged();
        return true;
    }

    /** 恢复默认：1.0 / 0 半音 / 同步开。只通知一次；本来就是默认时不通知。 */
    public static boolean reset() {
        if (isIdentity()) return false;
        speed = 1.0f;
        semitones = 0;
        pitchSync = true;
        notifyChanged();
        return true;
    }

    private static void notifyChanged() {
        float s = speed;
        int p = semitones;
        boolean sync = pitchSync;
        for (Listener listener : LISTENERS) {
            try {
                listener.onChanged(s, p, sync);
            } catch (RuntimeException ignored) {
                // 一个监听器出错不能打断其余监听器。
            }
        }
    }
}
