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
    static final int SIZE = 172032, OVERLAP = SIZE / 4, HOP = SIZE - OVERLAP;
    private static final int RATE = 44100;
    private static final int[] ORDER = {1, 2, 3, 0}; // 模型输出鼓、贝斯、其他、人声，播放器以贝斯为首
    private FoliaMusicSeparator() {}

    public static final class Missing extends IOException {
        Missing() { super("缺少分轨组件 · 点击下载仅安装缺少的模型或运行包"); }
    }

    interface Model extends AutoCloseable {
        void infer(float[] input, float[][] output) throws Exception;
        @Override void close();
    }

    public static void separate(Path source, Path target, int frames, CancellationToken cancel,
                                IntConsumer progress) throws Exception {
        cancel.throwIfCancelled();
        if (!FoliaModelManager.runtimeReady() || !FoliaModelManager.verifiedStems()) throw new Missing();
        cancel.throwIfCancelled();
        File weights = FoliaModelManager.path(FoliaModelManager.Kind.HTDEMUCS);
        int priority = FoliaInferenceBudget.lowerCurrentThread();
        try (Model model = FoliaModelManager.preferOnnxInference() ? new Android(weights)
                : desktop(FoliaModelManager.pythonExecutable(), weights, cancel)) {
            stream(source, target, frames, cancel, progress, model);
        } finally {
            FoliaInferenceBudget.restoreCurrentThread(priority);
        }
    }

    static void stream(Path source, Path target, int frames, CancellationToken cancel,
                       IntConsumer progress, Model model) throws Exception {
        try (var decoder = FfmpegAudioDecoder.open(AudioInput.file(source), OutputSpec.stereo(RATE), cancel);
             RandomAccessFile file = new RandomAccessFile(target.toFile(), "rw")) {
            file.setLength(0);
            file.write(header(0));
            float[] batch = new float[2 * SIZE];
            float[][] prediction = new float[4][SIZE], tail = new float[4][OVERLAP];
            ByteBuffer encoded = ByteBuffer.allocate(SIZE * 8).order(ByteOrder.LITTLE_ENDIAN);
            PcmBlock block = new PcmBlock(8192, 2);
            int pos = 0, count = 0, carried = 0, written = 0;
            int expected = (int) Math.round(frames * (RATE / 48000.0));
            for (;;) {
                cancel.throwIfCancelled();
                int n = carried;
                while (n < SIZE) {
                    if (pos == count) {
                        count = decoder.read(block);
                        pos = 0;
                        if (count < 0) break;
                    }
                    int take = Math.min(SIZE - n, count - pos);
                    for (int i = 0; i < take; i++) {
                        batch[n + i] = block.samples()[(pos + i) * 2];
                        batch[SIZE + n + i] = block.samples()[(pos + i) * 2 + 1];
                    }
                    n += take;
                    pos += take;
                }
                if (written + n > expected + 40) throw new IOException("歌曲长度与播放时间轴不一致");
                boolean last = n < SIZE;
                if (n > carried) {
                    Arrays.fill(batch, n, SIZE, 0);
                    Arrays.fill(batch, SIZE + n, 2 * SIZE, 0);
                    cancel.throwIfCancelled();
                    model.infer(batch, prediction);
                    cancel.throwIfCancelled();
                }
                int emit = last ? n : HOP;
                encoded.clear();
                for (int i = 0; i < emit; i++) {
                    float blend = i < carried ? i / (float) (OVERLAP - 1) : 1;
                    for (int s : ORDER) {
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
                for (int s = 0; s < 4; s++) System.arraycopy(prediction[s], HOP, tail[s], 0, OVERLAP);
                for (int c = 0; c < 2; c++) System.arraycopy(batch, c * SIZE + HOP, batch, c * SIZE, OVERLAP);
                carried = OVERLAP;
                FoliaInferenceBudget.yieldToGame();
            }
            if (written == 0 || Math.abs(written - expected) > 40) throw new IOException("歌曲长度与播放时间轴不一致");
            file.seek(0);
            file.write(header(written));
        }
    }

    private static byte[] header(int frames) {
        int bytes = frames * 8;
        return ByteBuffer.allocate(68).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x46464952).putInt(60 + bytes).putInt(0x45564157).putInt(0x20746d66).putInt(40)
                .putShort((short) 0xfffe).putShort((short) 4).putInt(RATE).putInt(RATE * 8)
                .putShort((short) 8).putShort((short) 16).putShort((short) 22).putShort((short) 16)
                .putInt(0x33).putInt(1).putInt(0x00100000).putInt(0xaa000080).putInt(0x719b3800)
                .putInt(0x61746164).putInt(bytes).array();
    }

    private static final class Android implements Model {
        final Object session;
        final String input;
        Android(File model) throws Exception {
            if (!FoliaOnnx.available()) throw new IOException("ONNX 运行组件不可用");
            session = FoliaOnnx.createSession(model.getAbsolutePath(), true, 1);
            try {
                input = FoliaOnnx.inputName(session);
                if (!Arrays.equals(new long[]{1, 2, SIZE}, FoliaOnnx.inputShape(session, input)))
                    throw new IOException("模型输入形状不匹配");
            } catch (Exception failure) {
                close();
                throw failure;
            }
        }

        public void infer(float[] samples, float[][] output) throws Exception {
            Object tensor = FoliaOnnx.tensor(samples, new long[]{1, 2, SIZE});
            try {
                float[][][] planes = ((float[][][][]) FoliaOnnx.run(session, input, tensor)[0])[0];
                for (int s = 0; s < 4; s++) for (int i = 0; i < SIZE; i++)
                    output[s][i] = (planes[s][0][i] + planes[s][1][i]) * .5f;
            } finally {
                if (tensor instanceof AutoCloseable resource) resource.close();
            }
        }
        public void close() { FoliaOnnx.closeSession(session); }
    }

    static Model desktop(File python, File weights, CancellationToken token) throws IOException {
        File script = FoliaRunner.script("folia_music_stems.py");
        try {
            int threads = Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() - 2));
            Process child = new ProcessBuilder(python.getAbsolutePath(), script.getAbsolutePath(),
                    weights.getAbsolutePath(), Integer.toString(threads))
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            return new Desktop(child, script, token);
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
        private final byte[] bytes = new byte[SIZE * 8];
        private final ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);

        Desktop(Process process, File script, CancellationToken cancel) {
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
            buffer.asFloatBuffer().put(samples);
            process.getOutputStream().write(bytes);
            process.getOutputStream().flush();
            for (int i = 0; i < 4; i += 2) {
                if (process.getInputStream().readNBytes(bytes, 0, bytes.length) != bytes.length)
                    throw new EOFException("本地分轨进程意外结束");
                buffer.asFloatBuffer().get(output[i]).get(output[i + 1]);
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
