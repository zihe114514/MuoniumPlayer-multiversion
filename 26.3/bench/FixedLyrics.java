package com.muoniumplayer.compat.d3d12;

import com.muoniumplayer.render.d3d12.D3DDevice;
import com.muoniumplayer.render.d3d12.DxLibrary;
import com.muoniumplayer.render.skija.SkijaNatives;
import io.github.humbleui.skija.*;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import static org.lwjgl.sdl.SDLInit.*;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.sdl.SDLError.SDL_GetError;
import static org.lwjgl.sdl.SDLProperties.SDL_GetPointerProperty;

/**
 * One isolated presenter with the production projected-quad renderer. All three Skia
 * targets receive the same atlas, per-glyph colors, camera, clock and triangle order.
 * No Minecraft simulation, game textures, sleeping or per-frame readbacks.
 */
public final class FixedLyrics {
    private static final int W = 1280, H = 720, EM = 64, COLS = 17;
    private static final String[] TEXT = {
        "微光穿过安静的山谷照在蓝色的河面上",
        "远处的灯塔亮起相机开始记录星空轨迹",
        "观测站的玻璃窗映出一行行跳动的数字"
    };
    private static final int ROWS = TEXT.length, N = COLS * ROWS;
    private static final float[] VP = {1,0,0,0, 0,1,0,0, 0,0,1,.38f, 0,0,0,1};
    private static final int STRIDE = 36;
    private final float[] vertices = new float[STRIDE * N];
    private final String backend;
    private final long warm = Long.getLong("bench.warm", 8000L) * 1_000_000;
    private final long duration = Long.getLong("bench.ms", 30000L) * 1_000_000;

    public static void main(String[] args) throws Exception {
        if (!SkijaNatives.ensureLoaded()) throw new IllegalStateException(SkijaNatives.failure());
        if (!SDL_Init(SDL_INIT_VIDEO)) throw new IllegalStateException(SDL_GetError());
        try { new FixedLyrics(args[0]).run(); }
        finally { SDL_Quit(); }
    }

    private FixedLyrics(String backend) {
        this.backend = backend;
        for (String line : TEXT) if (line.length() != COLS) throw new AssertionError(line.length());
    }

    private void run() throws Exception {
        boolean gl = backend.equals("opengl");
        if (gl) {
            check(SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 3));
            check(SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 3));
            check(SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_CORE));
            check(SDL_GL_SetAttribute(SDL_GL_STENCIL_SIZE, 8));
        }
        long window = SDL_CreateWindow("Fixed 3D lyric probe", W, H, SDL_WINDOW_HIDDEN | (gl ? SDL_WINDOW_OPENGL : 0L));
        check(window != 0);
        try {
            if (gl) openGL(window);
            else composition(SDL_GetPointerProperty(SDL_GetWindowProperties(window), SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0));
        } finally { SDL_DestroyWindow(window); }
    }

    private void openGL(long window) throws Exception {
        long gl = SDL_GL_CreateContext(window);
        check(gl != 0);
        try {
            check(SDL_GL_MakeCurrent(window, gl));
            GL.createCapabilities();
            check(SDL_GL_SetSwapInterval(0));
            System.out.println("FIXED-GPU " + GL11.glGetString(GL11.GL_RENDERER));
            try (DirectContext ctx = DirectContext.makeGL();
                 BackendRenderTarget target = BackendRenderTarget.makeGL(W,H,0,8,0,FramebufferFormat.GR_GL_RGBA8);
                 Surface out = Surface.wrapBackendRenderTarget(ctx, target, SurfaceOrigin.BOTTOM_LEFT,
                         ColorType.RGBA_8888, ColorSpace.getSRGB())) {
                measure(ctx, new Presenter() {
                    public Surface acquire() { return out; }
                    public void present() { check(SDL_GL_SwapWindow(window)); }
                });
                check(ctx.submit(true));
                if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new AssertionError("OpenGL error");
            }
        } finally {
            GL.setCapabilities(null);
            SDL_GL_DestroyContext(gl);
        }
    }

    private void composition(long hwnd) throws Exception {
        check(hwnd != 0);
        Path dll = DxLibrary.resolve();
        try (VulkanOutput vk = backend.equals("vulkan") ? new VulkanOutput(dll,W,H,0) : null;
             D3DDevice display = D3DDevice.composition(dll, hwnd,W,H, vk == null ? 0 : vk.adapter());
             DirectContext ctx = vk != null ? vk.context(display)
                     : DirectContext.makeDirect3D(display.adapter(), display.device(), display.queue());
             DxWorker.Targets targets = new DxWorker.Targets()) {
            targets.create(display, ctx, W,H, vk);
            System.out.println("FIXED-GPU " + display.compositionGpu());
            try {
                measure(ctx, new Presenter() {
                    int index;
                    public Surface acquire() {
                        for (int retry = 0; retry < 100; retry++) {
                            index = display.nextBuffer();
                            if (index >= 0) {
                                if (vk != null) vk.acquire(index);
                                return targets.surface(index);
                            }
                            if (index != -1) break;
                        }
                        throw new AssertionError("No swap buffer " + index);
                    }
                    public void present() {
                        if (vk != null) vk.copy(display, index);
                        display.present(index, true);
                    }
                });
            } finally {
                try { display.retire(0); }
                finally { if (vk != null) vk.retire(); }
            }
        }
    }

    interface Presenter {
        Surface acquire();
        void present();
    }

    private static void check(boolean ok) {
        if (!ok) throw new IllegalStateException(SDL_GetError());
    }

    private static Image atlas() throws Exception {
        int w = EM * COLS, h = EM * ROWS;
        try (var stream = FixedLyrics.class.getResourceAsStream("/muonium/fonts/pf_middleblack.ttf");
             Data data = Data.makeFromBytes(stream.readAllBytes());
             Typeface face = FontMgr.getDefault().makeFromData(data);
             Font font = new Font(face, 48);
             Surface surface = Surface.makeRasterN32Premul(w,h);
             Paint paint = new Paint().setColor(-1);
             Bitmap bitmap = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvas.clear(0);
            for (int i=0; i<N; i++) {
                int col = i % COLS;
                canvas.drawString(TEXT[i/COLS].substring(col, col+1), col*EM + 6, i/COLS*EM + 50, font, paint);
            }
            check(bitmap.allocN32Pixels(w,h) && surface.readPixels(bitmap,0,0));
            byte[] pixels = bitmap.readPixels(ImageInfo.makeN32Premul(w,h), (long)w*4, 0,0);
            // Input from the GL exchange carries straight RGBA in a premul-labelled resource.
            for (int j=0; j<pixels.length; j+=4) pixels[j] = pixels[j+1] = pixels[j+2] = (byte)255;
            return Image.makeRaster(ImageInfo.makeN32Premul(w,h), pixels, (long)w*4);
        }
    }

    private void scene(long elapsed) {
        double t = (elapsed % 6_000_000_000L) * 1e-9;
        for (int i=0; i<N; ++i) {
            int row = i / COLS, col = i % COLS;
            double progress = t * 8 - i;
            float sung = (float)Math.max(0, Math.min(1, progress + 1));
            float pulse = (float)Math.max(0, 1 - Math.abs(progress));
            float x = (col - 8f) * .091f;
            float y = (.22f - row * .22f) + .02f * pulse;
            float size = 1 + .13f * pulse;
            for (int k=0; k<4; k++) {
                int j = i * STRIDE + k * 9;
                boolean left = k < 2, top = k == 0 || k == 3;
                float px = x + (left ? -.046f : .046f)*size;
                vertices[j] = px;
                vertices[j+1] = y + (top ? .082f : -.082f)*size;
                vertices[j+2] = row == 1 ? 0 : (row == 0 ? .17f : -.17f)*px;
                vertices[j+3] = .39f + .61f*sung;
                vertices[j+4] = .74f + .19f*sung;
                vertices[j+5] = 1 - .36f*sung;
                vertices[j+6] = .63f + .37f*sung;
                vertices[j+7] = (col + (left ? 0 : 1)) / (float)COLS;
                vertices[j+8] = (row + (top ? 0 : 1)) / (float)ROWS;
            }
        }
    }

    private void draw(DxLyrics renderer, Canvas canvas, Image page, long t) {
        canvas.clear(0);
        scene(t);
        check(renderer.segment(canvas, page, VP, W,H, vertices,0,N,false));
    }

    private void checkPixels(DirectContext ctx, DxLyrics renderer, Image page, long at) throws Exception {
        try (Surface checkSurface = Surface.makeRenderTarget(ctx, false, ImageInfo.makeN32Premul(W,H));
             Bitmap pixels = new Bitmap()) {
            draw(renderer, checkSurface.getCanvas(), page, at);
            ctx.flush(checkSurface);
            check(ctx.submit(true) && pixels.allocN32Pixels(W,H) && checkSurface.readPixels(pixels,0,0));
            byte[] raw = pixels.readPixels(ImageInfo.makeN32Premul(W,H), W*4,0,0);
            int[] coverage = new int[N];
            for (int i=0; i<N; i++) {
                int a = i*STRIDE;
                float x = (vertices[a] + vertices[a+18])*.5f, y = (vertices[a+1]+vertices[a+19])*.5f;
                float w = 1 + .38f * (vertices[a+2] + vertices[a+20])*.5f;
                int cx = Math.round(W*(1+x/w)*.5f), cy = Math.round(H*(1-y/w)*.5f);
                for (int dy=-19; dy<=19; dy++)
                    for (int dx=-19; dx<=19; dx++) if ((raw[((cy+dy)*W+cx+dx)*4+3]&255)>20) ++coverage[i];
            }
            if (Arrays.stream(coverage).min().orElse(0)<16) throw new AssertionError("missing glyph " + Arrays.toString(coverage));
            Files.write(Path.of("readback-" + at + ".bgra"),raw);
        }
    }

    private void measure(DirectContext ctx, Presenter presenter) throws Exception {
        long[] timestamps = new long[200000], alloc = new long[timestamps.length], draw = new long[timestamps.length];
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().threadId();
        int n = 0;
        try (Image page = atlas(); DxLyrics renderer = new DxLyrics()) {
            for (long t : new long[]{0, 1_415_000_000L, 2_852_000_000L, 5_702_000_000L})
                checkPixels(ctx, renderer, page, t);
            long epoch = System.nanoTime(), now = epoch;
            do {
                Surface surface = presenter.acquire();
                draw(renderer, surface.getCanvas(), page, now-epoch);
                ctx.flush(surface);
                check(ctx.submit(false));
                presenter.present();
                now = System.nanoTime();
            } while (now-epoch < warm);
            timestamps[0] = now;
            alloc[0] = bean.getThreadAllocatedBytes(tid);
            do {
                if (++n >= timestamps.length) throw new AssertionError("capture exceeded capacity");
                Surface surface = presenter.acquire();
                long before = System.nanoTime();
                draw(renderer, surface.getCanvas(), page, now-timestamps[0]);
                draw[n] = System.nanoTime()-before;
                ctx.flush(surface);
                check(ctx.submit(false));
                presenter.present();
                timestamps[n] = now = System.nanoTime();
                alloc[n] = bean.getThreadAllocatedBytes(tid);
            } while (now - timestamps[0] < duration);
        }
        StringBuilder csv = new StringBuilder("frame,end_ns,interval_ns,render_alloc_B,draw_ns\n");
        for (int i=1; i<=n; ++i)
            csv.append(i).append(',').append(timestamps[i]-timestamps[0]).append(',').append(timestamps[i]-timestamps[i-1])
                    .append(',').append(alloc[i]-alloc[i-1]).append(',').append(draw[i]).append('\n');
        Files.writeString(Path.of("solo.csv"), csv);
        System.out.printf(Locale.ROOT, "FIXED-DONE %s %d x %d glyphs=%d elapsed=%d n=%d FPS=%.2f%n",
                backend,W,H,N,timestamps[n]-timestamps[0],n,n*1e9/(timestamps[n]-timestamps[0]));
    }
}
