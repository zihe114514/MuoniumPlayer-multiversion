package com.muoniumplayer.core.ncm.music.lyrics;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.PlaybackSession;
import com.muoniumplayer.core.ncm.music.dto.Music;

/** 按歌曲管理歌词来源和手动选择。缓存失效必须先于钉选记录的替换。 */
public final class LyricSelection {
    private LyricSelection() {}

    private static boolean matches(Music music, PlaybackSession session) {
        return music == CloudMusic.currentlyPlaying && LyricRequests.matches(session, music);
    }

    /**
     * @param dropManualPin 是否连带丢掉用户手动钉住的那一条。界面上的「重取歌词」传 {@code true}
     *                      （那就是「上一份结果整个作废」的入口）；换来源只是改偏好，传 {@code false}。
     */
    public static void reload(Music music, boolean dropManualPin) {
        final PlaybackSession session = CloudMusic.currentSession;
        if (!matches(music, session)) return;

        int source = LyricSourceMemory.read(music.getStableKey());
        System.out.println("[Music] 重取歌词: " + music.getStableKey()
                + "（来源 " + LyricSourceMemory.displayName(source) + "）"
                + (dropManualPin && LyricManualMemory.has(music.getStableKey())
                ? "，并丢掉手动钉住的那一条" : ""));
        // 先清缓存、后删钉住记录：缓存键里带着钉住的那一条，记录还在才算得出那个键。
        LyricLoadService.invalidateAll(music);
        if (dropManualPin) LyricManualMemory.clear(music.getStableKey());
        // 用户显式自救 = 负缓存失效信号：不移除的话 loadLyric 入口会被
        // 负缓存守卫直接拦下，「重取歌词/换来源/钉词」三条路全部空转
        LyricRequests.retry(music.getStableKey());
        LyricRequests.request(music, session, null);
    }

    /** 当前这首歌指定的歌词来源；没有正在播放的曲子时返回「自动」。 */
    public static int source(Music current) {
        return current == null ? LyricSourceMemory.AUTO
                : LyricSourceMemory.read(current.getStableKey());
    }

    /**
     * 上一轮实际服务这首歌的来源；界面显示「现在用的是哪个源」用。
     *
     * @return {@link LyricSourceMemory#AMLL} 等具体来源，或 {@code -1} 表示本次进程还没解析过
     */
    public static int servedSource(Music current) {
        return current == null ? -1 : LyricLoadService.servedSource(current.getStableKey());
    }

    /**
     * 指定这首歌的歌词来源并立刻重取。
     *
     * <p>写盘与重取一起做：来源是<b>按歌记住的偏好</b>，切歌回来、重启之后仍然有效，
     * 所以不能在内存里飘着。</p>
     *
     * <p>这里<b>不</b>清手动钉住的那一条：钉住是「这一首用哪份词」的人工确认，比来源偏好更具体，
     * 换库不该把它顺带走。代价是钉住期间换源看不出效果——界面上「歌词同步」那一行会把「已手动
     * 选择 …」显示出来，这本身就是解释。想丢掉那份结果有「取消钉住」与「重取歌词」两个入口。</p>
     */
    public static void setSource(Music music, int source) {
        if (music == null) return;
        LyricSourceMemory.write(music.getStableKey(), LyricSourceMemory.clamp(source));
        reload(music, false);
    }

    /** 在可选来源之间绕圈，{@code forward=false} 时往前一档。 */
    public static void cycleSource(Music music, boolean forward) {
        int current = source(music);
        setSource(music, forward ? LyricSourceMemory.next(current) : LyricSourceMemory.previous(current));
    }

    /** 非当前曲目只落盘。先用旧钉选计算缓存键并失效，再保存新记录。 */
    public static void pin(Music music, LyricSearchHit hit) {
        if (music == null || hit == null) return;

        LyricLoadService.invalidateAll(music);
        LyricManualMemory.Pin pin = hit.toPin();
        LyricManualMemory.write(music.getStableKey(), pin);
        LyricRequests.retry(music.getStableKey());
        System.out.println("[Music/Manual] 钉住歌词 " + pin.describe()
                + " for " + music.getStableKey());

        final PlaybackSession session = CloudMusic.currentSession;
        if (matches(music, session)) {
            LyricRequests.request(music, session, null);
        }
    }

    /** 取消钉住，回到「指定来源 / 自动匹配」的正常链路。 */
    public static void unpin(Music music) {
        if (music == null) return;
        if (!LyricManualMemory.has(music.getStableKey())) return;
        LyricManualMemory.clear(music.getStableKey());
        System.out.println("[Music/Manual] 取消钉住歌词 for " + music.getStableKey());
        reload(music, false);
    }

    /** 当前这首歌钉住的那一条；没有钉过返回 {@code null}。 */
    public static LyricManualMemory.Pin pinned(Music current) {
        return current == null ? null : LyricManualMemory.read(current.getStableKey());
    }
}
