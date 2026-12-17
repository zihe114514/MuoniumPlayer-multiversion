package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.core.audio.ffmpeg.AudioInput;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegAudioDecoder;
import com.muoniumplayer.core.audio.ffmpeg.OutputSpec;
import com.muoniumplayer.core.audio.ffmpeg.PcmBlock;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.SequenceInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.FutureTask;

import static com.muoniumplayer.core.ncm.music.acoustics.StageMaterial.PAGE;
import static com.muoniumplayer.core.ncm.music.acoustics.StageMaterial.SHIFT;

/** 已校验的本地分轨 WAV。客户端调度，后台写新页表，合成线程每块只取一次快照。 */
final class StemPageCache {
    // 10 页正好是 1024 个 160:147 周期。两端各多读一个周期供重采样滤波器使用。
    static final int GROUP = 10 * PAGE;
    private static final int INPUT = GROUP / 160 * 147;
    record Window(short[][] pcm, int start, int end) {
        int available(int frame) { return frame >= start && frame < end ? end : frame; }
    }

    private final PortableStemCache.SourceStamp file;
    private final Profile profile;
    private final int frames, length;
    private final CancellationToken cancel = new CancellationToken();
    private volatile int demand;
    private volatile Window ready;
    private volatile String failure;
    private FutureTask<Void> job;
    private final PcmBlock block;

    StemPageCache(Path path, Profile profile, int frames, int cursor, short[][] live,
                  CancellationToken initial) throws IOException {
        file = PortableStemCache.SourceStamp.capture(path);
        this.profile = profile;
        this.frames = frames;
        length = (int) Math.round(frames * 147.0 / 160);
        int stride = 2 * profile.channels;
        if (file.size() != 68L + (long) length * stride) throw new IOException("分轨缓存长度不匹配");
        try (var in = Files.newInputStream(path)) {
            if (!Arrays.equals(in.readNBytes(68), FoliaMusicSeparator.header(profile, length)))
                throw new IOException("分轨缓存格式不匹配");
        }
        block = new PcmBlock(PAGE, profile.channels);
        demand = group(cursor);
        ready = load(demand, live, initial);
    }

    private int group(int frame) { return Math.max(0, Math.min(frames - 1, frame)) / GROUP; }

    Window acquire(int frame) {
        int index = group(frame);
        if (demand != index) demand = index;
        return ready;
    }

    String failure() { return failure; }

    // 单个素材最多一个后台请求。连续拖动只追最新目标，不在合成线程排队或读文件。
    void tick() {
        if (failure != null || cancel.isCancelled() || job != null && !job.isDone()) return;
        int index = demand;
        Window have = ready;
        if (have.start <= index * GROUP && have.end >= Math.min(frames, (index + 2) * GROUP)) return;
        job = BackgroundWork.submitCancellable(() -> {
            try {
                int target = demand;
                Window next = load(target, ready.pcm, cancel);
                if (!cancel.isCancelled() && target == demand) ready = next;
            } catch (IOException | RuntimeException e) {
                if (!cancel.isCancelled()) {
                    failure = "分轨缓存读取失败 · 请重新分轨";
                    System.err.println("[Muonium/Tracks] " + failure + " " + e.getMessage());
                }
            }
        }, BackgroundWork.Priority.PREPARE);
    }

    void stop() {
        cancel.cancel();
        if (job != null) job.cancel(false);
    }

    private Window load(int index, short[][] old, CancellationToken token) throws IOException {
        token.throwIfCancelled();
        int start = index * GROUP, end = Math.min(frames, start + 2 * GROUP);
        short[][] pages = new short[(frames + PAGE - 1) >> SHIFT][];
        int read = start;
        if (old != null && old[start >> SHIFT] != null) {
            read = Math.min(end, start + GROUP);
            if (index > 0 && old[(start - GROUP) >> SHIFT] != null) start -= GROUP;
            int first = start >> SHIFT;
            System.arraycopy(old, first, pages, first, ((read + PAGE - 1) >> SHIFT) - first);
        }
        if (read < end) {
            if (old != null && old[read >> SHIFT] != null) {
                int first = read >> SHIFT;
                System.arraycopy(old, first, pages, first, ((end + PAGE - 1) >> SHIFT) - first);
            } else {
                checkFile();
                decode(pages, read, end, token);
                checkFile();
            }
        }
        return new Window(pages, start, end);
    }

    private void checkFile() throws IOException {
        if (!file.equals(PortableStemCache.SourceStamp.capture(file.path())))
            throw new IOException("分轨缓存已更换");
    }

    private void decode(short[][] pages, int start, int end, CancellationToken token) throws IOException {
        int channels = profile.channels;
        int first = Math.max(0, start / GROUP * INPUT - 147);
        int last = end == frames ? length : Math.min(length, end / GROUP * INPUT + 147);
        byte[] header = FoliaMusicSeparator.header(profile, last - first);
        try (var input = Files.newInputStream(file.path())) {
            input.skipNBytes(68L + (long) first * channels * 2);
            try (var wav = new SequenceInputStream(new ByteArrayInputStream(header), input);
                 var decoder = FfmpegAudioDecoder.open(AudioInput.sequential(wav, 68L + (last - first) * channels * 2L),
                         new OutputSpec(StageMaterial.RATE, null), token)) {
                if (decoder.info().outputChannels() != channels || decoder.outputChannelMask() != profile.mask)
                    throw new IOException("分轨缓存声道不匹配");
                int pos = first / 147 * 160;
                while (pos < end) {
                    token.throwIfCancelled();
                    int n = decoder.read(block);
                    if (n < 0) break;
                    for (int f = Math.max(0, start - pos); f < n && pos + f < end; f++) {
                        int frame = pos + f, page = frame >> SHIFT;
                        if (pages[page] == null) pages[page] = new short[PAGE * channels];
                        short[] dst = pages[page];
                        int base = (frame & (PAGE - 1)) * channels;
                        for (int c = 0; c < channels; c++) {
                            float sample = block.samples()[f * channels + c] * 2;
                            if (!Float.isFinite(sample) || Math.abs(sample) > 2) throw new IOException("分轨电平异常");
                            dst[base + c] = (short) Math.round(sample * 16383);
                        }
                    }
                    pos += n;
                }
                if (pos < end - 1) throw new IOException("分轨缓存提前结束");
                if (pos < end && pages[pos >> SHIFT] == null) pages[pos >> SHIFT] = new short[PAGE * channels];
            }
        }
    }
}
