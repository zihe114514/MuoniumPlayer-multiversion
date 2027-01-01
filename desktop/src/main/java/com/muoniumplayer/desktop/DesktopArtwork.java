package com.muoniumplayer.desktop;

import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Image;
import java.io.IOException;
import static org.lwjgl.sdl.SDLPixels.SDL_PIXELFORMAT_RGBA32;
import static org.lwjgl.sdl.SDLSurface.SDL_CreateSurfaceFrom;
import static org.lwjgl.sdl.SDLSurface.SDL_DestroySurface;
import static org.lwjgl.sdl.SDLVideo.SDL_SetWindowIcon;
import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;

/** Decode the project's original assets. SDL copies the icon before the buffer is released. */
final class DesktopArtwork {
    private DesktopArtwork() {}

    static Image icon() throws IOException { return load("/assets/muonium/icon.png"); }

    static Image cover() throws IOException { return load("/muonium/textures/first-light.png"); }

    private static Image load(String resource) throws IOException {
        try (var stream = DesktopArtwork.class.getResourceAsStream(resource)) {
            if (stream == null) throw new IOException("Missing player asset " + resource);
            return Image.makeFromEncoded(stream.readAllBytes());
        }
    }

    static void setWindowIcon(DesktopWindow window) throws IOException {
        try (var image = icon(); var bitmap = Bitmap.makeFromImage(image)) {
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            var pixels = memAlloc(Math.multiplyExact(4, Math.multiplyExact(w, h)));
            try {
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int argb = bitmap.getColor(x, y);
                        pixels.put((byte) (argb >>> 16)).put((byte) (argb >>> 8))
                                .put((byte) argb).put((byte) (argb >>> 24));
                    }
                }
                pixels.flip();
                var icon = SDL_CreateSurfaceFrom(w, h, SDL_PIXELFORMAT_RGBA32, pixels, w * 4);
                DesktopWindow.require(icon != null);
                try { DesktopWindow.require(SDL_SetWindowIcon(window.handle(), icon)); }
                finally { SDL_DestroySurface(icon); }
            } finally {
                memFree(pixels);
            }
        }
    }
}
