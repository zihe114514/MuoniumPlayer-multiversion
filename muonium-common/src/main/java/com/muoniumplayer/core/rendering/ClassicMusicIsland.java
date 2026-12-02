package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.ncm.music.LiveStreamSession;
import com.muoniumplayer.core.ncm.spotify.SpotifyConnectMirror;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.screens.ncm.panels.LikeButton;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.Rect;
import io.github.humbleui.types.RRect;

final class ClassicMusicIsland {
    static final double WIDTH = 336, HEIGHT = 148, RADIUS = 28;
    static final double PROGRESS_X = 47, PROGRESS_Y = 78, PROGRESS_WIDTH = 242;
    static final double CONTROLS_Y = 113;
    private static final double[] CONTROLS = {38, 104, 168, 232, 298};

    private ClassicMusicIsland() {}

    static int targetAt(double x, double y) {
        if (x < 0 || x > WIDTH || y < 0 || y > HEIGHT) return 0;
        if (Math.abs(y - PROGRESS_Y) <= 10 && x >= PROGRESS_X && x <= PROGRESS_X + PROGRESS_WIDTH) return 1;
        for (int i = 0; i < CONTROLS.length; i++) {
            double dx = x - CONTROLS[i], dy = y - CONTROLS_Y;
            double radius = i == 2 ? 25 : 21;
            if (dx * dx + dy * dy <= radius * radius) return i + 2;
        }
        return 0;
    }

    static double seekFraction(double x) {
        return Math.max(0, Math.min(1, (x - PROGRESS_X) / PROGRESS_WIDTH));
    }

    static boolean modeAvailable(CloudMusic.PlaybackSnapshot snapshot) {
        boolean room = MpPartyClient.room() != null && MpPartyClient.currentTrack() != null;
        return room || (snapshot.music != null && !CloudMusic.isPersonalFmActive() && !LiveStreamSession.isActive()
                && !ExternalPlayback.isMirroring() && !SpotifyConnectMirror.isMirroring());
    }

    static CloudMusic.PlayMode displayedMode() {
        if (MpPartyClient.room() != null && MpPartyClient.currentTrack() != null) {
            String repeat = MpPartyClient.room().repeat;
            if ("one".equals(repeat)) return CloudMusic.PlayMode.LoopSingle;
            if ("all".equals(repeat)) return CloudMusic.PlayMode.LoopInList;
            return CloudMusic.PlayMode.Sequential;
        }
        return CloudMusic.playMode == null ? CloudMusic.PlayMode.Sequential : CloudMusic.playMode;
    }

    static int accent(CloudMusic.PlaybackSnapshot snapshot) {
        return accent(snapshot.music == null ? null : snapshot.music.getCoverPalette(), NCMTheme.getAccentColor());
    }

    static void paintSurface(Canvas canvas, Path shape, double x, double y, double width, double height,
                             float alpha, CloudMusic.PlaybackSnapshot snapshot) {
        int accent = accent(snapshot);
        int secondary = secondary(snapshot.music == null ? null : snapshot.music.getCoverPalette(), accent);
        int save = canvas.save();
        try {
            canvas.clipPath(shape, true);
            int top = color(0x010204, alpha * .995);
            int mid = color(0x080B10, alpha * .99);
            int bottom = color(0x171A20, alpha * .97);
            fill(canvas, shape, x, y, x, y + height,
                    new int[]{top, mid, bottom}, new float[]{0f, .40f, 1f});
            lobe(canvas, x + width * .21, y + height * .96, width * .62, height * .76,
                    accent, alpha * .22f);
            lobe(canvas, x + width * .77, y + height * 1.03, width * .68, height * .81,
                    secondary, alpha * .18f);
            lobe(canvas, x + width * .49, y + height * 1.08, width * .47, height * .40,
                    mix(accent, secondary, .45), alpha * .12f);
            reflectedEdge(canvas, shape, x, y, width, height, accent, secondary, alpha);
            try (Shader edge = Shader.makeLinearGradient((float) x, (float) y, (float) x, (float) (y + height),
                    new int[]{color(0xE7EAF0, alpha * .12), color(0xD6DAE5, alpha * .025),
                            color(0xE3EBED, alpha * .035), color(0xFFFFFF, alpha * .16)},
                    new float[]{0f, .13f, .65f, 1f})) {
                Paint paint = SkijaGfx.strokeShader(edge, .68);
                canvas.drawPath(shape, paint);
                paint.setShader(null);
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    static void drawContent(Canvas canvas, PulseDynamicIsland owner, Image previous, Image cover,
                            CloudMusic.PlaybackSnapshot snapshot, double x, double y, double width, double height,
                            float alpha, boolean artwork, double fraction, boolean seeking, long elapsed, long now) {
        int saved = canvas.save();
        canvas.translate((float) x, (float) y);
        canvas.scale((float) (width / WIDTH), (float) (height / HEIGHT));
        try {
            if (artwork) PulseDynamicIsland.drawArtwork(canvas, previous, cover, 16, 16, 48, alpha, elapsed);
            String title = snapshot.music == null ? "" : snapshot.music.getName();
            String detail = snapshot.music == null ? "" : snapshot.music.getArtistsName();
            text(canvas, FontManager.pf28bold, title, 78, 29, 241, 0xFFF5F5F7, alpha);
            text(canvas, FontManager.pf20, detail, 78, 53, 241, 0xFFA6A7B2, alpha);
            int accent = accent(snapshot);
            String position = PulseDynamicIsland.formatTime(seeking ? (long) (fraction * snapshot.durationMs) : snapshot.positionMs);
            String duration = PulseDynamicIsland.formatTime(snapshot.durationMs);
            text(canvas, FontManager.pf18, position, 16, PROGRESS_Y, 29, 0xFFA6A7B2, alpha);
            text(canvas, FontManager.pf18, duration, 295, PROGRESS_Y, 29, 0xFFA6A7B2, alpha);
            float railHeight = seeking ? 5 : 3;
            canvas.drawRRect(RRect.makeXYWH((float) PROGRESS_X, (float) (PROGRESS_Y - railHeight * .5),
                    (float) PROGRESS_WIDTH, railHeight, railHeight * .5f), SkijaGfx.fill(color(0xFFFFFF, alpha * .16)));
            canvas.drawRRect(RRect.makeXYWH((float) PROGRESS_X, (float) (PROGRESS_Y - railHeight * .5),
                    (float) (PROGRESS_WIDTH * fraction), railHeight, railHeight * .5f), SkijaGfx.fill(color(accent, alpha)));
            if (snapshot.durationMs > 0) canvas.drawCircle((float) (PROGRESS_X + PROGRESS_WIDTH * fraction),
                    (float) PROGRESS_Y, seeking ? 4 : 2.5f, SkijaGfx.fill(color(accent, alpha)));
            for (int i = 0; i < CONTROLS.length; i++) {
                double press = owner.controlPress(i, now);
                boolean enabled = switch (i) {
                    case 1 -> !LiveStreamSession.isActive() && !(CloudMusic.isPersonalFmActive() && MpPartyClient.room() == null);
                    case 3 -> !LiveStreamSession.isActive();
                    case 4 -> modeAvailable(snapshot);
                    default -> true;
                };
                float opacity = enabled ? alpha : alpha * .3f;
                int save = canvas.save();
                try {
                    canvas.translate((float) CONTROLS[i], (float) CONTROLS_Y);
                    canvas.scale((float) (1 - .12 * press), (float) (1 - .12 * press));
                    if (i == 2) canvas.drawCircle(0, 0, 22, SkijaGfx.fill(color(0xFFFFFF, opacity * .12)));
                    else if (press > .001) canvas.drawCircle(0, 0, 21, SkijaGfx.fill(color(0xFFFFFF, opacity * .1 * press)));
                    String icon;
                    int tint = color(0xEEEEF3, opacity);
                    if (i == 0) {
                        icon = SPlayerIcons.HEART;
                        if (snapshot.music != null && LikeButton.isLiked(snapshot.music)) tint = color(0xFF6482, opacity);
                    } else if (i == 1) icon = "island-backward";
                    else if (i == 2) icon = snapshot.playing ? "island-pause" : "island-play";
                    else if (i == 3) icon = "island-forward";
                    else {
                        CloudMusic.PlayMode mode = displayedMode();
                        icon = switch (mode) {
                            case Random -> SPlayerIcons.SHUFFLE;
                            case LoopSingle -> SPlayerIcons.REPEAT_ONE;
                            case LoopInList -> SPlayerIcons.REPEAT;
                            default -> SPlayerIcons.PLAY_ORDER;
                        };
                        if (mode != CloudMusic.PlayMode.Sequential) tint = color(accent, opacity);
                    }
                    SPlayerIcons.draw(icon, 0, 0, i == 2 ? 20 : i == 0 ? 21.5 : 18, tint);
                } finally { canvas.restoreToCount(save); }
            }
        } finally { canvas.restoreToCount(saved); }
    }

    private static void text(Canvas canvas, CFontRenderer font, String value, double x, double centerY,
                             double width, int tint, float alpha) {
        if (font == null || value == null || value.isEmpty()) return;
        int save = canvas.save();
        try {
            canvas.clipRect(Rect.makeXYWH((float) x, (float) (centerY - 13), (float) width, 26));
            font.drawString(font.trim(value, width), x, font.centeredY(centerY), color(tint, alpha));
        } finally { canvas.restoreToCount(save); }
    }

    private static void reflectedEdge(Canvas canvas, Path shape, double x, double y, double width, double height,
                                      int accent, int secondary, float alpha) {
        int save = canvas.save();
        try {
            canvas.clipRect(Rect.makeXYWH((float) x, (float) (y + height * .70), (float) width, (float) (height * .30)));
            try (Shader reflection = Shader.makeLinearGradient((float) x, (float) y, (float) (x + width), (float) y,
                    new int[]{color(accent, 0), color(accent, alpha * .36),
                            color(mix(accent, secondary, .5), alpha * .20),
                            color(secondary, alpha * .34), color(secondary, 0)},
                    new float[]{0f, .18f, .50f, .82f, 1f})) {
                Paint paint = SkijaGfx.strokeShader(reflection, 5.0);
                canvas.drawPath(shape, paint);
                paint.setShader(null);
                paint = SkijaGfx.strokeShader(reflection, 1.15);
                canvas.drawPath(shape, paint);
                paint.setShader(null);
            }
            lobe(canvas, x + width * .20, y + height + 1.0, width * .34, height * .17,
                    mix(accent, 0xFFFFFF, .20), alpha * .25f);
            lobe(canvas, x + width * .81, y + height + 1.0, width * .30, height * .17,
                    mix(secondary, 0xFFFFFF, .15), alpha * .22f);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    static void lobe(Canvas canvas, double centerX, double centerY, double width, double height,
                     int tint, float opacity) {
        if (width <= 0.0 || height <= 0.0 || opacity <= .001f) return;
        int save = canvas.save();
        try {
            canvas.translate((float) centerX, (float) centerY);
            canvas.scale((float) width, (float) height);
            try (Shader light = Shader.makeRadialGradient(0f, 0f, 1f,
                    new int[]{color(tint, opacity), color(tint, opacity * .45), color(tint, 0)},
                    new float[]{0f, .40f, 1f})) {
                Paint paint = SkijaGfx.fillShader(light);
                canvas.drawCircle(0f, 0f, 1f, paint);
                paint.setShader(null);
            }
        } finally {
            canvas.restoreToCount(save);
        }
    }

    static void fill(Canvas canvas, Path shape, double x0, double y0, double x1, double y1,
                     int[] colors, float[] positions) {
        try (Shader gradient = Shader.makeLinearGradient((float) x0, (float) y0, (float) x1, (float) y1, colors, positions)) {
            Paint paint = SkijaGfx.fillShader(gradient);
            canvas.drawPath(shape, paint);
            paint.setShader(null);
        }
    }

    static int color(int rgb, double alpha) {
        return (Math.max(0, Math.min(255, (int) Math.round(alpha * 255.0))) << 24) | (rgb & 0xFFFFFF);
    }

    static int accent(int[] palette, int fallback) {
        int chosen = fallback;
        double best = -1.0;
        if (palette != null) {
            for (int color : palette) {
                int r = (color >>> 16) & 255;
                int g = (color >>> 8) & 255;
                int b = color & 255;
                int max = Math.max(r, Math.max(g, b));
                int min = Math.min(r, Math.min(g, b));
                double score = (max - min) * .75 + max * .25;
                if (score > best) {
                    best = score;
                    chosen = color;
                }
            }
        }
        return lift(chosen);
    }

    static int secondary(int[] palette, int fallback) {
        if (palette == null || palette.length < 2) return mix(fallback, 0xA8B4D9, .30);
        int chosen = palette[0];
        long best = -1L;
        for (int color : palette) {
            long r = ((color >>> 16) & 255) - ((fallback >>> 16) & 255);
            long g = ((color >>> 8) & 255) - ((fallback >>> 8) & 255);
            long b = (color & 255) - (fallback & 255);
            long distance = r * r + g * g + b * b;
            if (distance > best) {
                best = distance;
                chosen = color;
            }
        }
        return lift(chosen);
    }

        private static int lift(int color) {
        int r = (color >>> 16) & 255;
        int g = (color >>> 8) & 255;
        int b = color & 255;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max - min < 16) return 0xE3E4EC;
        double amount = max < 185 ? (185.0 - max) / (255.0 - max) : .12;
        return mix(color, 0xFFFFFF, amount);
    }

    static int mix(int from, int to, double amount) {
        double t = Double.isFinite(amount) ? Math.max(0.0, Math.min(1.0, amount)) : 0.0;
        int r = (int) Math.round(((from >>> 16) & 255) * (1.0 - t) + ((to >>> 16) & 255) * t);
        int g = (int) Math.round(((from >>> 8) & 255) * (1.0 - t) + ((to >>> 8) & 255) * t);
        int b = (int) Math.round((from & 255) * (1.0 - t) + (to & 255) * t);
        return (r << 16) | (g << 8) | b;
    }
}
