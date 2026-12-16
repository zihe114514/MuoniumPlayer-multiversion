package com.muoniumplayer.automix.inference;

import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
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
        Missing() { super("缺少分轨组件 · 点击下载仅安装缺少的模型或运行包"); }
    }

    interface Model extends AutoCloseable {
        default void open() throws Exception {}
        void infer(float[] input, float[][] output) throws Exception;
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
        try (Model model = new LazyModel(profile, cancel)) {
            new StemWindows(profile, frames, cancel).run(source, target, progress, cursor, blocks, model);
        } finally {
            FoliaInferenceBudget.restoreCurrentThread(priority);
        }
    }

    // 所有断点都能复用时无需权重、子进程或推理名额。
    private static final class LazyModel implements Model {
        private final Profile profile;
        private final CancellationToken cancel;
        private Model active;
        LazyModel(Profile profile, CancellationToken cancel) {
            this.profile = profile;
            this.cancel = cancel;
        }

        public void open() throws Exception {
            if (active == null) {
                if (!FoliaModelManager.runtimeReady() || !FoliaModelManager.verifiedStems(profile.kind)) throw new Missing();
                while (!INFERENCE.tryAcquire(150, TimeUnit.MILLISECONDS)) cancel.throwIfCancelled();
                try {
                    cancel.throwIfCancelled();
                    active = desktop(profile, FoliaModelManager.pythonExecutable(), FoliaModelManager.path(profile.kind), cancel);
                } finally {
                    if (active == null) INFERENCE.release();
                }
            }
            active.open();
        }

        public void infer(float[] input, float[][] output) throws Exception {
            active.infer(input, output);
        }

        public void close() {
            if (active != null) {
                try { active.close(); } finally { INFERENCE.release(); }
            }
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

    private static Model desktop(Profile profile, File python, File weights, CancellationToken token) throws IOException {
        File script = FoliaRunner.script("folia_music_stems.py");
        try {
            int threads = Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() / 3));
            Process child = new ProcessBuilder(python.getAbsolutePath(), script.getAbsolutePath(),
                    weights.getAbsolutePath(), Integer.toString(threads), Integer.toString(profile.channels))
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            return new Desktop(profile, child, script, token);
        } catch (IOException | RuntimeException error) {
            FoliaRunner.delete(script);
            throw error;
        }
    }

    private static final class Desktop implements Model {
        private final File script;
        private final Process process;
        private final Thread guard;
        private volatile long deadline;
        private final byte[] bytes;
        private final java.nio.FloatBuffer floats;

        Desktop(Profile profile, Process process, File script, CancellationToken cancel) {
            bytes = new byte[profile.size * 8];
            floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
            this.script = script;
            this.process = process;
            guard = new Thread(() -> {
                try {
                    while (process.isAlive()) {
                        long due = deadline;
                        if (cancel.isCancelled() || due != 0 && System.nanoTime() - due >= 0) {
                            process.destroyForcibly();
                            return;
                        }
                        Thread.sleep(150);
                    }
                } catch (InterruptedException done) { Thread.currentThread().interrupt(); }
            }, "Muonium-Stage-Inference-Watch");
            guard.setDaemon(true);
            guard.start();
        }

        public void open() throws IOException {
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
            if (process.getInputStream().read() != 'R') throw new IOException("分轨模型初始化失败");
            deadline = 0;
        }

        public void infer(float[] samples, float[][] output) throws IOException {
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
            floats.clear().put(samples);
            process.getOutputStream().write(bytes);
            process.getOutputStream().flush();
            for (int i = 0; i < output.length; i += 2) {
                if (process.getInputStream().readNBytes(bytes, 0, bytes.length) != bytes.length)
                    throw new EOFException("本地分轨进程意外结束");
                floats.clear().get(output[i]).get(output[i + 1]);
            }
            deadline = 0;
        }

        public void close() {
            guard.interrupt();
            try {
                process.getOutputStream().close();
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly();
            } catch (IOException e) {
                process.destroyForcibly();
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            } finally {
                FoliaRunner.delete(script);
            }
        }
    }
}
