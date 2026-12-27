package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.utils.logging.LogManager;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Paint;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 墨格和字宽共用的 CPU 预备队列。任务只持有已分离的字形或字体副本，不访问宿主或图集。 */
final class InkPrewarm {
    private static final int LIMIT = 6;
    private static final int MAX_AREA = 256 * 256;
    private final Job[] jobs = new Job[LIMIT];
    private final int[][] spare = new int[LIMIT][];
    private int replace;
    private boolean failed;
    private Metrics metrics;
    private boolean metricsFailed;

    private static final ThreadPoolExecutor RASTER = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(LIMIT), task -> {
                Thread thread = new Thread(task, "Muonium-LyricInk");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });
    static { RASTER.allowCoreThreadTimeOut(true); }

    private static final class Metrics implements Runnable {
        final CFontRenderer.DetachedMetrics ink, glow;
        volatile boolean done, cancelled;
        Throwable failure;

        Metrics(CFontRenderer.DetachedMetrics ink, CFontRenderer.DetachedMetrics glow) {
            this.ink = ink;
            this.glow = glow;
        }

        @Override public void run() {
            try (ink; glow) {
                if (!cancelled && ink != null) ink.measure();
                if (!cancelled && glow != null) glow.measure();
            } catch (RuntimeException | LinkageError error) {
                failure = error;
            } finally {
                done = true;
            }
        }
    }

    boolean measure(CFontRenderer ink, CFontRenderer glow, String text) {
        if (metrics != null || metricsFailed || ink == null) return false;
        CFontRenderer.DetachedMetrics a = null, b = null;
        try {
            a = ink.detachMetrics(text);
            b = glow == null ? null : glow.detachMetrics(text);
            if (a == null && b == null) return false;
            Metrics pending = new Metrics(a, b);
            RASTER.execute(pending);
            metrics = pending;
            return true;
        } catch (RejectedExecutionException busy) {
            return false;
        } catch (RuntimeException | LinkageError error) {
            disableMetrics(error);
            return false;
        } finally {
            if (metrics == null) {
                if (a != null) a.close();
                if (b != null) b.close();
            }
        }
    }

    void acceptMetrics(CFontRenderer ink, CFontRenderer glow) {
        Metrics pending = metrics;
        if (pending == null || !pending.done) return;
        metrics = null;
        if (pending.failure != null) {
            disableMetrics(pending.failure);
            return;
        }
        if (ink != null) ink.acceptMetrics(pending.ink);
        if (glow != null) glow.acceptMetrics(pending.glow);
    }

    private void disableMetrics(Throwable error) {
        metricsFailed = true;
        LogManager.getLogger("MuoniumPlayer/WorldLyrics").warn("批量字宽预热失败，改为逐字测量", error);
    }

    private static final class Job implements Runnable {
        final char ch;
        final int width, height, pad;
        final CFontRenderer.DetachedGlyph glyph;
        final int[] pixels;
        volatile boolean cancelled, done;
        boolean success;
        Throwable failure;

        Job(char ch, int width, int height, int pad, CFontRenderer.DetachedGlyph glyph, int[] pixels) {
            this.ch = ch;
            this.width = width;
            this.height = height;
            this.pad = pad;
            this.glyph = glyph;
            this.pixels = pixels;
        }

        @Override public void run() {
            try (glyph) {
                if (cancelled) return;
                try (Bitmap bitmap = new Bitmap()) {
                    if (!bitmap.allocPixels(ImageInfo.makeN32Premul(width, height))) return;
                    try (Canvas canvas = new Canvas(bitmap); Paint paint = new Paint().setAntiAlias(true).setColor(-1)) {
                        canvas.clear(0);
                        canvas.drawTextBlob(glyph.blob(), pad, pad + glyph.baseline(), paint);
                    }
                    if (cancelled) return;
                    LyricBitmap.atlas(bitmap, width, height, pixels);
                    success = true;
                }
            } catch (RuntimeException | LinkageError error) {
                failure = error;
            } finally {
                done = true;
            }
        }
    }

    int[] acquire(int w, int h) {
        for (int i = 0; i < spare.length; i++) {
            int[] pixels = spare[i];
            if (pixels != null && pixels.length == w * h) {
                spare[i] = null;
                return pixels;
            }
        }
        return new int[w * h];
    }

    void recycle(int[] pixels) {
        if (pixels == null || pixels.length > MAX_AREA) return;
        for (int i = 0; i < spare.length; i++) {
            if (spare[i] == null) {
                spare[i] = pixels;
                return;
            }
        }
        spare[replace] = pixels;
        replace = (replace + 1) % LIMIT;
    }

    boolean hasRoom() {
        if (failed) return false;
        for (Job job : jobs) if (job == null) return true;
        return false;
    }

    boolean offer(CFontRenderer font, char ch, int pad) {
        int index = -1;
        for (int i = 0; i < jobs.length; i++) {
            if (jobs[i] == null) index = i;
            else if (jobs[i].ch == ch) return false;
        }
        if (index < 0 || failed) return false;
        try {
            return start(font, ch, pad, index);
        } catch (RuntimeException | LinkageError error) {
            disable(error);
            return false;
        }
    }

    private boolean start(CFontRenderer font, char ch, int pad, int index) {
        int width = (int) Math.ceil((float) font.getStringWidthD(String.valueOf(ch))) + 2 * pad;
        int height = Math.max(1, font.lineBox()) + 2 * pad;
        if (width <= 2 * pad || width > 256 || height > 256) return false;
        var glyph = font.detachPlainGlyph(ch);
        if (glyph == null) return false;
        try {
            Job job = new Job(ch, width, height, pad, glyph, acquire(width, height));
            RASTER.execute(job);
            jobs[index] = job;
            return true;
        } catch (RejectedExecutionException busy) {
            return false;
        } finally {
            if (jobs[index] == null) glyph.close();
        }
    }

    private void disable(Throwable error) {
        if (failed) return;
        failed = true;
        LogManager.getLogger("MuoniumPlayer/WorldLyrics").warn("墨格预热失败，改为按需生成", error);
    }

    /** 图集锁下只读检查，不等后台任务，不取走像素。更换字体、缩放或页代次时整队失效。 */
    boolean ready(char ch) {
        for (Job job : jobs) {
            if (job != null && job.ch == ch) return job.done && job.success && job.failure == null;
        }
        return false;
    }

    boolean pending(char ch) {
        for (Job job : jobs) {
            if (job != null && job.ch == ch) return !job.done;
        }
        return false;
    }

    /** 只取已完成且尺寸相符的结果。未完成的数组仍归任务独占，不能提前放回池中。 */
    int[] take(char ch, int width, int height, int pad) {
        for (int i = 0; i < jobs.length; i++) {
            Job job = jobs[i];
            if (job == null || job.ch != ch) continue;
            jobs[i] = null;
            if (!job.done) {
                job.cancelled = true;
                return null;
            }
            if (job.failure != null) {
                disable(job.failure);
            } else if (job.success && job.width == width && job.height == height && job.pad == pad) {
                return job.pixels;
            }
            recycle(job.pixels);
            return null;
        }
        return null;
    }

    void cancel() {
        if (metrics != null) metrics.cancelled = true;
        metrics = null;
        for (int i = 0; i < jobs.length; i++) {
            Job job = jobs[i];
            if (job == null) continue;
            jobs[i] = null;
            if (job.done) recycle(job.pixels);
            else job.cancelled = true;
        }
    }

    void reset() {
        cancel();
        java.util.Arrays.fill(spare, null);
        failed = false;
        metricsFailed = false;
    }
}
