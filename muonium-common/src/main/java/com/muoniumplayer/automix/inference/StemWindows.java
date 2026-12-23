package com.muoniumplayer.automix.inference;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator.*;
import com.muoniumplayer.core.audio.ffmpeg.*;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** 单工作线程。已确定的重叠区只合成一次，窗口顺序不影响混合系数。 */
final class StemWindows {
    private final Profile profile;
    private final int length, stride;
    private final CancellationToken cancel;
    private final boolean[] ready;
    private final ByteBuffer pcm, edge;

    StemWindows(Profile profile, int frames, CancellationToken cancel) {
        this.profile = profile;
        this.cancel = cancel;
        length = (int) Math.round(frames * 147.0 / 160);
        stride = profile.channels * 2;
        ready = new boolean[profile.windows(length)];
        pcm = ByteBuffer.allocate(profile.size * stride).order(ByteOrder.LITTLE_ENDIAN);
        edge = ByteBuffer.allocate(profile.overlap * stride).order(ByteOrder.LITTLE_ENDIAN);
    }

    private int next(int cursor) {
        int current = Math.min(ready.length - 1, Math.max(0, cursor) / profile.hop);
        for (int i = current; i < ready.length; i++) if (!ready[i]) return i;
        for (int i = 0; i < current; i++) if (!ready[i]) return i;
        throw new IllegalStateException();
    }

    void run(Path source, Path target, IntConsumer progress, IntSupplier cursor, Blocks blocks, Model model)
            throws Exception {
        cancel.throwIfCancelled();
        if (length <= 0) throw mismatch();
        try (Input input = new Input(source); RandomAccessFile wav = new RandomAccessFile(target.toFile(), "rw")) {
            wav.setLength(0);
            wav.write(FoliaMusicSeparator.header(profile, length));
            int done = 0;
            // 先恢复所有可用的断点，避免未命中的一块挡住其他位置的播放。
            if (blocks != null) {
                int first = next(cursor.getAsInt());
                for (int k = 0; k < ready.length; k++) {
                    cancel.throwIfCancelled();
                    int i = (first + k) % ready.length;
                    if (blocks.restore(i, pcm.array(), bytes(i))) {
                        publish(wav, i, blocks, true);
                        progress.accept(++done * 99 / ready.length);
                    }
                }
            }
            if (done < ready.length) {
                cancel.throwIfCancelled();
                input.open();
                model.open();
            }
            float[][] prediction = done < ready.length ? new float[profile.channels][profile.size] : null;
            while (done < ready.length) {
                cancel.throwIfCancelled();
                int i = next(cursor.getAsInt());
                predict(input, model, prediction, i, done + 1 == ready.length);
                publish(wav, i, blocks, false);
                progress.accept(++done * 99 / ready.length);
                FoliaInferenceBudget.yieldToGame();
            }
            cancel.throwIfCancelled();
            if (wav.length() != 68L + length * (long) stride) throw mismatch();
        }
    }

    // 只写下一首的原始断点，不创建整曲 WAV，也不持有下一首的播放页。
    void intro(Path source, Blocks blocks, Model model) throws Exception {
        int limit = Math.min(ready.length, profile == Profile.SIX ? 2 : 3);
        int missing = 0;
        for (int i = 0; i < limit; i++) {
            cancel.throwIfCancelled();
            ready[i] = blocks.restore(i, pcm.array(), bytes(i));
            if (!ready[i]) missing++;
        }
        if (missing == 0) return;
        try (Input input = new Input(source)) {
            input.open();
            model.open();
            float[][] prediction = new float[profile.channels][profile.size];
            for (int i = 0; i < limit; i++) {
                if (ready[i]) continue;
                predict(input, model, prediction, i, --missing == 0);
                blocks.accept(i, pcm.array(), bytes(i), false);
                FoliaInferenceBudget.yieldToGame();
            }
        }
    }

    private void predict(Input input, Model model, float[][] prediction, int i, boolean last) throws Exception {
        cancel.throwIfCancelled();
        input.read(i);
        cancel.throwIfCancelled();
        model.infer(input.batch, prediction, last);
        cancel.throwIfCancelled();
        pcm.clear();
        int samples = bytes(i) / stride;
        for (int f = 0; f < samples; f++) {
            for (int s : profile.order) {
                float v = prediction[s][f];
                if (!Float.isFinite(v) || Math.abs(v) > 2) throw new IOException("分轨模型返回异常电平");
                pcm.putShort((short) Math.round(v * 16383));
            }
        }
    }

    private int bytes(int i) {
        return Math.min(profile.size, length - i * profile.hop) * stride;
    }

    private void publish(RandomAccessFile wav, int i, Blocks blocks, boolean reused) throws Exception {
        int n = bytes(i);
        if (blocks != null) blocks.accept(i, pcm.array(), n, reused);
        cancel.throwIfCancelled();
        long start = 68L + i * (long) profile.hop * stride;
        if (i > 0 && ready[i - 1]) blend(wav, start, 0, true);
        if (i + 1 < ready.length && ready[i + 1]) blend(wav, start, profile.hop * stride, false);
        wav.seek(start);
        wav.write(pcm.array(), 0, n);
        ready[i] = true;
    }

    private void blend(RandomAccessFile wav, long start, int offset, boolean left) throws IOException {
        wav.seek(start + offset);
        wav.readFully(edge.array());
        for (int p = 0; p < edge.capacity(); p += 2) {
            int a = edge.getShort(p), b = pcm.getShort(offset + p);
            double t = (p / stride) / (double) (profile.overlap - 1);
            pcm.putShort(offset + p, (short) Math.round(left ? a + (b - a) * t : b + (a - b) * t));
        }
    }

    private static IOException mismatch() { return new IOException("歌曲长度与播放时间轴不一致"); }

    private final class Input implements AutoCloseable {
        private final Path source;
        private float[] batch;
        private PcmBlock block;
        private FfmpegAudioDecoder decoder;
        private int pos, count, position, previous = -2;

        Input(Path source) { this.source = source; }

        void open() throws IOException {
            // 全部窗口命中断点时无需为推理输入分配整块立体声缓冲。
            if (batch == null) {
                batch = new float[profile.size * 2];
                block = new PcmBlock(8192, 2);
            }
            decoder = FfmpegAudioDecoder.open(AudioInput.file(source), OutputSpec.stereo(44100), cancel);
        }

        // 连续窗口复用解码器和输入尾部。跳跃只丢弃源 PCM，不在压缩流上做近似字节定位。
        void read(int index) throws IOException {
            int start = index * profile.hop;
            int carry = index == previous + 1 ? profile.overlap : 0;
            if (carry > 0) {
                for (int c = 0; c < 2; c++)
                    System.arraycopy(batch, c * profile.size + profile.hop, batch, c * profile.size, carry);
            } else if (start < position) {
                close();
                open();
                pos = count = position = 0;
            }
            int n = carry;
            while (n < profile.size) {
                cancel.throwIfCancelled();
                if (pos == count) {
                    count = decoder.read(block);
                    pos = 0;
                    if (count < 0) break;
                }
                if (position < start) {
                    int skip = Math.min(count - pos, start - position);
                    pos += skip;
                    position += skip;
                    continue;
                }
                int take = Math.min(profile.size - n, count - pos);
                for (int f = 0; f < take; f++) {
                    batch[n + f] = block.samples()[(pos + f) * 2];
                    batch[profile.size + n + f] = block.samples()[(pos + f) * 2 + 1];
                }
                n += take;
                pos += take;
                position += take;
            }
            if (index == ready.length - 1) {
                int end = position + Math.max(0, count - pos);
                while (count >= 0 && end <= length + 40) {
                    count = decoder.read(block);
                    if (count > 0) end += count;
                }
                if (Math.abs(end - length) > 40) throw mismatch();
            } else if (n < profile.size) throw mismatch();
            Arrays.fill(batch, n, profile.size, 0);
            Arrays.fill(batch, profile.size + n, 2 * profile.size, 0);
            previous = index;
        }

        public void close() {
            if (decoder != null) decoder.close();
            decoder = null;
        }
    }
}
