package com.muoniumplayer.automix.inference;

import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.audio.ffmpeg.*;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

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
        final int size, overlap, hop;
        // 缓存顺序为贝斯、其他、人声、鼓、吉他、钢琴。声道掩码仅用于无下混的 PCM 容器。
        private final int[] order;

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
        void infer(float[] input, float[][] output) throws Exception;
        @Override void close();
    }

    public static void separate(Profile profile, Path source, Path target, int frames, CancellationToken cancel,
                                IntConsumer progress) throws Exception {
        if (!PortablePlatform.SUPPORTED) throw new IOException("随身多音轨仅适用于 Windows x64");
        cancel.throwIfCancelled();
        if (!FoliaModelManager.runtimeReady() || !FoliaModelManager.verifiedStems(profile.kind)) throw new Missing();
        cancel.throwIfCancelled();
        File weights = FoliaModelManager.path(profile.kind);
        while (!INFERENCE.tryAcquire(150, TimeUnit.MILLISECONDS)) cancel.throwIfCancelled();
        int priority = FoliaInferenceBudget.lowerCurrentThread();
        try (Model model = desktop(profile, FoliaModelManager.pythonExecutable(), weights, cancel)) {
            stream(profile, source, target, frames, cancel, progress, model);
        } finally {
            INFERENCE.release();
            FoliaInferenceBudget.restoreCurrentThread(priority);
        }
    }

    static void stream(Profile profile, Path source, Path target, int frames, CancellationToken cancel,
                       IntConsumer progress, Model model) throws Exception {
        int size = profile.size, overlap = profile.overlap, hop = profile.hop, channels = profile.channels;
        try (var decoder = FfmpegAudioDecoder.open(AudioInput.file(source), OutputSpec.stereo(RATE), cancel);
             RandomAccessFile file = new RandomAccessFile(target.toFile(), "rw")) {
            file.setLength(0);
            file.write(header(profile, 0));
            float[] batch = new float[2 * size];
            float[][] prediction = new float[channels][size], tail = new float[channels][overlap];
            ByteBuffer encoded = ByteBuffer.allocate(size * channels * 2).order(ByteOrder.LITTLE_ENDIAN);
            PcmBlock block = new PcmBlock(8192, 2);
            int pos = 0, count = 0, carried = 0, written = 0;
            int expected = (int) Math.round(frames * (RATE / 48000.0));
            for (;;) {
                cancel.throwIfCancelled();
                int n = carried;
                while (n < size) {
                    if (pos == count) {
                        count = decoder.read(block);
                        pos = 0;
                        if (count < 0) break;
                    }
                    int take = Math.min(size - n, count - pos);
                    for (int i = 0; i < take; i++) {
                        batch[n + i] = block.samples()[(pos + i) * 2];
                        batch[size + n + i] = block.samples()[(pos + i) * 2 + 1];
                    }
                    n += take;
                    pos += take;
                }
                if (written + n > expected + 40) throw new IOException("歌曲长度与播放时间轴不一致");
                boolean last = n < size;
                if (n > carried) {
                    Arrays.fill(batch, n, size, 0);
                    Arrays.fill(batch, size + n, 2 * size, 0);
                    cancel.throwIfCancelled();
                    model.infer(batch, prediction);
                    cancel.throwIfCancelled();
                }
                int emit = last ? n : hop;
                encoded.clear();
                for (int i = 0; i < emit; i++) {
                    float blend = i < carried ? i / (float) (overlap - 1) : 1;
                    for (int s : profile.order) {
                        float v = prediction[s][i];
                        if (n == carried) v = tail[s][i];
                        else if (i < carried) v = tail[s][i] + (v - tail[s][i]) * blend;
                        if (!Float.isFinite(v) || Math.abs(v) > 2) throw new IOException("分轨模型返回异常电平");
                        encoded.putShort((short) Math.round(v * 16383));
                    }
                }
                file.write(encoded.array(), 0, encoded.position());
                written += emit;
                progress.accept((int) Math.min(99, written * 100L / Math.max(1, expected)));
                if (last) break;
                for (int s = 0; s < channels; s++) System.arraycopy(prediction[s], hop, tail[s], 0, overlap);
                for (int c = 0; c < 2; c++) System.arraycopy(batch, c * size + hop, batch, c * size, overlap);
                carried = overlap;
                FoliaInferenceBudget.yieldToGame();
            }
            if (written == 0 || Math.abs(written - expected) > 40) throw new IOException("歌曲长度与播放时间轴不一致");
            file.seek(0);
            file.write(header(profile, written));
        }
    }

    private static byte[] header(Profile profile, int frames) {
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
