package com.muoniumplayer.desktop;

import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.player.cover.MusicCoverService;
import com.muoniumplayer.ui.player.PlayerScreen.ColorType;
import com.muoniumplayer.ui.player.PlayerTheme;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.RRect;
import io.github.humbleui.types.Rect;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import static com.muoniumplayer.desktop.TrayLayout.*;
import static com.muoniumplayer.desktop.TrayLayout.Action.*;

/** All native drawing objects belong to one popup on the SDL thread. */
final class TrayPainter implements AutoCloseable {
    private final Paint paint = new Paint().setAntiAlias(true).setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND);
    private final Map<String, Path> paths = new HashMap<>();
    private final Font title, body, small;
    private final Image logo;
    private Image cover;
    private byte[] pixels;
    private int text, muted, accent, surface, hover;
    private Action hot;
    private boolean light;

    TrayPainter() throws IOException {
        logo = DesktopArtwork.icon();
        title = font(15.5f, true);
        body = font(14, false);
        small = font(11.5f, false);
    }

    private static Font font(float size, boolean bold) {
        var manager = FontMgr.getDefault();
        for (String name : new String[]{"Microsoft YaHei UI", "Microsoft YaHei", "SimHei", "Segoe UI"}) {
            try (var face = manager.matchFamilyStyle(name, bold ? FontStyle.BOLD : FontStyle.NORMAL)) {
                if (face != null) return new Font(face, size);
            }
        }
        return new Font(null, size);
    }

    private static int color(ColorType role) { return PlayerTheme.getColor(role) | 0xff000000; }

    void render(Canvas c, Action selection, boolean pinned, float preview, long now) {
        hot = selection;
        light = PlayerTheme.isLightPreset();
        text = color(ColorType.PRIMARY_TEXT);
        muted = color(ColorType.SECONDARY_TEXT);
        accent = color(ColorType.ACCENT);
        surface = color(ColorType.GENERIC_BACKGROUND);
        hover = blend(surface, text, .075f);
        c.clear(surface);
        box(c, .5f, .5f, WIDTH - 1, HEIGHT - 1, 15, stroke(blend(surface, text, .20f), 1));
        var state = CloudMusic.getSnapshot();
        var song = state.music != null ? state.music : CloudMusic.currentlyPlaying;
        var thumbnail = MusicCoverService.trayThumbnail(song);
        if (thumbnail != pixels) {
            if (cover != null) cover.close();
            pixels = thumbnail;
            int side = MusicCoverService.THUMBNAIL;
            cover = pixels == null ? null : Image.makeRaster(ImageInfo.makeN32Premul(side, side), pixels, side * 4L);
        }
        box(c, 10, 10, WIDTH - 20, 145, 12, fill(blend(surface, accent, hot == TRACK ? .16f : .085f)));
        box(c, 21, 20, 50, 50, 10, fill(blend(surface, accent, .24f)));
        c.save();
        c.clipRRect(RRect.makeXYWH(21, 20, 50, 50, 10), true);
        if (cover != null) c.drawImageRect(cover, Rect.makeXYWH(21, 20, 50, 50));
        else c.drawImageRect(logo, Rect.makeXYWH(27, 26, 38, 38));
        c.restore();
        String name = song == null ? "MuoniumPlayer" : song.getName();
        String artist = song == null ? "还没有选择歌曲" : state.preparing ? "正在缓冲…" : song.getArtistsName();
        c.drawString(fit(title, name, 185), 84, 40, title, fill(text));
        c.drawString(fit(small, artist, 200), 84, 60, small, fill(muted));
        for (int i = 0; i < 4; i++) {
            float r = state.playing ? 3 + 4 * (float) Math.abs(Math.sin(now / 245_000_000d + i * 1.82)) : 2 + i % 3;
            c.drawLine(278 + i * 4, 37 - r, 278 + i * 4, 37 + r, stroke(state.playing ? accent : muted, 2));
        }
        float fraction = state.durationMs <= 0 ? 0 : Math.min(1, (float) state.positionMs / state.durationMs);
        if (hot == SEEK && preview >= 0) fraction = preview;
        c.drawString(clock(Math.round(fraction * state.durationMs)), 21, 93, small, fill(muted));
        String duration = clock(state.durationMs);
        c.drawString(duration, WIDTH - 20 - small.measureTextWidth(duration), 93, small, fill(muted));
        slider(c, SEEK_LEFT, SEEK_RIGHT, 89, fraction, hot == SEEK);

        String repeat = switch (CloudMusic.playMode) {
            case Random -> "M3 5H5C11 5 13 19 19 19H21 M18 16L21 19 18 22 M3 19H5C7 19 8 17 10 14 M14 9C16 6 17 5 19 5H21 M18 2L21 5 18 8";
            case LoopSingle -> "M4 9V8Q4 5 7 5H19L16 2 M19 5L16 8 M20 15V16Q20 19 17 19H5L8 16 M5 19L8 22 M10 11L12 9V15";
            case LoopInList -> "M3 12V9Q3 5 7 5H20L17 2 M20 5L17 8 M21 12V15Q21 19 17 19H4L7 16 M4 19L7 22";
            case Sequential -> "M3 6H17 M3 12H13 M3 18H12 M17 10L21 14 17 18";
        };
        key(c, MODE, 36, repeat, 18, muted);
        key(c, PREVIOUS, 96, "M5 5V19 M19 5L9 12 19 19Z", 21, text);
        c.drawCircle(160, 128, hot == PLAY ? 22 : 20, fill(accent));
        int contrast = brightness(accent) > 156 ? 0xff211c22 : 0xffffffff;
        icon(c, state.playing ? "M6.5 5H10V19H6.5Z M14 5H17.5V19H14Z" : "M7 4L20 12 7 20Z", 160, 128, 22, contrast, true);
        key(c, NEXT, 224, "M19 5V19 M5 5L15 12 5 19Z", 21, text);
        key(c, QUEUE, 284, "M3 5H20 M3 11H13 M3 17H10 M20 10V17 A3 3 0 1 1 17 14H20", 19, muted);
        float volume = CloudMusic.displayVolume();
        if (hot == MUTE) c.drawCircle(31, 180, 16, fill(hover));
        icon(c, volume <= .001f
                ? "M3 9H7L12 5V19L7 15H3Z M16 9L22 15 M16 15L22 9"
                : "M3 9H7L12 5V19L7 15H3Z M16 8Q20 12 16 16 M19 5Q25 12 19 19", 31, 180, 20, text, false);
        slider(c, VOLUME_LEFT, VOLUME_RIGHT, 180, volume, true);
        String percent = Math.round(volume * 100) + "%";
        c.drawString(percent, 300 - small.measureTextWidth(percent), 184, small, fill(muted));
        line(c, 204);
        row(c, SHOW, 231, "显示主窗口", "M4 4H20Q22 4 22 6V18Q22 20 20 20H4Q2 20 2 18V6Q2 4 4 4Z M2 9H22 M6 6.5H6.1");
        row(c, PIN, 271, "窗口置顶", "M7 4H17 M9 4V10L5 14V15H19V14L15 10V4 M12 15V21");
        box(c, 266, 262, 32, 18, 9, fill(pinned ? accent : blend(surface, text, .20f)));
        c.drawCircle(pinned ? 289 : 275, 271, 6.5f, fill(0xffffffff));
        row(c, SETTINGS, 311, "播放器设置", "M4 6H8 M12 6H20 M4 12H14 M18 12H20 M4 18H6 M10 18H20 M10 4A2 2 0 1 0 10 8A2 2 0 1 0 10 4 M16 10A2 2 0 1 0 16 14A2 2 0 1 0 16 10 M8 16A2 2 0 1 0 8 20A2 2 0 1 0 8 16");
        line(c, 336);
        row(c, EXIT, 360, "退出播放器", "M12 3V12 M6 6A9 9 0 1 0 18 6");
    }

    private void key(Canvas c, Action action, int x, String path, int size, int ink) {
        if (hot == action) c.drawCircle(x, 128, 17, fill(hover));
        icon(c, path, x, 128, size, hot == action ? accent : ink, false);
    }

    private void slider(Canvas c, int left, int right, int y, float value, boolean thumb) {
        float end = left + (right - left) * Math.max(0, Math.min(1, value));
        c.drawLine(left, y, right, y, stroke(blend(surface, text, .17f), 3.4f));
        if (end > left) c.drawLine(left, y, end, y, stroke(accent, 3.4f));
        if (thumb) c.drawCircle(end, y, 5, fill(accent));
    }

    private void row(Canvas c, Action action, int y, String label, String svg) {
        int ink = action == EXIT && hot == EXIT ? (light ? 0xffbb284b : 0xffff91aa) : text;
        if (hot == action) box(c, 10, y - 18, 300, 36, 8, fill(hover));
        icon(c, svg, 32, y, 18, hot == action ? ink : muted, false);
        c.drawString(label, 54, y + 5, body, fill(ink));
    }

    private void icon(Canvas c, String svg, float x, float y, float side, int color, boolean solid) {
        Path path = paths.computeIfAbsent(svg, Path::makeFromSVGString);
        c.save();
        c.translate(x - side * .5f, y - side * .5f);
        c.scale(side / 24, side / 24);
        c.drawPath(path, solid ? fill(color) : stroke(color, 1.85f));
        c.restore();
    }

    private void box(Canvas c, float x, float y, float w, float h, float r, Paint pen) {
        c.drawRRect(RRect.makeXYWH(x, y, w, h, r), pen);
    }
    private void line(Canvas c, int y) { c.drawLine(19, y, 301, y, stroke(blend(surface, text, .12f), 1)); }
    private Paint fill(int ink) { return paint.setMode(PaintMode.FILL).setColor(ink); }
    private Paint stroke(int ink, float width) { return paint.setMode(PaintMode.STROKE).setStrokeWidth(width).setColor(ink); }

    private static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    private static String fit(Font font, String label, int limit) {
        if (label == null || label.isBlank()) return "—";
        if (font.measureTextWidth(label) <= limit) return label;
        int lo = 0, hi = label.codePointCount(0, label.length());
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (font.measureTextWidth(label.substring(0, label.offsetByCodePoints(0, mid)) + "…") <= limit) lo = mid;
            else hi = mid - 1;
        }
        return label.substring(0, label.offsetByCodePoints(0, lo)) + "…";
    }

    private static int brightness(int rgb) {
        return ((rgb >>> 16 & 255) * 30 + (rgb >>> 8 & 255) * 59 + (rgb & 255) * 11) / 100;
    }

    private static int blend(int a, int b, float t) {
        int value = 0xff000000;
        for (int shift = 0; shift < 24; shift += 8)
            value |= Math.round((a >> shift & 255) * (1 - t) + (b >> shift & 255) * t) << shift;
        return value;
    }

    @Override public void close() {
        if (cover != null) cover.close();
        logo.close();
        for (Path path : paths.values()) path.close();
        paths.clear();
        title.close();
        body.close();
        small.close();
        paint.close();
    }
}
