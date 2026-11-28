package repackage.processing.sound;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「变速之后唱到源里的哪一帧」的回归测试：{@link WsolaTimeStretch#sourceFrameAt}。
 *
 * <p>伸缩之后读头走的是<b>输出</b>时间轴，它数出来的帧数不再等于歌里唱到哪儿了。进度条、歌词、
 * 一起听的房间同步每帧都要在界面线程上问这个问题，而答案是音频线程在算——所以除了验算术，
 * 还要验「换块的中间状态对提问者不可见」。</p>
 *
 * <p>全部真跑、单线程、确定性：拿内存里的斜坡当素材，顺序读它、<b>边读边问</b>。不启动 Minecraft、
 * 不放声音、不建引擎，也不靠两个线程抢时间窗。</p>
 *
 * <p>问法必须是「读头此刻在哪就问哪」：{@code sourceFrameAt} 只知道<b>当前块及以后</b>的映射，
 * 往回问一个已经读过去的下标，得到的是当前块的起点——那正是 {@code SoundFile.sourcePosition()}
 * 的用法（它永远问读头此刻的位置），也是这些用例的用法。</p>
 */
class WsolaTimeStretchSourceFrameTest {

    private static final int RATE = 44_100;

    /**
     * 素材：第 i 个交织采样的值是 {@code i / 1e6}，读出来就能看出它来自源里的哪一帧的哪个声道。
     * 多声道时长度按声道数放大——下标本身就是交织下标，和产品代码的口径一致。
     */
    private static final class Ramp implements WsolaTimeStretch.Samples {
        private final int length;

        Ramp(int channels, double seconds) {
            this.length = (int) (seconds * RATE) * channels;
        }

        @Override
        public double at(int interleavedIndex) {
            return interleavedIndex < 0 || interleavedIndex >= length ? 0.0 : interleavedIndex / 1e6;
        }

        @Override
        public int length() {
            return length;
        }
    }

    private static WsolaTimeStretch stretch(int channels, double seconds) {
        return new WsolaTimeStretch(new Ramp(channels, seconds), channels, RATE);
    }

    /**
     * 按音频线程的方式把 {@code frames} 帧顺序读完；每读完一帧，记下「输出帧 → 源帧」。
     * 返回的数组第 i 项是读头停在第 i 帧时 {@code sourceFrameAt} 的答案。
     */
    private static double[] play(WsolaTimeStretch s, int channels, int frames) {
        double[] at = new double[frames];
        for (int f = 0; f < frames; f++) {
            for (int c = 0; c < channels; c++) s.read(f * channels + c);
            at[f] = s.sourceFrameAt(f * channels);
        }
        return at;
    }

    @Test
    @DisplayName("还没锚定时问位置得到 0，不会把未初始化的快照当成一块")
    void unanchoredReportsZero() {
        WsolaTimeStretch s = stretch(1, 1.0);
        assertEquals(0.0, s.sourceFrameAt(0), 0.0);
        assertEquals(0.0, s.sourceFrameAt(10_000), 0.0);
    }

    @Test
    @DisplayName("刚锚定、还没产出块：源位置就是锚点本身")
    void anchoredBeforeFirstBlockReportsAnchor() {
        WsolaTimeStretch s = stretch(1, 30.0);
        s.anchor(44_100);
        assertEquals(44_100.0, s.sourceFrameAt(44_100), 0.0, "锚点 1 秒处");
        assertEquals(44_100.0, s.sourceFrameAt(0), 0.0, "锚点之前的输出下标也报锚点");
    }

    @Test
    @DisplayName("锚在 0 与未锚定是两个状态：锚过的会跟着块前进，没锚的永远是 0")
    void anchoredAtZeroIsDistinctFromUnanchored() {
        WsolaTimeStretch fresh = stretch(1, 10.0);
        WsolaTimeStretch anchored = stretch(1, 10.0);
        anchored.anchor(0);
        play(anchored, 1, anchored.getBlockFrames() * 4 + 50);
        assertTrue(anchored.sourceFrameAt(anchored.getBlockFrames() * 4 + 50) > 0.0, "锚定过的必须跟着块前进");
        assertEquals(0.0, fresh.sourceFrameAt(anchored.getBlockFrames() * 4 + 50), 0.0, "没锚定的那个仍然报 0");
    }

    @Test
    @DisplayName("恒等伸缩（1.0×）：源位置 = 输出位置，逐帧精确")
    void identityMapsOneToOne() {
        WsolaTimeStretch s = stretch(1, 10.0);
        s.setTempo(1.0);
        s.anchor(0);
        double[] at = play(s, 1, 20_000);
        for (int out : new int[] {0, 1, 100, 5_000, 19_999}) {
            assertEquals((double) out, at[out], 0.001, "输出帧 " + out);
        }
    }

    /** 读完若干整块后，读头此刻的源位置 ÷ 输出位置应当约等于伸缩因子（接缝搜索会带来一点偏差）。 */
    private static double ratioAt(WsolaTimeStretch s, double tempo, int channels, int blocks) {
        s.setTempo(tempo);
        s.anchor(0);
        int block = s.getBlockFrames();
        double[] at = play(s, channels, block * blocks);
        return at[block * blocks - 1] / (double) (block * blocks - 1);
    }

    @Test
    @DisplayName("2.0×：读头在源里的前进速度是输出位置的两倍")
    void doubleSpeedAdvancesTwiceAsFast() {
        assertEquals(2.0, ratioAt(stretch(1, 120.0), 2.0, 1, 40), 0.02, "40 个块上的平均");
    }

    @Test
    @DisplayName("0.5×：读头在源里的前进速度是输出位置的一半")
    void halfSpeedAdvancesHalfAsFast() {
        assertEquals(0.5, ratioAt(stretch(1, 240.0), 0.5, 1, 40), 0.02, "40 个块上的平均");
    }

    @Test
    @DisplayName("立体声：交织下标换算成帧，左右声道得到同一个源帧")
    void stereoInterleavedIndexConvertsToFrames() {
        WsolaTimeStretch s = stretch(2, 120.0);
        s.setTempo(2.0);
        s.anchor(0);
        int block = s.getBlockFrames();
        double[] at = play(s, 2, block * 40);
        double ratio = at[block * 40 - 1] / (double) (block * 40 - 1);
        assertEquals(2.0, ratio, 0.02, "立体声 2.0×");
        // 同一帧的两个声道下标：左 = f × 2，右 = f × 2 + 1，都应当报同一个源帧（取整后）。
        int f = block * 20;
        double left = s.sourceFrameAt(f * 2);
        double right = s.sourceFrameAt(f * 2 + 1);
        assertEquals((double) Math.round(left), (double) Math.round(right), 0.0, "左右声道报同一个源帧");
    }

    @Test
    @DisplayName("定位之后重新锚定：位置立刻回到新锚点，不残留上一处的块")
    void reanchorResetsPosition() {
        WsolaTimeStretch s = stretch(1, 60.0);
        s.setTempo(2.0);
        s.anchor(0);
        play(s, 1, s.getBlockFrames() * 8);
        assertTrue(s.sourceFrameAt(s.getBlockFrames() * 8 - 1) > 4_000.0, "先在开头变速读一阵，位置应当已经跑远");

        int target = 44_100 * 20;
        s.anchor(target);
        assertEquals((double) target, s.sourceFrameAt(target), 0.0, "重新锚定后报新锚点");
        assertEquals((double) target, s.sourceFrameAt(0), 0.0, "锚点之前的下标也报新锚点");
    }

    /**
     * 这一条验的是「块起点与源位置必须一起对提问者可见」，<b>确定性地</b>复现那个中间状态。
     *
     * <p>换块时音频线程做两件事：{@code blockBase += block.length}（①）、{@code produce()}（②）。
     * ①之后 ②的末尾之前，{@code blockBase} 已经是<b>新块</b>的起点，而 {@code blockSourceFrame} 还是<b>上一块</b>的
     * 源位置。界面线程此刻来问，分开读这两个字段算出来的就是上一块的源位置——比真实位置<b>落后一整块</b>，
     * 进度条往回跳一下再往前。把两者打包进一个 {@code volatile}、只在 ②末尾发布，提问者就拿不到那个中间状态。</p>
     *
     * <p>不靠两个线程抢这几纳秒的窗口——那样做碰运气：第一版就是多线程的，突变检验（把实现改回
     * 「分开读两个普通字段」）它照样全绿。{@code produce()} 一进来中间状态就已经成立，而它会去读素材；
     * 让素材在<b>那一次</b> {@code at()} 调用里回头问 {@code sourceFrameAt}，就正好停在窗口里。</p>
     */
    @Test
    @DisplayName("换块的中间状态对提问者不可见：不会答出上一块的源位置")
    void blockBoundaryIsPublishedAtomically() {
        // 素材在被读的中途要回头问被测对象，而它在自己的构造器里——用一格数组转个弯。
        final WsolaTimeStretch[] self = new WsolaTimeStretch[1];
        final int[] head = new int[1];              // 读头此刻的输出下标
        final boolean[] askNext = new boolean[1];   // 「下一次取数时提问」的开关
        final double[] answers = new double[8];     // 每个块边界上的回答
        final int[] count = new int[1];

        WsolaTimeStretch.Samples probing = new WsolaTimeStretch.Samples() {
            @Override
            public double at(int interleavedIndex) {
                if (askNext[0]) {
                    askNext[0] = false;             // 只在这一块产出的第一次取数时问
                    answers[count[0]++] = self[0].sourceFrameAt(head[0]);
                }
                return interleavedIndex / 1e6;
            }

            @Override
            public int length() {
                return RATE * 120;
            }
        };
        WsolaTimeStretch s = new WsolaTimeStretch(probing, 1, RATE);
        self[0] = s;
        s.setTempo(1.0);
        s.anchor(0);
        int block = s.getBlockFrames();

        // 从 0 顺序读（跳着读会触发重锚，边界就挪了）。每读完一帧看一眼是否跨块了：
        // 跨块那一帧的 read() 内部会调 produce()，所以开关要在 read() <b>之前</b>打开。
        for (int f = 0; f < block * 7; f++) {
            head[0] = f;
            if (f > 0 && f % block == 0 && count[0] < answers.length) askNext[0] = true;
            s.read(f);
        }

        assertTrue(count[0] >= 4, "素材没有在换块时被提问到（" + count[0] + " 次）——测试夹具失效");
        // 恒等伸缩下真实源位置 = 输出位置。中间状态若可见，答案恰好落后一整块。
        for (int i = 0; i < count[0]; i++) {
            double lag = (i + 1) * (double) block - answers[i];
            assertTrue(lag < 1.0, "第 " + (i + 1) + " 个块边界读到了中间状态：问 " + ((i + 1) * block)
                    + " 答 " + (long) answers[i] + "，落后 " + (long) lag + " 帧（块长 " + block + "）");
        }
    }

    @Test
    @DisplayName("锚定标志、-1 哨兵与大下标在快照里不串位")
    void snapshotPackingSurvivesExtremes() {
        WsolaTimeStretch s = stretch(1, 7200.0);
        s.anchor(0);
        play(s, 1, 1);
        assertEquals(0.0, s.sourceFrameAt(0), 0.0, "第一块从源 0 开始");

        // 一个很大的锚点（约 1 小时）：高位不能溢出到「已锚定」标志里。
        int big = RATE * 3600;
        s.anchor(big);
        assertEquals((double) big, s.sourceFrameAt(big), 0.0, "大锚点原样还原");
        assertEquals((double) big, s.sourceFrameAt(0), 0.0, "锚点之前的下标报锚点");
    }
}
