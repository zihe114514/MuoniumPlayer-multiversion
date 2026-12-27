package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas.BloomGlyph;
import com.muoniumplayer.core.rendering.font.TextGlow;
import com.muoniumplayer.core.utils.other.multithreading.LatestWork;

import java.util.concurrent.CompletableFuture;

/** 图集锁内只交接任务。工作线程只接收独占的覆盖度数组或已发布的只读卷积场。 */
final class BloomPrewarm {
    private final LatestWork work = new LatestWork("Muonium-LyricGlow", 1);
    private Job pending;

    /** A new, time-sensitive glyph may supersede this optional pure-Java warmup. */
    void prepareMasks() {
        work.submit(ticket -> {
            for (HuiguangMask mask : HuiguangMask.values()) {
                if (!ticket.current()) return;
                mask.prepare();
            }
        });
    }

    record Mask(float[] coverage, int width, int height, float fontPx, float spread,
                int pad, int inkHeight, float advance) {
        BloomGlyph convolve() {
            var field = TextGlow.prepareBloomGlowField(coverage, width, height, fontPx, spread);
            return field == null ? null : new BloomGlyph(field, pad, inkHeight, advance);
        }
    }

    record Result(BloomGlyph glyph, int[] pixels) {}

    private record Job(char ch, float strength, float spread, int rgb, CompletableFuture<Result> result) {}

    void start(char ch, float strength, float spread, int rgb, Mask mask, BloomGlyph cached) {
        Job job = new Job(ch, strength, spread, rgb, new CompletableFuture<>());
        pending = job;
        work.submit(ticket -> {
            try {
                BloomGlyph glyph = cached != null ? cached : mask.convolve();
                if (glyph == null || !ticket.current()) return;
                int[] pixels = glyph.shade(strength, rgb);
                if (pixels != null && ticket.current()) job.result.complete(new Result(glyph, pixels));
            } finally {
                // 失败也要结束本格，后续字可继续预热。作废的任务无法写入新任务的结果。
                job.result.complete(null);
            }
        });
    }

    boolean pending() {
        return pending != null;
    }

    boolean done() {
        return pending.result.isDone();
    }

    Result poll(char ch, float strength, float spread, int rgb) {
        Job job = pending;
        if (job == null || job.ch != ch || job.strength != strength || job.spread != spread
                || job.rgb != TextGlow.bloomKeyColor(rgb)) return null;
        return job.result.getNow(null);
    }

    void cancel() {
        if (pending == null) return;
        pending = null;
        work.invalidate();
    }
}
