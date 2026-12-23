package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.core.audio.ffmpeg.AudioInput;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegAudioDecoder;
import com.muoniumplayer.core.audio.ffmpeg.OutputSpec;
import com.muoniumplayer.core.audio.ffmpeg.PcmBlock;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.SequenceInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** 本曲的可随机访问素材。后台准备 PCM 页，音频线程无需读文件或等待预取。 */
final class StageMaterial {
    static final int RATE = 48_000;
    static final int SHIFT = 14, PAGE = 1 << SHIFT;
    private static final String[] STEM_FILES = {"bass", "other", "vocals", "drums"};
    private static final long MAX_BYTES = 256L << 20;
    final boolean stems;
    final boolean ai;
    final int frames;
    final int channels;
    final String description;
    private final Track[] tracks;
    private final Live live;
    private volatile StemPageCache cache;
    private StemPageCache.Window rendering;
    volatile boolean withdrawn;

    // 每个音频块只读一次就绪区间。提前留足 20 ms 淡出，恢复时等到至少半秒连续样本。
    boolean playable(int start, int count, boolean playing) {
        if (withdrawn) return false;
        StemPageCache current = cache;
        if (current != null) {
            rendering = current.acquire(start);
            tracks[0].pcm = rendering.pcm();
        }
        int end = availableEnd(start);
        return end == frames || end - start >= count + (playing ? 960 : RATE / 2);
    }

    private StageMaterial(Track[] tracks, int frames, int channels) {
        this(tracks, frames, channels, false);
    }

    private StageMaterial(Track[] tracks, int frames, int channels, boolean ai) {
        this(tracks, frames, channels, ai, null);
    }

    static StageMaterial streaming(int frames, Profile profile) throws IOException {
        PortableStemCache.checkBudget(frames, profile);
        return new StageMaterial(new Track[]{new Track(profile.channels, frames, true)}, frames,
                profile.channels, true, new Live(profile, frames));
    }

    private StageMaterial(Track[] tracks, int frames, int channels, boolean ai, Live live) {
        this.live = live;
        this.ai = ai;
        this.tracks = tracks;
        this.frames = frames;
        this.channels = channels;
        stems = tracks.length == 4;
        description = (ai ? (channels == 6 ? "AI 六轨" : "AI 四轨") : stems ? "原始分轨 · 4 轨" : channels == 6 ? "原生 5.1 · 四箱下混" : "原生四声道")
                + " · " + ((long) frames * channels * 2 >> 20) + " MiB";
    }

    // 仅工作线程写。重叠区等左右两块都到达才发布，此后不再修改已发布的样本。
    private static final class Live {
        final Profile profile;
        final boolean[] loaded;
        PcmBlock scratch;
        volatile int[] ranges = new int[0];

        Live(Profile profile, int frames) {
            this.profile = profile;
            int length = (int) Math.round(frames * 147.0 / 160);
            loaded = new boolean[profile.windows(length)];
        }

        void publish(int i, int frames) {
            loaded[i] = true;
            int[] pairs = new int[loaded.length * 2];
            int n = 0;
            for (int k = 0; k < loaded.length; k++) {
                if (!loaded[k]) continue;
                pairs[n++] = k == 0 ? 0 : at(k * profile.hop + profile.overlap);
                while (k + 1 < loaded.length && loaded[k + 1]) k++;
                pairs[n++] = k == loaded.length - 1 ? frames : at((k + 1) * profile.hop);
            }
            ranges = java.util.Arrays.copyOf(pairs, n);
        }
    }

    private static int at(int frame) { return (int) Math.round(frame * 160.0 / 147); }

    int availableEnd(int frame) {
        if (rendering != null) return rendering.available(frame);
        if (live == null) return frames;
        int[] ranges = live.ranges;
        for (int i = 0; i < ranges.length; i += 2) {
            if (frame < ranges[i]) break;
            if (frame < ranges[i + 1]) return ranges[i + 1];
        }
        return frame;
    }

    void append(int index, byte[] pcm, int bytes, CancellationToken cancel) throws IOException {
        Profile p = live.profile;
        int from = index * p.hop;
        // 向前补至 147 的整数倍，使每次 swresample 与整曲 160:147 的相位相同。
        int pad = from % 147, stride = channels * 2;
        byte[] prefix = new byte[68 + pad * stride];
        byte[] header = com.muoniumplayer.automix.inference.FoliaMusicSeparator.header(p, pad + bytes / stride);
        System.arraycopy(header, 0, prefix, 0, header.length);
        int base = at(from - pad), start = at(from);
        int left = at(from + p.overlap), right = at(from + p.hop);
        boolean last = index == live.loaded.length - 1;
        int end = last ? frames : at(from + p.size);
        Track track = tracks[0];
        // 直接拼接小文件头和可复用模型输出，避免六轨每块额外复制约 4 MiB。
        try (var wave = new SequenceInputStream(new ByteArrayInputStream(prefix), new ByteArrayInputStream(pcm, 0, bytes));
             var decoder = FfmpegAudioDecoder.open(AudioInput.sequential(wave, prefix.length + bytes),
                     new OutputSpec(RATE, null), cancel)) {
            if (decoder.info().outputChannels() != channels || decoder.outputChannelMask() != p.mask)
                throw new IOException("分轨块声道不匹配");
            if (live.scratch == null) live.scratch = new PcmBlock(PAGE, channels);
            PcmBlock block = live.scratch;
            int pos = base;
            for (int n; (n = decoder.read(block)) >= 0;) {
                cancel.throwIfCancelled();
                for (int f = 0; f < n; f++, pos++) {
                    if (pos < start || pos >= end) continue;
                    double t = 1;
                    if (pos < left && index > 0 && live.loaded[index - 1])
                        t = (pos - start) / (double) (left - start - 1);
                    else if (pos >= right && !last && live.loaded[index + 1])
                        t = (end - pos - 1) / (double) (end - right - 1);
                    short[] page = track.page(pos);
                    int offset = (pos & (PAGE - 1)) * channels;
                    for (int c = 0; c < channels; c++) {
                        double v = block.samples()[f * channels + c] * 32768.0;
                        if (!Double.isFinite(v)) throw new IOException("分轨电平异常");
                        int old = page[offset + c];
                        page[offset + c] = (short) Math.round(Math.max(-32767, Math.min(32767, old + t * (v - old))));
                    }
                }
            }
            if (pos < end - (last ? 1 : 0) || pos > end + 1) throw lengthError("AI 分轨块");
            if (pos < end) track.page(pos);
        }
        live.publish(index, frames);
    }

    static StageMaterial load(Path selected, int frames, CancellationToken cancel) throws IOException {
        if (frames < 1) throw new IOException("无法取得歌曲总帧数");
        String name = selected.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 1) throw new IOException("请选择音频文件");
        String suffix = name.substring(dot);
        if (!switch (suffix.toLowerCase(Locale.ROOT)) {
            case ".flac", ".wav", ".aif", ".aiff" -> true;
            default -> false;
        }) throw new IOException("请选择 WAV、FLAC 或 AIFF 素材");
        boolean stems = name.substring(0, dot).equalsIgnoreCase("vocals");
        Track[] tracks = new Track[stems ? 4 : 1];
        long budget = Math.min(MAX_BYTES, Runtime.getRuntime().maxMemory() / 10);
        int channels = 0;
        for (int i = 0; i < tracks.length; i++) {
            cancel.throwIfCancelled();
            Path file = stems && i != 2 ? selected.resolveSibling(STEM_FILES[i] + suffix) : selected;
            if (!Files.isRegularFile(file)) throw new IOException("缺少 " + file.getFileName());
            try (var decoder = FfmpegAudioDecoder.open(AudioInput.file(file), new OutputSpec(RATE, null), cancel)) {
                var info = decoder.info();
                int count = info.outputChannels();
                if (stems && (count < 1 || count > 2)) throw new IOException("每条分轨应为单声道或立体声");
                if (!stems && !supported(count, decoder.outputChannelMask())) {
                    throw new IOException("需要带声道布局的四声道或 5.1 文件，四轨请选 vocals 文件");
                }
                channels += count;
                long bytes = (long) frames * channels * 2;
                if (bytes > budget || (long) frames * count * 2 > Runtime.getRuntime().freeMemory()
                        + Runtime.getRuntime().maxMemory() - Runtime.getRuntime().totalMemory() - (64L << 20)) {
                    throw new IOException("本曲分轨超出内存预算，请使用较短或单声道素材");
                }
                tracks[i] = decode(decoder, count, frames, file.getFileName().toString(), cancel);
            }
        }
        return new StageMaterial(tracks, frames, channels);
    }

    static boolean supported(int count, long mask) {
        return (count == 4 && (mask == 0x33 || mask == 0x603))
                || (count == 6 && (mask == 0x3f || mask == 0x60f));
    }

    static StageMaterial ai(Path file, int frames, CancellationToken cancel, Profile profile) throws IOException {
        PortableStemCache.checkBudget(frames, profile);
        try (var decoder = FfmpegAudioDecoder.open(AudioInput.file(file), new OutputSpec(RATE, null), cancel)) {
            if (decoder.info().outputChannels() != profile.channels || decoder.outputChannelMask() != profile.mask)
                throw new IOException("分轨缓存声道不匹配");
            Track packed = decode(decoder, profile.channels, frames, "AI 分轨", cancel, 2);
            return new StageMaterial(new Track[]{packed}, frames, profile.channels, true);
        }
    }

    static boolean paged(int frames) { return frames > 4 * StemPageCache.GROUP; }

    static StageMaterial cached(Path file, int frames, CancellationToken cancel, Profile profile, int cursor)
            throws IOException {
        if (!paged(frames)) return ai(file, frames, cancel, profile);
        var cache = new StemPageCache(file, profile, frames, cursor, null, cancel);
        Track track = new Track(profile.channels, frames, true);
        StageMaterial material = new StageMaterial(new Track[]{track}, frames, profile.channels, true);
        material.cache = cache;
        material.rendering = cache.acquire(cursor);
        track.pcm = material.rendering.pcm();
        return material;
    }

    // 整曲原子发布后不再写入 live。复用当前播放区的页，下一次音频块交接时释放其余历史。
    void finish(Path file, int cursor, CancellationToken cancel) throws IOException {
        live.scratch = null;
        if (paged(frames)) cache = new StemPageCache(file, live.profile, frames, cursor, tracks[0].pcm, cancel);
    }

    String maintain() {
        var current = cache;
        if (current == null) return null;
        current.tick();
        return current.failure();
    }

    void stopPaging() {
        var current = cache;
        if (current != null) current.stop();
    }

    /** AI 缓存内部顺序是贝斯、其他、人声、鼓，六轨再加吉他和钢琴，每轨为一个单独的点声源。 */
    void points(int frame, double[] values) {
        short[] page = tracks[0].pcm[frame >> SHIFT];
        int base = (frame & (PAGE - 1)) * channels;
        for (int i = 0; i < channels; i++) values[i] = page[base + i] * (1f / 16383);
    }

    void portablePoints(int frame, double[] values, int count) {
        points(frame, values);
        if (count == 4 && channels == 6) values[1] += values[4] + values[5];
    }

    private static Track decode(FfmpegAudioDecoder decoder, int channels, int frames, String label,
                                CancellationToken cancel) throws IOException {
        return decode(decoder, channels, frames, label, cancel, 1);
    }

    private static Track decode(FfmpegAudioDecoder decoder, int channels, int frames, String label,
                                CancellationToken cancel, int scale) throws IOException {
        Track track = new Track(channels, frames);
        PcmBlock block = new PcmBlock(PAGE, channels);
        int pos = 0;
        for (int n; (n = decoder.read(block)) >= 0;) {
            cancel.throwIfCancelled();
            if (n > frames + 48 - pos) throw lengthError(label);
            for (int f = 0; f < n && pos + f < frames; f++) {
                int index = pos + f;
                short[] page = track.pcm[index >> SHIFT];
                int base = (index & (PAGE - 1)) * channels;
                for (int c = 0; c < channels; c++) {
                    float sample = block.samples()[f * channels + c] * scale;
                    if (!Float.isFinite(sample) || Math.abs(sample) > 2) throw new IOException(label + " 电平异常");
                    // 保留 6 dB 峰值余量，按声道量化。最后仍有主输出保护。
                    page[base + c] = (short) Math.round(sample * 16383);
                }
            }
            pos += n;
        }
        if (pos == 0 || Math.abs(pos - frames) > 48) throw lengthError(label);
        return track;
    }

    private static IOException lengthError(String label) {
        return new IOException(label + " 与当前歌曲时长不符，请导出相同起点和长度的素材");
    }

    private static final class Track {
        short[][] pcm;
        final int channels;
        Track(int channels, int frames) { this(channels, frames, false); }
        Track(int channels, int frames, boolean lazy) {
            this.channels = channels;
            pcm = new short[(frames + PAGE - 1) >> SHIFT][];
            if (lazy) return;
            for (int i = 0; i < pcm.length; i++) pcm[i] = new short[channels * Math.min(PAGE, frames - i * PAGE)];
        }
        short[] page(int f) {
            int i = f >> SHIFT;
            if (pcm[i] == null) pcm[i] = new short[channels * PAGE];
            return pcm[i];
        }
        float sample(int f, int c) {
            return pcm[f >> SHIFT][(f & (PAGE - 1)) * channels + c] * (1f / 16383);
        }
    }

    /** 左右主箱、两台附加箱。原始立体声分轨可保持 L/R 送主扩，也可折为独立点源。 */
    void split(int frame, double[] gains, double[] out) {
        double l = 0, r = 0, a = 0, b = 0;
        if (stems) {
            for (int i = 0; i < 4; i++) {
                Track t = tracks[i];
                double x = t.sample(frame, 0) * gains[i];
                double y = t.channels == 1 ? x : t.sample(frame, 1) * gains[i];
                double point = (x + y) * .5;
                l += x;
                r += y;
                out[i] = point;
            }
            // 每个 SpeakerVoice 自带 1/2 余量。四点模式中每条轨只出现一次。
            for (int i = 0; i < 4; i++) out[i] *= 1.6;
            out[4] = l;
            out[5] = r;
        } else {
            Track t = tracks[0];
            l = t.sample(frame, 0);
            r = t.sample(frame, 1);
            if (channels == 6) {
                double center = .70710678 * t.sample(frame, 2) + .25 * t.sample(frame, 3);
                l = (l + center) * .65;
                r = (r + center) * .65;
            }
            a = t.sample(frame, channels - 2) * gains[2];
            b = t.sample(frame, channels - 1) * gains[3];
            out[0] = l * gains[0] * .8;
            out[1] = r * gains[1] * .8;
            out[2] = a * .8;
            out[3] = b * .8;
            out[4] = out[0] + out[2] * .70710678;
            out[5] = out[1] + out[3] * .70710678;
        }
    }
}
