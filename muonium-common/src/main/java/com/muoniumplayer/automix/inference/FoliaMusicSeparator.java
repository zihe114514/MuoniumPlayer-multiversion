package com.muoniumplayer.automix.inference;

import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** 专用于完整歌曲。只有用户请求后才建立会话，推理、拼接与写入全部在后台串行执行。 */
public final class FoliaMusicSeparator {
    static final java.util.concurrent.Semaphore INFERENCE = new java.util.concurrent.Semaphore(1, true);
    private static final int RATE = 44100;

    public enum Profile {
        FOUR(FoliaModelManager.Kind.HTDEMUCS, "四轨", 172032, 0x33, "demucs4-099b5be7-v1-", 1, 2, 3, 0),
        SIX(FoliaModelManager.Kind.HTDEMUCS_6S, "六轨", 343980, 0x3f, "demucs6-7ce55792-v1-", 1, 2, 3, 0, 4, 5);

        public final FoliaModelManager.Kind kind;
        public final String label, prefix;
        public final int channels, mask;
        public final int size, overlap, hop;
        // 缓存顺序为贝斯、其他、人声、鼓、吉他、钢琴。声道掩码仅用于无下混的 PCM 容器。
        final int[] order;

        public int windows(int length) {
            return Math.max(1, (length - overlap + hop - 1) / hop);
        }

        Profile(FoliaModelManager.Kind kind, String label, int size, int mask, String prefix, int... order) {
            this.kind = kind;
            this.label = label;
            this.size = size;
            this.mask = mask;
            this.prefix = prefix;
            this.order = order;
            channels = order.length;
            overlap = size / 8;
            hop = size - overlap;
        }
    }

    private FoliaMusicSeparator() {}

    public static final class Missing extends IOException {
        public Missing() { super("缺少分轨组件 · 点击下载仅安装缺少的模型或运行包"); }
    }

    interface Model extends AutoCloseable {
        default void open() throws Exception {}
        void infer(float[] input, float[][] output) throws Exception;
        default void infer(float[] input, float[][] output, boolean last) throws Exception { infer(input, output); }
        @Override void close();
    }

    /** 块内保留头尾重叠区，所有位置以 44.1 kHz 原点为准。回调只能在分轨工作线程执行。 */
    public interface Blocks {
        boolean restore(int index, byte[] pcm, int bytes) throws Exception;
        void accept(int index, byte[] pcm, int bytes, boolean reused) throws Exception;
    }

    public static void separate(Profile profile, Path source, Path target, int frames, CancellationToken cancel,
                                IntConsumer progress, IntSupplier cursor, Blocks blocks) throws Exception {
        if (!PortablePlatform.SUPPORTED) throw new IOException("随身多音轨仅适用于 Windows x64");
        int priority = FoliaInferenceBudget.lowerCurrentThread();
        try (Model model = new StemSession(profile, cancel, false)) {
            new StemWindows(profile, frames, cancel).run(source, target, progress, cursor, blocks, model);
        } finally {
            FoliaInferenceBudget.restoreCurrentThread(priority);
        }
    }

    public static void prewarm(Profile profile, CancellationToken cancel) throws Exception {
        if (!PortablePlatform.SUPPORTED || !StemSession.headroom(profile)) return;
        try (var session = new StemSession(profile, cancel, true)) {
            session.open();
        }
    }

    public static boolean warm(Profile profile) { return StemSession.warm(profile); }
    public static void releaseIdle() { StemSession.releaseIdle(); }
    public static void shutdown() { StemSession.shutdown(); }

    public static void intro(Profile profile, Path source, int frames, CancellationToken cancel, Blocks blocks)
            throws Exception {
        if (!PortablePlatform.SUPPORTED || !StemSession.headroom(profile)) return;
        try (var session = new StemSession(profile, cancel, true)) {
            new StemWindows(profile, frames, cancel).intro(source, blocks, session);
        }
    }

    static void stream(Profile profile, Path source, Path target, int frames, CancellationToken cancel,
                       IntConsumer progress, Model model) throws Exception {
        new StemWindows(profile, frames, cancel).run(source, target, progress, () -> 0, null, model);
    }

    public static byte[] header(Profile profile, int frames) {
        int stride = profile.channels * 2, bytes = frames * stride;
        return ByteBuffer.allocate(68).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x46464952).putInt(60 + bytes).putInt(0x45564157).putInt(0x20746d66).putInt(40)
                .putShort((short) 0xfffe).putShort((short) profile.channels).putInt(RATE).putInt(RATE * stride)
                .putShort((short) stride).putShort((short) 16).putShort((short) 22).putShort((short) 16)
                .putInt(profile.mask).putInt(1).putInt(0x00100000).putInt(0xaa000080).putInt(0x719b3800)
                .putInt(0x61746164).putInt(bytes).array();
    }

}
