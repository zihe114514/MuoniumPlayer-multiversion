package com.muoniumplayer.render;

import com.muoniumplayer.player.MusicPlatform;
import com.muoniumplayer.render.rendersystem.RenderSystem;
import com.muoniumplayer.render.texture.ITextureObject;
import com.muoniumplayer.ui.components.widgets.ThemedTextureIconWidget;
import com.muoniumplayer.util.Location;
import com.muoniumplayer.render.skija.SkijaGfx;

/** Bundled platform artwork, with the existing glyph as a load-time fallback. */
public final class AppStoreBrandIcons {
    public static final Location QQ_MUSIC = Location.of("/muonium/textures/brands/qqmusic.jpg");
    public static final Location BODIAN = Location.of("/muonium/textures/brands/bodian.jpg");
    // https://music.gdstudio.xyz/images/logo_256.png
    public static final Location GD = Location.of("/muonium/textures/brands/gd.png");

    private AppStoreBrandIcons() { }

    public static Location location(MusicPlatform platform) {
        if (platform == MusicPlatform.QQ) return QQ_MUSIC;
        if (platform == MusicPlatform.BODIAN) return BODIAN;
        if (platform == MusicPlatform.GD) return GD;
        return null;
    }

    public static ThemedTextureIconWidget widget(MusicPlatform platform, String fallback,
                                                  com.muoniumplayer.render.font.CFontRenderer font,
                                                  double x, double y, double size) {
        Location icon = location(platform);
        if (icon == null) return null;
        ThemedTextureIconWidget result = new ThemedTextureIconWidget(icon, fallback, font,
                x, y, size, size);
        result.setClickable(false);
        result.setShouldOverrideMouseCursor(false);
        result.setColor(0xFFFFFFFF);
        return result;
    }

    public static boolean drawCentered(MusicPlatform platform, double centerX, double centerY,
                                       double size, int argb) {
        return drawArtwork(location(platform), centerX, centerY, size, argb);
    }

    public static boolean drawArtwork(Location icon, double centerX, double centerY,
                                      double size, int argb) {
        if (icon == null) return false;
        TextureManager manager = TextureManager.getInstance();
        ITextureObject texture = manager.getTexture(icon);
        if (texture == null) {
            com.muoniumplayer.ui.player.PlayerIconAssets.requestLoad(icon);
            return false;
        }
        manager.bindTexture(icon);
        RenderSystem.linearFilter();
        SkijaGfx.setColor((argb & 0xFF000000) | 0x00FFFFFF);
        try {
            Image.draw(texture, centerX - size * .5, centerY - size * .5,
                    size, size, Image.Type.NoColor);
        } finally {
            SkijaGfx.resetColor();
        }
        return true;
    }
}
