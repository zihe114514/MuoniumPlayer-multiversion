package com.muoniumplayer.desktop;

import com.muoniumplayer.api.impl.SkijaStateManager;
import com.muoniumplayer.render.skija.SkijaImages;
import com.muoniumplayer.platform.gl.GL11;

/** Skija can upload decoded CPU pixels without sharing the game's OpenGL object namespace. */
final class DesktopPaint extends SkijaStateManager {
    @Override public int generateTexture() {
        return SkijaImages.usesRasterTextures() ? SkijaImages.newRasterHandle() : GL11.glGenTextures();
    }

    @Override public void deleteTexture(int id) {
        if (SkijaImages.usesRasterTextures()) SkijaImages.deleteRaster(id);
        else GL11.glDeleteTextures(id);
    }
}
