package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.skija.SkijaGlBlit;
import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.d3d12.D3DDevice;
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
            verifyIndependentTransition(hwnd);
        } finally {
            if (window != 0) SDL_DestroyWindow(window);
            SDL_Quit();
        }
    }

    private static void verifyIndependentTransition(long hwnd) throws InterruptedException {
        assertFalse(CompositionWorker.PROBE, "This must exercise the normal animation clock");
        try (CompositionWorker worker = new CompositionWorker(hwnd, 320, 160)) {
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
            try (DxCapture capture = new DxCapture(true);
                 var scratch = io.github.humbleui.skija.Surface.makeRasterN32Premul(320, 160)) {
                var hud = (CompositionCanvas) capture.begin(scratch.getCanvas(), 320, 160, true, true);
                var clock = new CompositionPlayback.Clock(System.nanoTime(), 0, 500, 1);
                hud.insert(new CompositionPlayback.Bar(clock, 10, 20, 300, 8, 0, -1, 0, 0, 0, 0, false));
                assertTrue(capture.finish());
                assertTrue(worker.submit(capture, DxCapture.HUD, false, null));
            }
            timeout = System.nanoTime() + 2_000_000_000L;
            while (worker.presentCount() < baseline + 3 && System.nanoTime() < timeout) Thread.sleep(10);
            assertTrue(worker.presentCount() >= baseline + 3, "No independent progress updates");
            assertNull(worker.failure());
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
}
