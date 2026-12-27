package com.muoniumplayer.core.lyrics3d;

import com.muoniumplayer.render.skija.SkijaNatives;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import com.muoniumplayer.testsupport.RequiresSkijaNative;

/**
 * 绘光拖尾 Skija 画布的往返测试：begin → strokeTrail → readPixelsArgb。
 *
 * <p>曾在这里抓住过一次 P0 事故：begin 用 try-with-resources 持有 Bitmap，
 * 块结束即 close（Skija Managed 立即释放原生内存），帧尾 readPixels 直接
 * skija.dll EXCEPTION_ACCESS_VIOLation——编译过、其余 95 测试全绿也挡不住，
 * 因为当时没有任何测试碰过这个类。本类就是那个测试。</p>
 */
@RequiresSkijaNative
class HuiguangTrailCanvasTest {

    @Test
    void borrowedTrailsPreserveEveryLayerAcrossClippingClosedPathsAndRejection() {
        float[] x = new float[21], y = new float[21];
        assertNull(HuiguangTrailCanvas.beginStrokes(80, 48, -10, -8, 65));
        assertNull(HuiguangTrailCanvas.beginStrokes(810, 48, -10, -8, 1));
        for (int count : new int[]{1, 8, 9, 64}) {
            int[] expected = null;
            for (int pass = 0; pass < 2; pass++) {
                HuiguangTrailCanvas.Strokes strokes = null;
                if (pass == 0) assertTrue(HuiguangTrailCanvas.beginRecording(80, 48, -10, -8));
                else {
                    strokes = HuiguangTrailCanvas.beginStrokes(80, 48, -10, -8, count);
                    assertNotNull(strokes);
                    assertNull(HuiguangTrailCanvas.readPixelsAbgr());
                }
                for (int i = 0; i < count; i++) {
                    float dx = i == 1 ? -130 : .375f + i % 6, dy = i % 13 - .125f;
                    int color = (i & 1) == 0 ? 0x30bdff : 0xe98522;
                    float alpha = .23f + (i % 7) * .1f;
                    for (int j = 0; j <= 20; j++) {
                        x[j] = -15 + j * 4f;
                        y[j] = j * .75f + (j % 4);
                    }
                    if (i == 5) {
                        x[20] = x[0];
                        y[20] = y[0];
                    }
                    if (pass == 0) {
                        for (int j = 0; j <= 20; j++) {
                            x[j] += dx;
                            y[j] += dy;
                        }
                        HuiguangTrailCanvas.strokeTrail(x, y, 21, color, alpha, 10f);
                    } else HuiguangTrailCanvas.appendStroke(x, y, dx, dy, color, alpha);
                }
                java.util.Arrays.fill(x, 0f);
                java.util.Arrays.fill(y, 0f);
                if (pass == 1) assertEquals(count == 1 ? 1 : -1, strokes.count());
                try (var picture = pass == 0 ? HuiguangTrailCanvas.finishRecording() : strokes.fallbackPicture()) {
                    assertTrue(HuiguangTrailCanvas.rasterize(picture));
                    if (pass == 0) {
                        expected = HuiguangTrailCanvas.readPixelsAbgr().clone();
                        assertTrue(java.util.Arrays.stream(expected).anyMatch(pixel -> pixel != 0));
                    } else assertArrayEquals(expected, HuiguangTrailCanvas.readPixelsAbgr());
                }
            }
        }
    }

    @Test
    void synchronousHostCanDeclineAndReplayTheSameRowBeforeReturning() {
        var line = new WorldLyricsState.SpawnedLine(java.util.List.of("光"), 0, 700, 0, 0, 0, 0, 0, null);
        var row = new WorldLyricsState.Row(line, 0, 0, 0, 0, 0, 0, 0, 0, 1f, 1f, 0, true);
        WorldLyricsState.PixelWidthOf metrics = s -> 10f * s.length();
        var glyphs = WorldLyricsState.buildGlyphsForRender(line, 350, 1f, false, false,
                metrics, false, true, null, null);
        var flight = HuiguangMotion.flight(1, 44, -40f, 5f, 20f, 5f, 10f, false);
        flight.delay = .2f;
        flight.duration = .6f;
        glyphs.huiguangFlights.set(0, flight);
        glyphs.huiguangElapsedMs = 350;
        var calls = new java.util.ArrayList<String>();
        var host = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                WorldLyricsRenderer.Host.class.getClassLoader(),
                new Class<?>[]{WorldLyricsRenderer.Host.class, WorldLyricsRenderer.StrokeHost.class},
                (proxy, method, args) -> {
                    calls.add(method.getName());
                    return switch (method.getName()) {
                        case "supportsGpuTrailCanvas", "reuseTrailCanvas" -> true;
                        case "drawTrailStrokes" -> {
                            assertEquals(1, ((HuiguangTrailCanvas.Strokes) args[0]).count());
                            yield false;
                        }
                        case "drawGpuTrailCanvas" -> false;
                        case "drawTrailCanvas" -> {
                            assertTrue(java.util.Arrays.stream((int[]) args[0]).anyMatch(p -> p != 0));
                            yield true;
                        }
                        default -> throw new AssertionError(method.getName());
                    };
                });
        try {
            var settings = WorldLyricsSettings.defaults();
            for (int i = 0; i < 2; i++)
                WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xffffff, 1000 + i, 0);
            assertEquals(java.util.List.of("supportsGpuTrailCanvas", "drawTrailStrokes", "drawGpuTrailCanvas",
                    "drawTrailCanvas", "reuseTrailCanvas"), calls);
        } finally {
            WorldLyricsRenderer.releaseResources();
        }
    }

    @Test
    void directStrokesRespectTheWholePictureAndNeverTrimOverflow() {
        float[] x = new float[21], y = new float[21];
        for (int i = 0; i < 21; i++) {
            x[i] = 10 + i;
            y[i] = 12 + i / 2f;
        }
        for (int lines : new int[]{64, 65, 1}) {
            assertTrue(HuiguangTrailCanvas.beginRecording(80, 48, 0, 0));
            for (int n = 0; n < lines; n++) HuiguangTrailCanvas.strokeTrail(x, y, 21, 0x70c0ff, .45f, 10);
            try (var picture = HuiguangTrailCanvas.finishRecording()) {
                var strokes = HuiguangTrailCanvas.strokes(picture, 160, 96);
                if (lines == 65) {
                    assertNull(strokes);
                    assertTrue(HuiguangTrailCanvas.rasterize(picture));
                    assertTrue(java.util.Arrays.stream(HuiguangTrailCanvas.readPixelsArgb()).anyMatch(p -> p != 0));
                } else {
                    assertNotNull(strokes);
                    assertEquals(lines, strokes.count());
                    assertEquals(20f, strokes.points(0)[0]);
                    assertEquals(13, strokes.left(0));
                    assertEquals(67, strokes.right(0));
                }
            }
        }
        assertTrue(HuiguangTrailCanvas.beginRecording(80, 48, 0, 0));
        HuiguangTrailCanvas.strokeTrail(x, y, 21, 0xffffff, .45f, 10);
        HuiguangTrailCanvas.strokeTrail(x, y, 21, 0xffffff, .45f, 12);
        try (var picture = HuiguangTrailCanvas.finishRecording()) {
            assertNull(HuiguangTrailCanvas.strokes(picture, 160, 96));
        }
    }

    @Test
    void sparseBoundsCoverAllStrokePixelsAndExpireWithTheRecording() {
        int w = 768, h = 384;
        assertTrue(HuiguangTrailCanvas.beginRecording(w / 2f, h / 2f, -64, -48));
        HuiguangTrailCanvas.strokeTrail(new float[]{-12, 38, 5}, new float[]{1, -17, 12},
                3, 0xff8120, .95f, 10);
        HuiguangTrailCanvas.strokeTrail(new float[]{91, 92}, new float[]{32, 39},
                2, 0x4180ff, .8f, 17);
        try (var picture = HuiguangTrailCanvas.finishRecording()) {
            var bounds = HuiguangTrailCanvas.inkBounds(picture, w, h);
            assertNotNull(bounds);
            assertTrue(bounds.x() > 0 && bounds.y() > 0 && bounds.width() * bounds.height() < w * h / 2);
            assertNull(HuiguangTrailCanvas.inkBounds(picture, w - 1, h));
            assertTrue(HuiguangTrailCanvas.rasterize(picture));
            int[] pixels = HuiguangTrailCanvas.readPixelsArgb();
            int covered = 0;
            for (int i = 0; i < pixels.length; i++) {
                if (pixels[i] == 0) continue;
                int x = i % w, y = i / w;
                assertTrue(x >= bounds.x() && x < bounds.x() + bounds.width());
                assertTrue(y >= bounds.y() && y < bounds.y() + bounds.height());
                covered++;
            }
            assertTrue(covered > 0);
            assertTrue(HuiguangTrailCanvas.beginRecording(w / 2f, h / 2f, 0, 0));
            assertNull(HuiguangTrailCanvas.inkBounds(picture, w, h));
            HuiguangTrailCanvas.strokeTrail(new float[]{0, w / 2f}, new float[]{0, h / 2f},
                    2, 0xffffff, 1, 10);
            try (var dense = HuiguangTrailCanvas.finishRecording()) {
                assertNull(HuiguangTrailCanvas.inkBounds(dense, w, h));
            }
            // 回放非当前 Picture 时只能读全图，用它验证局部读取没有截断 AA 外沿。
            assertTrue(HuiguangTrailCanvas.rasterize(picture));
            assertArrayEquals(pixels, HuiguangTrailCanvas.readPixelsArgb());
        }
    }

    @Test
    void recordedPathsAndGradientsSurviveReusingBuffersAndClosingTheCanvas() {
        float[] xs = new float[HuiguangMotion.TRACK_SAMPLES + 1];
        float[] ys = new float[xs.length];
        assertTrue(HuiguangTrailCanvas.beginRecording(400, 220, 0, 0));
        for (int i = 0; i < xs.length; i++) {
            xs[i] = 90 + i;
            ys[i] = 70 + i % 3;
        }
        HuiguangTrailCanvas.strokeTrail(xs, ys, xs.length, 0xff3012, .93f, 15);
        try (var first = HuiguangTrailCanvas.finishRecording()) {
            assertTrue(HuiguangTrailCanvas.rasterize(first));
            int[] original = HuiguangTrailCanvas.readPixelsAbgr();
            assertNotNull(original);
            assertTrue(java.util.Arrays.stream(original).anyMatch(p -> p != 0));
            assertTrue(HuiguangTrailCanvas.begin(400, 220, 0, 0));
            for (int i = 0; i < xs.length; i++) xs[i] += 200;
            HuiguangTrailCanvas.strokeTrail(xs, ys, xs.length, 0x1266ff, .7f, 9);
            int[] next = HuiguangTrailCanvas.readPixelsAbgr();
            assertNotNull(next);
            assertTrue(java.util.Arrays.stream(next).anyMatch(p -> p != 0));
            for (int i = 0; i < original.length; i++) {
                if (original[i] != 0) assertEquals(0, next[i]);
            }
            HuiguangTrailCanvas.close();
            assertTrue(HuiguangTrailCanvas.begin(400, 220, 0, 0));
            assertTrue(HuiguangTrailCanvas.rasterize(first));
            assertArrayEquals(original, HuiguangTrailCanvas.readPixelsAbgr());
        }
    }

    @Test
    void unchangedTrailsReuseTheOriginalRectangleAndMovingTrailsFollowTheDisplay() {
        var line = new WorldLyricsState.SpawnedLine(java.util.List.of("光"), 0, 700, 0, 0, 0, 0, 0, null);
        var row = new WorldLyricsState.Row(line, 0, 0, 0, 0, 0, 0, 0, 0, 1f, 1f, 0, true);
        var settings = WorldLyricsSettings.defaults();
        var uploads = new java.util.ArrayList<java.util.List<Object>>();
        var reused = new java.util.ArrayList<java.util.List<Object>>();
        var host = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                WorldLyricsRenderer.Host.class.getClassLoader(), new Class<?>[] {WorldLyricsRenderer.Host.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "supportsGpuTrailCanvas" -> false;
                    case "drawTrailCanvas" -> {
                        assertTrue(java.util.Arrays.stream((int[]) args[0]).anyMatch(p -> (p >>> 24) != 0));
                        uploads.add(java.util.Arrays.asList(args).subList(1, args.length));
                        yield true;
                    }
                    case "reuseTrailCanvas" -> reused.add(java.util.Arrays.asList(args));
                    default -> throw new AssertionError(method.getName());
                });
        WorldLyricsState.PixelWidthOf metrics = s -> 10f * s.length();
        var glyphs = WorldLyricsState.buildGlyphsForRender(line, 350, 1f, false, false,
                metrics, false, true, null, null);
        var flight = HuiguangMotion.flight(1, 44, -40f, 5f, 20f, 5f, 10f, false);
        flight.delay = .2f;
        flight.duration = .6f;
        glyphs.huiguangFlights.set(0, flight);
        long now = 5_000_000_000L;
        try {
            glyphs.huiguangElapsedMs = 20;
            WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xFFFFFF, now, 0);
            assertTrue(uploads.isEmpty(), "起飞前不能上传空纹理");
            glyphs.huiguangElapsedMs = 350;
            WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xFFFFFF, now, 0);
            assertEquals(1, uploads.size());
            settings.huiguangTrails = false;
            WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xFFFFFF, now + 1, 0);
            assertTrue(reused.isEmpty(), "关闭拖尾后不能复用上一帧的光迹");
            assertEquals(1, uploads.size(), "关闭拖尾后不能上传新光迹");
            settings.huiguangTrails = true;
            glyphs.glyphs.get(0).x -= 100;
            WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xFFFFFF, now + 4_000_000L, 0);
            assertEquals(uploads, reused, "同一时刻用原矩形提交，不重复上传");
            settings.glowColorRgb ^= 0x001122;
            WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xFFFFFF, now + 8_000_000L, 0);
            assertEquals(2, uploads.size(), "调色即时生效");
            int cap = Integer.getInteger("muonium.lyrics3d.trailFps", 0);
            for (int i = 1; i <= 3; i++) {
                glyphs.huiguangElapsedMs = 350 + 4 * i;
                WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xFFFFFF,
                        now + 8_000_000L + 4_166_666L * i, 0);
            }
            if (cap <= 0) assertEquals(5, uploads.size(), "240 Hz 下每次前进都要上传");
            if (cap == 60) assertEquals(4, reused.size(), "显式 60 FPS 时才复用前进中的帧");
            int count = uploads.size();
            glyphs.huiguangElapsedMs = 310;
            WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xFFFFFF, now + 21_000_000L, 0);
            assertEquals(count + 1, uploads.size(), "回退时间轴后需重绘");
            glyphs.huiguangElapsedMs = 1100;
            WorldLyricsRenderer.drawTrails(host, row, glyphs, metrics, settings, 0xFFFFFF, now + 500_000_000, 0);
            assertEquals(count + 1, uploads.size(), "收拢后不能上传空纹理");
        } finally {
            WorldLyricsRenderer.releaseResources();
            HuiguangTrailCanvas.close();
        }
    }

    @Test
    void recordingReplaysTheExactRasterPixelsAndNeverReadsThePreviousFrame() {
        HuiguangTrailCanvas.close();
        float[] xs = {-20f, -8f, 12f, 24f};
        float[] ys = {-5f, 8f, -2f, 5f};
        assertTrue(HuiguangTrailCanvas.begin(64f, 32f, -32f, -16f));
        HuiguangTrailCanvas.strokeTrail(xs, ys, xs.length, 0x4080FF, .65f, 10f);
        int[] expected = HuiguangTrailCanvas.readPixelsAbgr();
        assertNotNull(expected);
        assertTrue(HuiguangTrailCanvas.beginRecording(64f, 32f, -32f, -16f));
        HuiguangTrailCanvas.strokeTrail(xs, ys, xs.length, 0x4080FF, .65f, 10f);
        assertNull(HuiguangTrailCanvas.readPixelsAbgr());
        try (io.github.humbleui.skija.Picture picture = HuiguangTrailCanvas.finishRecording()) {
            assertNotNull(picture);
            assertNull(HuiguangTrailCanvas.readPixelsAbgr(), "Finished recording is not a new raster frame");
            assertTrue(HuiguangTrailCanvas.rasterize(picture));
            assertArrayEquals(expected, HuiguangTrailCanvas.readPixelsAbgr());
        }
    }

    @Test
    void gpuRejectionOrExceptionFallsBackInTheSameFrameWithoutChangingPixels() {
        HuiguangTrailCanvas.close();
        float[] xs = {-20f, 0f, 20f};
        float[] ys = {-4f, 8f, 2f};
        assertTrue(HuiguangTrailCanvas.begin(64f, 32f, -32f, -16f));
        HuiguangTrailCanvas.strokeTrail(xs, ys, xs.length, 0xFF8040, .55f, 10f);
        int[] expected = HuiguangTrailCanvas.readPixelsAbgr();
        for (boolean throwsFailure : new boolean[] {false, true}) {
            assertTrue(HuiguangTrailCanvas.beginRecording(64f, 32f, -32f, -16f));
            HuiguangTrailCanvas.strokeTrail(xs, ys, xs.length, 0xFF8040, .55f, 10f);
            int[][] uploaded = new int[1][];
            WorldLyricsRenderer.Host host = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                    WorldLyricsRenderer.Host.class.getClassLoader(), new Class<?>[] {WorldLyricsRenderer.Host.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("drawGpuTrailCanvas")) {
                            if (throwsFailure) throw new IllegalStateException("GPU unavailable");
                            return false;
                        }
                        if (method.getName().equals("drawTrailCanvas")) {
                            uploaded[0] = (int[]) args[0];
                            assertEquals(2, args[8]);
                            return true;
                        }
                        throw new AssertionError("Unexpected host call: " + method.getName());
                    });
            try (io.github.humbleui.skija.Picture picture = HuiguangTrailCanvas.finishRecording()) {
                assertTrue(WorldLyricsRenderer.presentTrailCanvas(host, picture, 2));
                assertArrayEquals(expected, uploaded[0]);
            }
        }
    }

    @Test
    void acceptedGpuCommandsDoNotCreateOrUploadCpuPixels() {
        HuiguangTrailCanvas.close();
        assertTrue(HuiguangTrailCanvas.beginRecording(64f, 32f, -32f, -16f));
        HuiguangTrailCanvas.strokeTrail(new float[] {-20f, 20f}, new float[] {0f, 0f},
                2, 0xFF8040, .55f, 10f);
        WorldLyricsRenderer.Host host = (WorldLyricsRenderer.Host) java.lang.reflect.Proxy.newProxyInstance(
                WorldLyricsRenderer.Host.class.getClassLoader(), new Class<?>[] {WorldLyricsRenderer.Host.class},
                (proxy, method, args) -> {
                    assertEquals("drawGpuTrailCanvas", method.getName());
                    return true;
                });
        try (io.github.humbleui.skija.Picture picture = HuiguangTrailCanvas.finishRecording()) {
            assertTrue(WorldLyricsRenderer.presentTrailCanvas(host, picture, 0));
            assertNull(HuiguangTrailCanvas.readPixelsAbgr());
        }
    }

    @Test
    void abandonedRecordingAndResizeKeepNativeOwnershipSafe() {
        HuiguangTrailCanvas.close();
        assertTrue(HuiguangTrailCanvas.beginRecording(200f, 100f, -100f, -50f));
        assertTrue(HuiguangTrailCanvas.beginRecording(64f, 32f, -32f, -16f));
        HuiguangTrailCanvas.close();
        assertNull(HuiguangTrailCanvas.finishRecording());
        assertTrue(HuiguangTrailCanvas.begin(16f, 16f, -8f, -8f));
        assertEquals(32 * 32, HuiguangTrailCanvas.readPixelsAbgr().length);
        assertFalse(HuiguangTrailCanvas.beginRecording(Float.NaN, 16f, 0f, 0f));
        assertFalse(HuiguangTrailCanvas.beginRecording(801f, 16f, 0f, 0f));
    }

    @AfterAll
    static void cleanup() {
        HuiguangTrailCanvas.close();
    }

    /** begin 分配 + 尺寸复用 + 尺寸变化重建，画布始终可读（所有权不死）。 */
    @Test
    void beginStrokeReadRoundTrip() {
        assertTrue(SkijaNatives.ensureLoaded(), "Skija native 应可用（test classpath 已带）");

        assertTrue(HuiguangTrailCanvas.begin(64f, 32f, -32f, -16f));
        assertEquals(128, HuiguangTrailCanvas.canvasWidth());
        assertEquals(64, HuiguangTrailCanvas.canvasHeight());
        assertEquals(64f, HuiguangTrailCanvas.planeW(), 1e-4f);
        assertEquals(-32f, HuiguangTrailCanvas.offX(), 1e-4f);

        // 一条横穿画布中线的 5 点折线（字面坐标）
        float[] xs = {-24f, -12f, 0f, 12f, 24f};
        float[] ys = {0f, 0f, 0f, 0f, 0f};
        HuiguangTrailCanvas.strokeTrail(xs, ys, 5, 0xFF8800, 1f, 10f);

        int[] px = HuiguangTrailCanvas.readPixelsArgb();
        assertNotNull(px, "readPixelsArgb 不应返回 null —— 位图必须仍活着");
        assertEquals(HuiguangTrailCanvas.canvasWidth() * HuiguangTrailCanvas.canvasHeight(), px.length);

        // 折线中点应有实墨（alpha>0），角落应透明
        int mid = px[(32 * 128) + 64];
        assertTrue((mid >>> 24) > 0, "折线中点应有覆盖（实测 " + (mid >>> 24) + "）");
        assertEquals(0, px[0] >>> 24, "画布角落应为空");
    }

    /** 尺寸复用路径（begin 两次同尺寸）也必须保持可读 —— 复用时 clear 不换对象。 */
    @Test
    void beginSameSizeStaysReadable() {
        assertTrue(HuiguangTrailCanvas.begin(64f, 32f, -32f, -16f));
        assertTrue(HuiguangTrailCanvas.begin(64f, 32f, -32f, -16f));
        float[] xs = {-20f, 20f};
        float[] ys = {0f, 0f};
        HuiguangTrailCanvas.strokeTrail(xs, ys, 2, 0x00AAFF, 0.8f, 10f);
        int[] px = HuiguangTrailCanvas.readPixelsArgb();
        assertNotNull(px);
        int center = px[(32 * 128) + 64];
        assertTrue((center >>> 24) > 0, "复用画布后描边应可见");
    }

    /** close 后 begin 重建；strokeTrail 在未 begin 时静默安全。 */
    @Test
    void closeAndRebegin() {
        HuiguangTrailCanvas.close();
        assertEquals(0, HuiguangTrailCanvas.canvasWidth());
        float[] xs = {-4f, 4f};
        float[] ys = {0f, 0f};
        assertDoesNotThrow(() -> HuiguangTrailCanvas.strokeTrail(xs, ys, 2, 0xFFFFFF, 1f, 10f));
        assertTrue(HuiguangTrailCanvas.begin(16f, 16f, -8f, -8f));
        HuiguangTrailCanvas.strokeTrail(xs, ys, 2, 0xFFFFFF, 1f, 10f);
        assertNotNull(HuiguangTrailCanvas.readPixelsArgb());
    }

    /**
     * 画布缩小时复用缓冲必须缩到精确 w×h：宿主按返回数组长度全量写
     * NativeImage，缓冲若大于画布会越界写穿 native 内存、殃及相邻纹理
     * （游戏内表现：拖尾/光晕/星芒整块变黑 —— 一次真实事故的回归钉）。
     */
    @Test
    void readPixelsBufferShrinksExactly() {
        assertTrue(HuiguangTrailCanvas.begin(200f, 100f, -100f, -50f));
        int big = HuiguangTrailCanvas.readPixelsArgb().length;
        assertEquals(400 * 200, big);

        // 换小画布（换行后的 active 行）：缓冲必须跟着缩，不能只增不减
        assertTrue(HuiguangTrailCanvas.begin(64f, 32f, -32f, -16f));
        int[] small = HuiguangTrailCanvas.readPixelsArgb();
        assertNotNull(small);
        assertEquals(128 * 64, small.length,
                "复用缓冲必须精确等于当前画布 w×h（宿主按此全量写纹理）");
    }

    /**
     * readPixelsAbgr 直出宿主内存序：画一条纯红（0xFF0000）描边，ABGR int
     * 应读作 (a<<24|b<<16|g<<8|r) —— R 在低位、B 在 16 位。换位做反
     * （R/B 颠倒）时红会被读成蓝，游戏里拖尾整体偏色 —— 字节序回归钉。
     */
    @Test
    void readPixelsAbgrByteOrder() {
        assertTrue(HuiguangTrailCanvas.begin(64f, 32f, -32f, -16f));
        float[] xs = {-24f, 24f};
        float[] ys = {0f, 0f};
        HuiguangTrailCanvas.strokeTrail(xs, ys, 2, 0xFF0000, 1f, 10f);
        int[] px = HuiguangTrailCanvas.readPixelsAbgr();
        assertNotNull(px);
        int center = px[(32 * 128) + 64];
        int a = center >>> 24;
        assertTrue(a > 100, "描边中心应有实覆盖，实际 alpha=" + a);
        int r = center & 0xFF;
        int b = (center >>> 16) & 0xFF;
        // 预乘像素除回直通后，中心点的红分量应占绝对主导（换位做反则红蓝互换）
        assertTrue(r > 150 && r > b * 3,
                "ABGR 直出：红应主导（r=" + r + " b=" + b + "）");
    }
}
