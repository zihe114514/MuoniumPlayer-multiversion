package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.utils.logging.LogManager;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;

import java.util.LinkedHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/** 渲染线程拥有字体和 LRU。工作线程只消费封口的单字指令，在独占的 CPU 位图上栅格化。 */
final class BlossomMasks {
    private static final ThreadPoolExecutor RASTER = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), task -> {
                Thread thread = new Thread(task, "Muonium-BlossomMask");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });
    static { RASTER.allowCoreThreadTimeOut(true); }

    record Mask(Image image, Rect source, Rect target, int width, int height, int pad) {}
    private final LinkedHashMap<Integer, Mask> masks = new LinkedHashMap<>(128, .75f, true);
    private final Integer[] keys = new Integer[512];
    private Batch pending;
    private String upcoming;
    private int cursor, warmOutlined;
    private boolean workerFailed, uploadFailed;
    private final Integer[] uploads = new Integer[8];
    private int uploadCount;

    private Integer key(char c, boolean outline) {
        int key = c + (outline ? 65536 : 0);
        int slot = (c * 31 + (outline ? 257 : 0)) & (keys.length - 1);
        Integer cached = keys[slot];
        if (cached == null || cached != key) keys[slot] = cached = key;
        return cached;
    }

    private record Shape(int width, int height, int pad) {
        static Shape of(CFontRenderer font, String text, float bake) {
            int pad = (int) Math.ceil(3 * bake);
            int width = (int) Math.ceil(font.getStringWidthD(text)) + 2 * pad;
            int height = (int) Math.ceil(WorldLyricsState.LYRIC_SIZE * bake) + 2 * pad;
            return width > 256 || height > 256 ? null : new Shape(width, height, pad);
        }

        boolean draw(Canvas canvas, CFontRenderer font, String text, boolean outline, float bake) {
            try (Paint ink = new Paint().setColor(-1).setAntiAlias(true)) {
                if (outline) ink.setMode(PaintMode.STROKE).setStrokeWidth(.16f * bake);
                return font.drawPlainTextWithPaintOn(canvas, text, pad, pad + 2, ink);
            }
        }

        Mask raster(Predicate<Canvas> draw) {
            try (Bitmap bitmap = new Bitmap()) {
                if (!bitmap.allocPixels(ImageInfo.makeA8(width, height))) return null;
                try (Canvas target = new Canvas(bitmap)) {
                    target.clear(0);
                    if (!draw.test(target)) return null;
                }
                bitmap.setImmutable();
                Image image = Image.makeRasterFromBitmap(bitmap);
                return image == null ? null : new Mask(image, Rect.makeWH(width, height),
                        Rect.makeXYWH(-pad, -pad, width, height), width, height, pad);
            }
        }
    }

    private boolean remember(Integer key, Mask mask) {
        if (mask == null) return false;
        if (masks.putIfAbsent(key, mask) != null) {
            mask.image.close();
            return false;
        }
        if (masks.size() > 256) masks.remove(masks.keySet().iterator().next()).image.close();
        return true;
    }

    Mask get(CFontRenderer font, char c, boolean outline, float bake) {
        Integer key = key(c, outline);
        Mask cached = masks.get(key);
        if (cached != null) return cached;
        // 跳播或后台批次尚未完成时，直接按同一尺寸补画，绝不等待工作线程。
        String text = String.valueOf(c);
        Shape shape = Shape.of(font, text, bake);
        if (shape == null) return null;
        Mask mask = shape.raster(canvas -> shape.draw(canvas, font, text, outline, bake));
        remember(key, mask);
        return mask;
    }

    private record Job(Integer key, Shape shape, Picture picture) {}

    private static final class Batch implements Runnable {
        final Job[] jobs = new Job[8];
        final Mask[] ready = new Mask[jobs.length];
        final CompletableFuture<Mask[]> result = new CompletableFuture<>();
        int count;

        boolean contains(Integer key) {
            for (int i = 0; i < count; i++) if (jobs[i].key.equals(key)) return true;
            return false;
        }

        void closePictures() {
            for (int i = 0; i < count; i++) jobs[i].picture.close();
        }

        void closeMasks() {
            for (Mask mask : ready) if (mask != null) mask.image.close();
        }

        @Override public void run() {
            boolean delivered = false;
            try {
                for (int i = 0; i < count && !result.isCancelled(); i++) {
                    Job job = jobs[i];
                    ready[i] = job.shape.raster(canvas -> {
                        canvas.drawPicture(job.picture);
                        return true;
                    });
                }
                delivered = result.complete(ready);
            } catch (RuntimeException | LinkageError error) {
                result.completeExceptionally(error);
            } finally {
                if (!delivered) closeMasks();
                closePictures();
            }
        }
    }

    void collect() {
        Batch batch = pending;
        if (batch == null || !batch.result.isDone()) return;
        pending = null;
        try {
            Mask[] ready = batch.result.getNow(null);
            for (int i = 0; i < batch.count; i++) {
                Integer key = batch.jobs[i].key;
                if (remember(key, ready[i]) && !uploadFailed && uploadCount < uploads.length)
                    uploads[uploadCount++] = key;
            }
        } catch (java.util.concurrent.CompletionException error) {
            workerFailed = true;
            LogManager.getLogger("MuoniumPlayer/WorldLyrics").warn("花信字形预热失败，改为显示时生成", error);
        }
    }

    /** 借当前设备的微型表面触发 A8 首次采样，随正常批次提交。只排键，失效后不碰旧图。 */
    void prime(Surface target) {
        int count = uploadCount;
        if (count == 0) return;
        uploadCount = 0;
        try (Surface scratch = target.makeSurface(uploads.length, 1)) {
            if (scratch == null) {
                uploadFailed = true;
                return;
            }
            Canvas canvas = scratch.getCanvas();
            canvas.clear(0);
            for (int i = 0; i < count; i++) {
                Mask mask = masks.get(uploads[i]);
                if (mask != null) canvas.drawImage(mask.image, i - mask.width / 2, -mask.height / 2);
            }
        } catch (RuntimeException | LinkageError error) {
            uploadFailed = true;
            LogManager.getLogger("MuoniumPlayer/WorldLyrics").warn("花信字形上传预热失败，改为绘制时上传", error);
        }
    }

    void prewarm(CFontRenderer font, String text, int outlined) {
        collect();
        if (pending != null || workerFailed) return;
        if (text != upcoming || outlined != warmOutlined) {
            upcoming = text;
            warmOutlined = outlined;
            cursor = 0;
        }
        if (cursor >= text.length() + outlined) return;
        long start = System.nanoTime();
        int first = cursor;
        float bake = LyricGlyphAtlas.bakeScale();
        Batch batch = new Batch();
        try {
            while (cursor < text.length() + outlined && cursor - first < 32 && batch.count < batch.jobs.length) {
                if (cursor != first && System.nanoTime() - start >= 250_000L) break;
                int index = cursor++;
                char c = text.charAt(index < 2 * outlined ? index / 2 : index - outlined);
                if (Character.isWhitespace(c) || Character.isSurrogate(c)) continue;
                boolean outline = index < 2 * outlined && index % 2 != 0;
                Integer key = key(c, outline);
                // 命中也要刷新访问顺序，避免同批后续新字将下一句所需的旧字挤出缓存。
                if (masks.get(key) != null || batch.contains(key)) continue;
                if (!outline) LyricGlyphAtlas.designAdvance(c);
                String glyph = String.valueOf(c);
                Shape shape = Shape.of(font, glyph, bake);
                if (shape == null) continue;
                try (PictureRecorder recorder = new PictureRecorder()) {
                    Canvas canvas = recorder.beginRecording(Rect.makeWH(shape.width, shape.height));
                    if (!shape.draw(canvas, font, glyph, outline, bake)) continue;
                    Picture picture = recorder.finishRecordingAsPicture();
                    batch.jobs[batch.count++] = new Job(key, shape, picture);
                }
            }
            if (batch.count == 0) return;
            RASTER.execute(batch);
            pending = batch;
        } catch (RejectedExecutionException busy) {
            cursor = first;
        } finally {
            if (pending != batch) batch.closePictures();
        }
    }

    boolean isEmpty() { return masks.isEmpty() && upcoming == null && pending == null; }

    void clear() {
        if (pending != null) {
            // cancel 和 complete 只有一方成功，只有成功交接的结果由渲染线程负责释放。
            if (!pending.result.cancel(false) && !pending.result.isCompletedExceptionally()) pending.closeMasks();
            pending = null;
        }
        for (Mask mask : masks.values()) mask.image.close();
        masks.clear();
        java.util.Arrays.fill(uploads, null);
        uploadCount = 0;
        uploadFailed = false;
        upcoming = null;
        cursor = 0;
        workerFailed = false;
    }
}
