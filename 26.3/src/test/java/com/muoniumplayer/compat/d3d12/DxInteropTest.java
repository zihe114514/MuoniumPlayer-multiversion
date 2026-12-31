package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.skija.SkijaGlBlit;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.d3d12.D3DDevice;
import com.muoniumplayer.render.d3d12.RenderMode;
import com.muoniumplayer.core.cine.CineDirector.OverlaySnapshot;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.types.Rect;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.sdl.SDLInit.*;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.sdl.SDLError.*;

class DxInteropTest {
    private static float[] quad() {
        return new float[]{
                -.5f, .5f, 0, 1,0,0,1, 0,0,
                -.5f,-.5f, 0, 1,0,0,1, 0,1,
                 .5f,-.5f, 0, 1,0,0,1, 1,1,
                 .5f, .5f, 0, 1,0,0,1, 1,0};
    }

    private static float[] projection(float perspective) {
        return new float[]{1,0,0,perspective, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    }

    @Test void screenCoordinatesAndClipFallback() {
        float[] v = quad(), x = new float[4], y = new float[4], w = new float[4];
        assertTrue(DxLyrics.project(projection(0), v, 0, 320, 160, x, y, w));
        assertArrayEquals(new float[]{80,80,240,240}, x);
        assertArrayEquals(new float[]{40,120,120,40}, y);
        assertFalse(DxLyrics.project(projection(2), v, 0, 320, 160, x, y, w));
        for (float z : new float[]{-2, 2, Float.NaN}) {
            v[11] = z;
            assertFalse(DxLyrics.project(projection(0), v, 0, 320, 160, x, y, w));
        }
    }

    @Test void compositionPresentsWithoutGlSwapsAndRebindsSameWindow() throws InterruptedException {
        String dll = System.getenv("MUONIUM_DX12_NATIVE");
        assumeTrue(dll != null && !dll.isBlank(), "Requires the Win64 composition bridge");
        assertTrue(SkijaNatives.ensureLoaded(), SkijaNatives.failure());
        assertTrue(SDL_Init(SDL_INIT_VIDEO), SDL_GetError());
        long window = 0;
        try {
            window = SDL_CreateWindow("DXGI composition", 320, 160, SDL_WINDOW_OPENGL | SDL_WINDOW_HIDDEN);
            assertNotEquals(0L, window, SDL_GetError());
            long hwnd = org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty(
                    SDL_GetWindowProperties(window), SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0);
            assertNotEquals(0L, hwnd);
            for (int width : new int[]{320, 256}) {
                try (D3DDevice device = D3DDevice.composition(Path.of(dll), hwnd, width, 160);
                     DirectContext context = DirectContext.makeDirect3D(device.adapter(), device.device(), device.queue());
                     DxWorker.Targets buffers = new DxWorker.Targets()) {
                    assertThrows(IllegalStateException.class, device::exports);
                    buffers.create(device, context, width, 160);
                    checkHudPrefix(context, buffers.surface(0).getImageInfo());
                    try {
                        int used = 0;
                        for (int i = 0; i < 12; i++) {
                            int index = device.nextBuffer();
                            for (int retry = 0; index == -1 && retry < 20; retry++) index = device.nextBuffer();
                            assertTrue(index >= 0 && index < 3, "No writable buffer: " + index);
                            used |= 1 << index;
                            var surface = buffers.surface(index);
                            surface.getCanvas().clear(0x8000ff00 | i);
                            context.flush(surface);
                            assertTrue(context.submit(false));
                            device.present(index);
                        }
                        assertEquals(7, used);
                    } finally {
                        device.retire(0);
                    }
                }
            }
            verifyIndependentTransition(hwnd, false);
        } finally {
            if (window != 0) SDL_DestroyWindow(window);
            SDL_Quit();
        }
    }

    @Test void switchesBetweenIndependentVulkanAndDirect3DOnOneWindow() throws Exception {
        assumeTrue("1".equals(System.getenv("MUONIUM_VULKAN_INTEROP")), "Requires Vulkan 1.2 and Win32 D3D12 interop");
        assertTrue(SkijaNatives.ensureLoaded(), SkijaNatives.failure());
        assertTrue(SDL_Init(SDL_INIT_VIDEO), SDL_GetError());
        long window = 0;
        try {
            window = SDL_CreateWindow("Vulkan UI handoff", 320, 160, SDL_WINDOW_HIDDEN);
            assertNotEquals(0L, window, SDL_GetError());
            long hwnd = org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty(
                    SDL_GetWindowProperties(window), SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0);
            assertNotEquals(0L, hwnd);
            verifyVulkanPixels(hwnd);
            verifyIndependentTransition(hwnd, true);
            verifyIndependentTransition(hwnd, false);
            verifyIndependentTransition(hwnd, true);
        } finally {
            if (window != 0) SDL_DestroyWindow(window);
            SDL_Quit();
        }
    }

    /** Read the D3D12 destination, after the Vulkan release and timeline wait. */
    private static void verifyVulkanPixels(long hwnd) throws java.io.IOException {
        Path dll = com.muoniumplayer.render.d3d12.DxLibrary.resolve();
        // An unavailable host adapter must not prevent an independent display.
        try (VulkanOutput vk = new VulkanOutput(dll, 320, 160, Long.MIN_VALUE);
             D3DDevice display = D3DDevice.composition(dll, hwnd, 320, 160, vk.adapter());
             DirectContext source = vk.context(display);
             DirectContext dx = DirectContext.makeDirect3D(display.adapter(), display.device(), display.queue());
             DxWorker.Targets input = new DxWorker.Targets();
             DxWorker.Targets buffers = new DxWorker.Targets();
             Paint paint = new Paint();
             var pixels = new io.github.humbleui.skija.Bitmap()) {
            input.create(display, source, 320, 160, vk);
            checkHudPrefix(source, input.surface(0).getImageInfo());
            assertNotEquals(0L, vk.adapter());
            assertEquals(vk.adapter(), display.compositionAdapter());
            assertFalse(display.compositionGpu().isBlank());
            buffers.create(display, dx, 320, 160);
            assertTrue(pixels.allocN32Pixels(320, 160));
            int initialized = 0, sampled = 0;
            try {
                for (int i = 0; i < 15; ++i) {
                    int index = display.nextBuffer();
                    for (int retry = 0; index == -1 && retry < 40; ++retry) index = display.nextBuffer();
                    assertTrue(index >= 0 && index < 3, "Missing Vulkan presentation buffer");
                    var back = buffers.surface(index);
                    if ((initialized & (1 << index)) == 0) {
                        // Initialize the readback context's tracked layout once per buffer.
                        back.getCanvas().clear(0);
                        dx.flush(back);
                        assertTrue(dx.submit(false));
                        display.present(index);
                        initialized |= 1 << index;
                        continue;
                    }
                    vk.acquire(index);
                    var surface = input.surface(index);
                    int ink = 0xff0000ff | (i * 13 << 8);
                    surface.getCanvas().clear(0);
                    surface.getCanvas().drawRect(Rect.makeXYWH(6, 10, 32, 20), paint.setColor(ink));
                    surface.getCanvas().drawRect(Rect.makeXYWH(6, 130, 32, 20), paint.setColor(0x80ff0000));
                    source.flush(surface);
                    assertTrue(source.submit(false));
                    vk.copy(display, index);
                    back.getCanvas().drawRect(Rect.makeXYWH(300, 10, 8, 8), paint.setColor(-1));
                    dx.flush(back);
                    assertTrue(dx.submit(false));
                    assertTrue(back.readPixels(pixels, 0, 0));
                    assertEquals(ink, pixels.getColor(15, 16), "stale or inverted Vulkan image");
                    assertEquals(0x80ff0000, pixels.getColor(15, 136));
                    assertEquals(0, pixels.getColor(80, 80));
                    assertEquals(-1, pixels.getColor(303, 14));
                    back.getCanvas().drawRect(Rect.makeWH(1, 1), paint.setColor(-1));
                    dx.flush(back);
                    assertTrue(dx.submit(false));
                    display.present(index, (i & 1) == 0);
                    sampled |= 1 << index;
                }
                assertEquals(7, sampled);
            } finally {
                try { display.retire(0); }
                finally { vk.retire(); }
            }
        }
    }

    /** Compare real device pixels including translucent overlap, a moving bar and a foreground occluder. */
    private static void checkHudPrefix(DirectContext context, io.github.humbleui.skija.ImageInfo info) {
        int w = info.getWidth(), h = info.getHeight();
        try (DxCapture capture = new DxCapture(true);
             var direct = io.github.humbleui.skija.Surface.makeRenderTarget(context, false, info);
             var cached = io.github.humbleui.skija.Surface.makeRenderTarget(context, false, info);
             var backing = new CompositionCanvas.Backing(context, direct);
             var before = new io.github.humbleui.skija.Bitmap();
             var after = new io.github.humbleui.skija.Bitmap();
             Paint brush = new Paint()) {
            assertTrue(before.allocN32Pixels(w, h));
            assertTrue(after.allocN32Pixels(w, h));
            for (int round = 0; round < 2; ++round) {
                var hud = (CompositionCanvas) capture.begin(direct.getCanvas(), w, h, true, true);
                for (int i = 0; i < 18; ++i) {
                    hud.drawRect(Rect.makeXYWH(8 * i + round, 14, 19, 30),
                            brush.reset().setColor(round == 0 ? 0x807755ee : 0xaaff3300));
                }
                hud.save();
                hud.translate(5, 4);
                hud.clipRect(Rect.makeXYWH(0, 0, 196, 54));
                var clock = new CompositionPlayback.Clock(0, 0, 500, 1);
                hud.insert(new CompositionPlayback.Bar(clock, 10, 20, 240, 12, 0, -1, 0, 0, 0, 0, false));
                hud.drawRect(Rect.makeXYWH(20, 16, 12, 8), brush.reset().setColor(0xff00bb00));
                hud.restore();
                assertTrue(capture.finish());
                try (var frame = capture.acquire(DxCapture.HUD, DxCapture.HUD)) {
                    for (int i = 0; i < 4; ++i) {
                        long now = (20 + i * 160) * 1_000_000L;
                        direct.getCanvas().clear(0);
                        cached.getCanvas().clear(0);
                        boolean animated = frame.draw(direct.getCanvas(), brush, now);
                        assertEquals(animated, frame.drawHud(cached.getCanvas(), brush, now, backing));
                        assertEquals(i != 0, backing.active());
                        context.flushAndSubmit(true);
                        assertTrue(direct.readPixels(before, 0, 0));
                        assertTrue(cached.readPixels(after, 0, 0));
                        assertArrayEquals(before.readPixels(before.getImageInfo(), w * 4, 0, 0),
                                after.readPixels(after.getImageInfo(), w * 4, 0, 0));
                    }
                }
                backing.reset(round == 1);
                assertFalse(backing.active());
            }
        }
    }

    private static void verifyIndependentTransition(long hwnd, boolean vulkan) throws InterruptedException {
        assertFalse(CompositionWorker.PROBE, "This must exercise the normal animation clock");
        int previous = RenderMode.fps();
        RenderMode.limit(30);
        try (CompositionWorker worker = new CompositionWorker(hwnd, 320, 160, 0, vulkan)) {
            assertEquals(vulkan, worker.vulkan());
            long timeout = System.nanoTime() + 10_000_000_000L;
            while (!worker.ready() && worker.alive() && System.nanoTime() < timeout) Thread.sleep(10);
            assertTrue(worker.ready(), () -> "Failed to attach: " + worker.failure());
            long initial = worker.presentCount();
            long now = System.nanoTime();
            worker.submit(null, 0, false, new OverlaySnapshot(.1f, 1, now, now, now + 700_000_000L, true));
            // No more game updates or GL swaps. The reveal must finish, then go idle.
            Thread.sleep(1050);
            long finished = worker.presentCount();
            assertTrue(finished >= initial + 3, () -> "Incomplete transition: " + worker.failure());
            Thread.sleep(150);
            assertEquals(finished, worker.presentCount());
            worker.submit(null, 0, false, null);
            timeout = System.nanoTime() + 2_000_000_000L;
            while (worker.presentCount() == finished && System.nanoTime() < timeout) Thread.sleep(10);
            assertEquals(finished + 1, worker.presentCount(), "Removing the bars needs one transparent frame");
            // Release the game-side recording immediately. No probe, replay callback or GL swap
            // will advance the slider. Its media clock must produce more than one visible frame.
            long baseline = worker.presentCount();
            RenderMode.limit(RenderMode.UNLIMITED);
            try (DxCapture capture = new DxCapture(true);
                 var scratch = io.github.humbleui.skija.Surface.makeRasterN32Premul(320, 160)) {
                var hud = (CompositionCanvas) capture.begin(scratch.getCanvas(), 320, 160, true, true);
                try (Paint ink = new Paint().setColor(0x80004488)) {
                    for (int i = 0; i < 16; ++i) hud.drawRect(Rect.makeXYWH(7 * i, 12, 10, 24), ink);
                }
                var clock = new CompositionPlayback.Clock(System.nanoTime(), 0, 500, 1);
                hud.insert(new CompositionPlayback.Bar(clock, 10, 20, 300, 8, 0, -1, 0, 0, 0, 0, false));
                assertTrue(capture.finish());
                assertTrue(worker.submit(capture, DxCapture.HUD, false, null));
            }
            timeout = System.nanoTime() + 2_000_000_000L;
            while (worker.presentCount() < baseline + 3 && System.nanoTime() < timeout) Thread.sleep(10);
            assertTrue(worker.presentCount() >= baseline + 3, "No independent progress updates");
            Thread.sleep(800);
            long idle = worker.presentCount();
            Thread.sleep(150);
            assertEquals(idle, worker.presentCount(), "An unlimited clock must still sleep when settled");
            RenderMode.limit(60);
            worker.submit(null, 0, false, null);
            timeout = System.nanoTime() + 2_000_000_000L;
            while (worker.presentCount() == idle && System.nanoTime() < timeout) Thread.sleep(10);
            assertEquals(idle + 1, worker.presentCount(), "Resume a capped worker for the clear frame");
            assertNull(worker.failure());
        } finally {
            RenderMode.limit(previous);
        }
    }

    @Test void transitionWaitsForGameCut() {
        var cover = new OverlaySnapshot(.1f, 1, 10, 20, 30, false);
        assertTrue(cover.advancing(15));
        assertFalse(cover.advancing(20));
        assertTrue(cover.at(35).covering());
        assertEquals(1d, cover.at(35).progress());
        var reveal = new OverlaySnapshot(.1f, 1, 10, 20, 30, true);
        assertFalse(reveal.at(25).covering());
        assertEquals(.5d, reveal.at(25).progress());
        assertFalse(reveal.advancing(30));
        assertNull(reveal.at(30));
    }

    @Test void roundTripOnWin64() {
        String dll = System.getenv("MUONIUM_DX12_NATIVE");
        assumeTrue(dll != null && !dll.isBlank(), "Requires Win64 GL/DX12 and a built JNI library");
        assertTrue(SkijaNatives.ensureLoaded(), SkijaNatives.failure());
        assertTrue(SDL_Init(SDL_INIT_VIDEO), SDL_GetError());
        long window = 0, gl = 0;
        try {
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 3);
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 3);
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_CORE);
            window = SDL_CreateWindow("D3D12 interop", 320, 160, SDL_WINDOW_OPENGL | SDL_WINDOW_HIDDEN);
            assertNotEquals(0L, window, SDL_GetError());
            gl = SDL_GL_CreateContext(window);
            assertNotEquals(0L, gl, SDL_GetError());
            assertTrue(SDL_GL_MakeCurrent(window, gl), SDL_GetError());
            GL.createCapabilities();
            verifyLiveOutput(Path.of(dll), window);
            try (DxGpu gpu = new DxGpu(Path.of(dll), 320, 160)) {
                var pixel = ByteBuffer.allocateDirect(4);
                for (int i = 0; i < 150; i++) {
                    int red = (i * 39 + 45) & 255;
                    clear(red / 255f, 0, 0);
                    glEnable(GL_SCISSOR_TEST);
                    glScissor(0, 0, 320, 80);
                    clear(0, 1, 0);
                    glDisable(GL_SCISSOR_TEST);
                    try (Image bg = gpu.sample(0, 160, 80)) {
                        assertNotNull(bg);
                        clear(0, 0, 1);
                        assertTrue(gpu.draw(canvas -> canvas.drawImageRect(bg, Rect.makeWH(320, 160))));
                        check(pixel, 10, 145, red, 0, 0);
                        check(pixel, 10, 5, 0, 255, 0);
                    }
                    gpu.endFrame();
                }
                checkLyrics(gpu, pixel);
                checkPageUpdates(gpu, pixel);
                checkMixedPages(gpu);
                // More distinct sizes than shared input slots. Reclaim only completed transfers.
                for (int i = 1; i <= 24; i++) {
                    try (Image image = gpu.sample(0, 32 + i, 32)) {
                        assertNotNull(image);
                        assertTrue(gpu.draw(canvas -> canvas.drawImage(image, 0, 0)));
                        glReadPixels(1, 155, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
                    }
                }
            } finally {
                SkijaGlBlit.release();
                GL.setCapabilities(null);
            }
        } finally {
            if (gl != 0) SDL_GL_DestroyContext(gl);
            if (window != 0) SDL_DestroyWindow(window);
            SDL_Quit();
        }
    }

    private static void clear(float r, float g, float b) {
        glClearColor(r, g, b, 1);
        glClear(GL_COLOR_BUFFER_BIT);
    }

    private static void check(ByteBuffer pixel, int x, int y, int r, int g, int b) {
        glReadPixels(x, y, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
        assertEquals(r, pixel.get(0) & 255, 1, "red");
        assertEquals(g, pixel.get(1) & 255, 1, "green");
        assertEquals(b, pixel.get(2) & 255, 1, "blue");
    }

    private static void verifyLiveOutput(Path dll, long window) {
        long hwnd = org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty(
                SDL_GetWindowProperties(window), SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0);
        try (D3DDevice display = D3DDevice.composition(dll, hwnd, 320, 160);
             DirectContext dx = DirectContext.makeDirect3D(display.adapter(), display.device(), display.queue());
             DxWorker.Targets buffers = new DxWorker.Targets();
             DxGpu painter = new DxGpu(dll, 320, 160, display.compositionAdapter());
             Paint paint = new Paint();
             var pixels = new io.github.humbleui.skija.Bitmap()) {
            buffers.create(display, dx, 320, 160);
            assertTrue(pixels.allocN32Pixels(320, 160));
            try {
                for (int i = 0; i < 12; i++) {
                    int index = display.nextBuffer();
                    for (int retry = 0; index == -1 && retry < 40; retry++) index = display.nextBuffer();
                    assertTrue(index >= 0 && index < 3);
                    var surface = buffers.surface(index);
                    surface.getCanvas().clear(0);
                    dx.flush(surface);
                    assertTrue(dx.submit(false));
                    int color = 0xff000000 | (i + 1) * 17 << 8;
                    clear(0, 0, 1);
                    boolean panel = (i & 1) != 0;
                    try (var background = painter.sample(0, 32, 32);
                         var layer = liveFrame(painter, background, paint, color, panel)) {
                        assertNotNull(layer);
                        display.copy(index, layer);
                        surface.getCanvas().drawRect(Rect.makeXYWH(290, 0, 30, 30), paint.setColor(-1));
                        dx.flush(surface);
                        assertTrue(dx.submit(false));
                        assertTrue(surface.readPixels(pixels, 0, 0));
                        assertEquals(0xff0000ff, pixels.getColor(10, 10));
                        assertEquals(color, pixels.getColor(40, 80));
                        if (panel) {
                            assertEquals(0xffff00ff, pixels.getColor(16, 56), "top over panel");
                            assertEquals(0xffffff00, pixels.getColor(4, 68), "HUD behind panel");
                        }
                        assertEquals(0x80ff0000, pixels.getColor(40, 136));
                        assertEquals(0, pixels.getColor(100, 80));
                        assertEquals(0xffffffff, pixels.getColor(300, 15));
                        // readPixels is test-only. Restore Ganesh's expected render-target state.
                        surface.getCanvas().drawRect(Rect.makeWH(1, 1), paint.setColor(-1));
                        dx.flush(surface);
                        assertTrue(dx.submit(false));
                        display.present(index);
                    }
                    painter.endFrame();
                }
            } finally {
                display.retire(0);
            }
        }
    }

    private static D3DDevice.Layer liveFrame(DxGpu gpu, Image background, Paint paint, int color, boolean panel) {
        java.util.function.Consumer<io.github.humbleui.skija.Canvas> draw = out -> {
            out.drawImage(background, 0, 0);
            out.drawRect(Rect.makeXYWH(8, 48, 64, 52), paint.setColor(color));
            out.drawRect(Rect.makeXYWH(8, 128, 64, 20), paint.setColor(0x80ff0000));
        };
        if (!panel) return gpu.drawLayer(draw);
        gpu.begin(true, true).drawRect(Rect.makeXYWH(0, 48, 64, 52), paint.setColor(0xffffff00));
        draw.accept(gpu.begin(false, true));
        assertTrue(gpu.directPanel());
        var top = gpu.top();
        top.getCanvas().clear(0);
        top.getCanvas().drawRect(Rect.makeXYWH(8, 48, 12, 12), paint.setColor(0xffff00ff));
        return gpu.publishPanel(gpu.hud(), top);
    }

    private static void checkPageUpdates(DxGpu gpu, ByteBuffer pixel) {
        int id = glGenTextures();
        int size = com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas.PAGE_SIZE;
        try {
            var version = new DxGpu.PageVersion();
            var rgba = ByteBuffer.allocateDirect(4 * size * size);
            Image previous = null;
            for (int i = 0; i < 4; ++i) {
                if (i != 1) {
                    rgba.clear();
                    int color = i == 0 ? 0xff0000ff : i == 2 ? 0x00ff00ff : 0x0000ffff;
                    while (rgba.hasRemaining()) rgba.putInt(color);
                    glBindTexture(GL_TEXTURE_2D, id);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, size, size, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba.flip());
                    glBindTexture(GL_TEXTURE_2D, 0);
                    if (i == 2) version.changed();
                    if (i == 3) version = new DxGpu.PageVersion();
                }
                Image image = gpu.glyphPage(id, size, size, version);
                assertNotNull(image);
                if (i == 1) assertSame(previous, image);
                else assertNotSame(previous, image);
                assertSame(image, gpu.glyphPage(id, size, size, version));
                assertTrue(gpu.draw(out -> out.drawImage(image, 0, 0)));
                check(pixel, 12, 80, i < 2 ? 255 : 0, i == 2 ? 255 : 0, i == 3 ? 255 : 0);
                // Reuse a page, replace its pixels, and recycle its GL ID. Both perspective
                // transforms must sample this generation, including the first frame after replacement.
                float[] white = quad();
                for (int v = 0; v < white.length; v += 9) white[v + 4] = white[v + 5] = 1;
                for (float tilt : new float[]{.19f, -.31f}) {
                    clear(0, 0, 0);
                    var layer = gpu.beginLyrics(false);
                    assertTrue(gpu.lyrics().segment(layer, image, projection(tilt), 320, 160, white, 0, 1, false));
                    gpu.commitLyrics();
                    try (Image result = gpu.world().makeImageSnapshot()) {
                        assertTrue(gpu.draw(out -> out.drawImage(result, 0, 0)));
                    }
                    check(pixel, 160, 80, i < 2 ? 255 : 0, i == 2 ? 255 : 0, i == 3 ? 255 : 0);
                    check(pixel, 12, 80, 0, 0, 0);
                }
                previous = image;
                gpu.endFrame();
            }
            // An empty frame drops unused snapshots, including on atlas retirement.
            gpu.endFrame();
            assertNotSame(previous, gpu.glyphPage(id, size, size, version));
            gpu.endFrame();
        } finally {
            glDeleteTextures(id);
        }
    }

    private static void checkLyrics(DxGpu gpu, ByteBuffer pixel) {
        int texture = glGenTextures();
        try {
            glBindTexture(GL_TEXTURE_2D, texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            ByteBuffer data = ByteBuffer.allocateDirect(64);
            for (int i = 0; i < 16; i++) data.putInt(0xffffff80);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 4, 4, 0, GL_RGBA, GL_UNSIGNED_BYTE, data.flip());
            glBindTexture(GL_TEXTURE_2D, 0);
            for (float perspective : new float[]{0, .25f}) {
                for (boolean glow : new boolean[]{false, true}) {
                    clear(0, 0, .25f);
                    var canvas = gpu.beginLyrics(glow);
                    var page = gpu.texture(texture, 4, 4);
                    assertTrue(gpu.lyrics().segment(canvas, page, projection(perspective),
                            320, 160, quad(), 0, 1, glow));
                    gpu.commitLyrics();
                    try (Image image = gpu.world().makeImageSnapshot()) {
                        assertTrue(gpu.draw(out -> out.drawImage(image, 0, 0)));
                    }
                    check(pixel, 130, 80, 128, 0, glow ? 64 : 32);
                    check(pixel, 190, 80, 128, 0, glow ? 64 : 32);
                    check(pixel, 12, 80, 0, 0, 64);
                    gpu.endFrame();
                    assertNull(gpu.world());
                }
            }
            checkWindowLyrics(gpu, texture, pixel);
            try (PictureRecorder recorder = new PictureRecorder(); Paint paint = new Paint()) {
                var drawing = recorder.beginRecording(Rect.makeWH(2, 2));
                drawing.drawRect(Rect.makeXYWH(0, 0, 2, 1), paint.setColor(0x80ff0000));
                drawing.drawRect(Rect.makeXYWH(0, 1, 2, 1), paint.setColor(0xff00ff00));
                try (var picture = recorder.finishRecordingAsPicture()) {
                    assertTrue(gpu.renderPage(picture, null, texture, 1, 1, 2, 2));
                }
            }
            float[] white = quad();
            for (int i = 0; i < 36; i += 9) white[i + 4] = white[i + 5] = 1;
            clear(0, 0, 0);
            // Align the four texel centers with GL pixel centers under bilinear sampling.
            float[] centered = projection(0);
            centered[12] = 1f / 320;
            centered[13] = 1f / 160;
            assertTrue(gpu.lyrics().segment(gpu.beginLyrics(false), gpu.texture(texture, 4, 4),
                    centered, 320, 160, white, 0, 1, false));
            gpu.commitLyrics();
            try (Image image = gpu.world().makeImageSnapshot()) {
                assertTrue(gpu.draw(out -> out.drawImage(image, 0, 0)));
            }
            check(pixel, 140, 90, 128, 0, 0);
            check(pixel, 140, 70, 0, 255, 0);
            check(pixel, 100, 90, 128, 128, 128);
            gpu.endFrame();
        } finally {
            glDeleteTextures(texture);
        }
    }
    private static void checkMixedPages(DxGpu gpu) {
        int[] textures = new int[5];
        ByteBuffer reference = ByteBuffer.allocateDirect(320 * 160 * 4);
        ByteBuffer actual = ByteBuffer.allocateDirect(reference.capacity());
        try {
            for (int t = 0; t < textures.length; ++t) {
                glBindTexture(GL_TEXTURE_2D, textures[t] = glGenTextures());
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                var data = ByteBuffer.allocateDirect(64);
                for (int i = 0; i < 16; ++i) {
                    data.put((byte)(70 + 29*t)).put((byte)(20 + 8*i)).put((byte)(255 - t*47))
                            .put((byte)(42 + (t*21+i*11) % 200));
                }
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 4, 4, 0, GL_RGBA, GL_UNSIGNED_BYTE, data.flip());
            }
            glBindTexture(GL_TEXTURE_2D, 0);
            for (int n : new int[]{4, 9, 151, 193}) {
                float[] vertices = new float[n * 36];
                int[] first = new int[n], sizes = new int[n];
                boolean[] light = new boolean[n];
                for (int i = 0; i < n; ++i) {
                    first[i] = i;
                    sizes[i] = 1;
                    light[i] = i % 3 != 2;
                    System.arraycopy(quad(), 0, vertices, i*36, 36);
                    for (int j = i * 36; j < (i+1) * 36; j += 9) {
                        vertices[j] = vertices[j] * .65f + (i % 7 - 3) * .15f;
                        vertices[j + 1] += (i % 5 - 2) * .11f;
                        vertices[j + 4] = .6f;
                        vertices[j + 5] = .4f;
                        vertices[j + 6] = .35f + .13f * (i % 5);
                    }
                }
                int pageCount = n == 9 ? 5 : n == 193 ? 2 : 4;
                java.util.function.IntFunction<Image> resolve = i -> gpu.texture(textures[i % pageCount], 4, 4);
                float[] mvp = projection(n == 4 ? .18f : 0);
                if (n == 9) {
                    // A warped quad in a packed run must retain its two individual perspective mappings.
                    mvp[11] = .28f;
                    vertices[2*36 + 2] = .22f;
                }
                clear(.9f, .22f, .7f);
                assertTrue(gpu.drawLyrics(vertices, mvp, n, first, sizes, light, resolve));
                try (Image image = gpu.world().makeImageSnapshot()) {
                    assertTrue(gpu.draw(out -> out.drawImage(image, 0, 0)));
                }
                glReadPixels(0, 0, 320, 160, GL_RGBA, GL_UNSIGNED_BYTE, reference);
                gpu.endFrame();
                clear(.9f, .22f, .7f);
                assertTrue(gpu.drawWindowLyrics(vertices, mvp, n, first, sizes, light, resolve));
                assertTrue(gpu.hasWindowLyrics());
                assertTrue(gpu.presentWindow(out -> {}));
                glReadPixels(0, 0, 320, 160, GL_RGBA, GL_UNSIGNED_BYTE, actual);
                gpu.endFrame();
                int worst = 0;
                for (int j = 0; j < reference.capacity(); ++j) {
                    int d = Math.abs((reference.get(j) & 255) - (actual.get(j) & 255));
                    worst = Math.max(worst, d);
                }
                assertTrue(worst <= 1, "Mixed pages " + n + " max error " + worst);
                assertEquals(GL_NO_ERROR, glGetError());
            }
        } finally {
            for (int id : textures) if (id != 0) glDeleteTextures(id);
        }
    }

    private static void checkWindowLyrics(DxGpu gpu, int texture, ByteBuffer pixel) {
        var first = new int[]{0};
        var counts = new int[]{1};
        var additive = new boolean[]{true};
        var vertices = quad();
        var tilted = projection(.25f);
        try (Paint paint = new Paint().setColor(0xff00ff00)) {
            for (int i = 0; i < 36; ++i) {
                clear(0, 0, .25f);
                glEnable(GL_SCISSOR_TEST);
                glScissor(0, 0, 320, 28);
                clear(0, 1, 0);
                glDisable(GL_SCISSOR_TEST);
                additive[0] = (i & 1) == 0;
                if (i % 7 == 0) {
                    // A clipped frame must return the reservation and leave the GL target untouched.
                    assertFalse(gpu.drawWindowLyrics(vertices, projection(2), 1, first, counts, additive,
                            unused -> gpu.texture(texture, 4, 4)));
                    assertFalse(gpu.hasWindowLyrics());
                    check(pixel, 130, 80, 0, 0, 64);
                    gpu.endFrame();
                }
                assertTrue(gpu.drawWindowLyrics(vertices, tilted, 1, first, counts, additive,
                        unused -> gpu.texture(texture, 4, 4)));
                assertTrue(gpu.hasWindowLyrics());
                if (i % 9 != 0) {
                    assertTrue(gpu.presentWindow(canvas ->
                            canvas.drawRect(Rect.makeXYWH(16, 0, 20, 16), paint)));
                    check(pixel, 130, 80, 128, 0, additive[0] ? 64 : 32);
                    check(pixel, 190, 80, 128, 0, additive[0] ? 64 : 32);
                    check(pixel, 22, 156, 0, 255, 0);
                    check(pixel, 12, 150, 0, 0, 64);
                    check(pixel, 12, 5, 0, 255, 0);
                }
                gpu.endFrame();
                assertFalse(gpu.hasWindowLyrics());
                assertEquals(GL_NO_ERROR, glGetError());
            }
        }
    }
}
