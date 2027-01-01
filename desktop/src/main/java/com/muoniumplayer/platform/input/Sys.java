package com.muoniumplayer.platform.input;

import java.net.URI;
import org.lwjgl.sdl.SDLMisc;

public final class Sys {
    private Sys() {}
    public static boolean openURL(String url) {
        try {
            URI uri = URI.create(url);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && SDLMisc.SDL_OpenURL(uri.toASCIIString());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
