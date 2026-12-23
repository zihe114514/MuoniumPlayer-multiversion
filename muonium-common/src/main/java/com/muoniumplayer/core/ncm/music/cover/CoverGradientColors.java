package com.muoniumplayer.core.ncm.music.cover;

/**
 * 当前播放封面代表色的活动快照（歌词渐变消费）。
 *
 * <p>与 {@link CoverThemePalette} 同形：后台提取线程写入，渲染线程只读不可变克隆；
 * version 单调递增，消费方比对 version 在换封面时只重算一次派生数据。</p>
 *
 * <p><b>换歌必须发布</b>：色板本体挂在曲目对象上（{@code Music#getRepresentativeColors()}），
 * 这份快照才是渲染层真正读的东西。任何一次「这一首开始播」的迁移都要经
 * {@code CoverColors#publishCoverColors(Music)} 发布一次 —— 漏一次，整首歌的歌词渐变
 * 会停在上一首的颜色上（{@link #set} 对空数组静默忽略，不发布会把旧值一直留着）。
 * 新曲目还没有代表色时发布 {@link #clear()}：消费方回到底色，而不是继承上一首。</p>
 */
public final class CoverGradientColors {

    private static volatile int[] colors = new int[0];
    private static volatile int version;

    private CoverGradientColors() {
    }

    // 串行化切歌与后台提取的发布，避免两次 version++ 丢失一次失效通知。读取不加锁。
    public static synchronized void set(int[] palette) {
        if (palette == null || palette.length == 0) return;
        colors = palette.clone();
        version++;
    }

    /**
     * 清空快照并递增 version：换到一首还没有代表色的曲目时用。
     *
     * <p>不清的话渐变会继续用上一首的封面取色，直到下一首成功提取 —— 也就是
     * 「主动切歌后第一首一直跟着上一首变色」的那条路径。</p>
     */
    public static synchronized void clear() {
        colors = new int[0];
        version++;
    }

    public static int[] snapshot() {
        return colors.clone();
    }

    public static int version() {
        return version;
    }
}
