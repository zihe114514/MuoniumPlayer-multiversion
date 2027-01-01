package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.rendering.AppStoreBrandIcons;
import com.muoniumplayer.core.rendering.BrandVectorIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.widgets.BrandIconWidget;
import com.muoniumplayer.core.rendering.ui.widgets.ThemedTextureIconWidget;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.RRect;

public final class PlatformAppIcons {
    public static final Location QQ_MUSIC = AppStoreBrandIcons.QQ_MUSIC;
    public static final Location BODIAN = AppStoreBrandIcons.BODIAN;
    // App Store artwork, 128px. Keep the compact HUD's monochrome marks separate.
    private static final Location NETEASE = Location.of("/muonium/textures/brands/netease.jpg");
    private static final Location KUGOU = Location.of("/muonium/textures/brands/kugou.jpg");
    private static final Location YOUTUBE = Location.of("/muonium/textures/brands/ytmusic.jpg");
    private static final Location BILIBILI = Location.of("/muonium/textures/brands/bilibili.jpg");
    private static final Location QISHUI = Location.of("/muonium/textures/brands/qishui.jpg");
    private static final Location SPOTIFY = Location.of("/muonium/textures/brands/spotify.jpg");
    private static final Location APPLE = Location.of("/muonium/textures/brands/apple.jpg");
    static final double CORNER_RATIO = .235;

    private PlatformAppIcons() { }

    public static Location location(MusicPlatform platform) {
        if (platform == null) return null;
        return switch (platform) {
            case NETEASE -> NETEASE;
            case KUGOU -> KUGOU;
            case YOUTUBE -> YOUTUBE;
            case BILIBILI -> BILIBILI;
            case QISHUI -> QISHUI;
            case SPOTIFY -> SPOTIFY;
            case APPLE -> APPLE;
            default -> AppStoreBrandIcons.location(platform);
        };
    }

    public static BrandIconWidget vector(MusicPlatform platform, double size) {
        return new BrandIconWidget((x, y, width, height, ink) ->
                BrandVectorIcons.drawIn(platform, x, y, width, height, ink), size);
    }

    public static ThemedTextureIconWidget widget(MusicPlatform platform, String fallback,
                                                  CFontRenderer font, double x, double y, double size) {
        Location icon = location(platform);
        if (icon == null) return null;
        ThemedTextureIconWidget mark = new ThemedTextureIconWidget(icon, fallback, font, x, y, size, size) {
            @Override public void onRender(double mouseX, double mouseY) {
                drawTile(platform, icon, getX() + getWidth() * .5, getY() + getHeight() * .5,
                        Math.min(getWidth(), getHeight()), getHexColor(), fallback, font);
            }
        };
        mark.setClickable(false);
        mark.setShouldOverrideMouseCursor(false);
        mark.setColor(0xFFFFFFFF);
        return mark;
    }

    public static boolean drawCentered(MusicPlatform platform, double centerX, double centerY,
                                       double size, int argb) {
        Location icon = location(platform);
        return icon != null && drawTile(platform, icon, centerX, centerY, size, argb,
                MusicSourceOverlay.brandGlyph(platform), MusicSourceOverlay.brandFont(platform));
    }

    private static boolean drawTile(MusicPlatform platform, Location icon, double centerX, double centerY,
                                    double size, int argb, String glyph, CFontRenderer font) {
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null || size <= 0) return false;
        if ((argb >>> 24) == 0) return true;
        int save = canvas.save();
        try {
            RRect tile = bounds(centerX, centerY, size);
            canvas.clipRRect(tile, true);
            if (AppStoreBrandIcons.drawArtwork(icon, centerX, centerY, size, argb)) return true;
            // 等待异步上传时仍保留同一轮廓及中心，避免从裸图形跳到方块。
            int alpha = argb & 0xFF000000;
            int brand = platform.getBrandColor();
            boolean dark = platform == MusicPlatform.QISHUI || platform == MusicPlatform.SPOTIFY;
            int bg = switch (platform) {
                case QQ, YOUTUBE, APPLE -> 0xFFFFFF;
                case QISHUI, SPOTIFY -> 0x101012;
                default -> brand;
            };
            canvas.drawRRect(tile, SkijaGfx.fill(alpha | bg));
            int ink = alpha | (dark || bg == 0xFFFFFF ? brand : 0xFFFFFF);
            if (BrandVectorIcons.drawCentered(platform, centerX, centerY, size * .8, ink)) return true;
            if (font == null || glyph == null || glyph.isEmpty()) return false;
            double glyphWidth = font.getStringWidthD(glyph);
            double scale = size * .75 / Math.max(1, Math.max(glyphWidth, font.getFontHeight()));
            SPlayerStyle.textScaled(font, glyph, centerX - glyphWidth * scale * .5, centerY, 0, ink, scale);
            return true;
        } finally {
            canvas.restoreToCount(save);
        }
    }

    static RRect bounds(double cx, double cy, double size) {
        return RRect.makeXYWH((float) (cx - size * .5), (float) (cy - size * .5),
                (float) size, (float) size, (float) (size * CORNER_RATIO));
    }
}
