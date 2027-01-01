package com.muoniumplayer.core.rendering;

import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * SPlayer 风格主界面的矢量图标入口。
 *
 * <p>路径来自 {@link SPlayerIconData}。播放器的小图标复用单通道覆盖率，颜色和透明度由当前帧给出。</p>
 */
public final class SPlayerIcons {

    public static final String HOME = "house";
    public static final String MUSIC = "music";
    public static final String USER = "user";
    public static final String USER_ROUND = "user-round";
    public static final String DISC = "disc-3";
    public static final String FOLDER = "folder";
    public static final String CHART_PIE = "chart-pie";
    public static final String LIBRARY = "library";
    public static final String HEART = "heart";
    public static final String HEART_OFF = "heart-off";
    public static final String STAR = "star";
    public static final String HISTORY = "history";
    public static final String DOWNLOAD = "download";
    public static final String CLOUD = "cloud";
    public static final String LIST_MUSIC = "list-music";
    public static final String SORT_ORIGINAL = "sort-original";
    public static final String SORT_REVERSE = "sort-reverse";
    public static final String SORT_NAME = "sort-name";
    public static final String LIST_PLUS = "list-plus";
    public static final String PLUS = "plus";
    public static final String MINUS = "minus";
    public static final String CLOSE = "x";
    public static final String CHECK = "check";
    public static final String CHEVRON_DOWN = "chevron-down";
    public static final String CHEVRON_UP = "chevron-up";
    /** 列表右下角「回到顶部」（SPlayer SongList 的浮动按钮）。 */
    public static final String ARROW_UP = "arrow-up";
    public static final String CHEVRON_LEFT = "chevron-left";
    public static final String CHEVRON_RIGHT = "chevron-right";
    public static final String SEARCH = "search";
    /** 搜索无结果：放大镜里一个叉（SPlayer 搜索页的空结果态）。 */
    public static final String SEARCH_X = "search-x";
    public static final String SETTINGS = "settings";
    public static final String PLAY = "play";
    public static final String PAUSE = "pause";
    public static final String SKIP_BACK = "skip-back";
    public static final String SKIP_FORWARD = "skip-forward";
    public static final String REPEAT = "repeat";
    public static final String REPEAT_ONE = "repeat-1";
    public static final String SHUFFLE = "shuffle";
    public static final String INFINITY = "infinity";
    public static final String VOLUME_X = "volume-x";
    public static final String VOLUME_1 = "volume-1";
    public static final String VOLUME_2 = "volume-2";
    public static final String CAPTIONS = "captions";
    public static final String RADIO = "radio";
    public static final String ELLIPSIS = "ellipsis";
    public static final String ELLIPSIS_VERTICAL = "ellipsis-vertical";
    public static final String HEADPHONES = "headphones";
    public static final String CALENDAR = "calendar";
    public static final String CALENDAR_DAYS = "calendar-days";
    public static final String HOURGLASS = "hourglass";
    public static final String GLOBE = "globe";
    /** 歌单页头「在线音源」那枚（SPlayer 用的是 globe-2，纹样与 globe 不同）。 */
    public static final String GLOBE_2 = "globe-2";
    public static final String HARD_DRIVE = "hard-drive";
    public static final String TRASH = "trash-2";
    /** 队列表头的「定位」：lucide {@code locate-fixed}，几何在 {@link FoliaLucideIcons} 那张表里。 */
    public static final String LOCATE = FoliaLucideIcons.LOCATE;
    public static final String PENCIL = "pencil";
    public static final String USERS = "users";
    public static final String USER_PLUS = "user-plus";
    public static final String SLIDERS = "sliders-horizontal";
    public static final String REFRESH = "refresh-cw";
    /** 顺时针单箭头（SPlayer 搜索页「重试」按钮上的图标；不是 refresh-cw）。 */
    public static final String ROTATE_CW = "rotate-cw";
    public static final String PALETTE = "palette";
    public static final String TYPOGRAPHY = "a-large-small";
    public static final String EXTERNAL = "square-arrow-out-up-right";
    public static final String LOADER = "loader-circle";
    public static final String MEGAPHONE = "megaphone";
    public static final String TROPHY = "trophy";
    public static final String FLAME = "flame";
    public static final String CLOCK = "clock";
    public static final String PODCAST = "podcast";
    public static final String SPARKLES = "sparkles";
    public static final String CROWN = "crown";
    public static final String LINK = "link";
    /** 「复制」：lucide {@code copy}，歌曲菜单「更多操作」里的三项都用它（SPlayer 同位）。 */
    public static final String COPY = "copy";
    public static final String IMPORT = "import";
    public static final String DICES = "dices";
    public static final String ALBUM = "album";
    public static final String TV = "tv";
    public static final String SMARTPHONE = "smartphone";
    public static final String AUDIO_LINES = "audio-lines";
    public static final String WAND = "wand-sparkles";
    public static final String GAUGE = "gauge";
    public static final String MIC_VOCAL = "mic-vocal";
    public static final String PLAY_ORDER = "sp-play-order";
    public static final String HEART_MODE = "heart-pulse";
    public static final String PIPETTE = "pipette";
    public static final String CIRCLE_PLAY = "circle-play";
    /** 全局设置分类菜单与设置行控件用的一组。 */
    public static final String COG = "settings-2";
    public static final String INFO = "info";
    /** 一排高低不一的竖条：音乐频谱。 */
    public static final String AUDIO_WAVEFORM = "audio-waveform";
    public static final String KEYBOARD = "keyboard";
    public static final String MONITOR = "monitor";
    public static final String IMAGE = "image";
    public static final String TYPE = "type";
    public static final String DATABASE = "database";
    public static final String PARTY_POPPER = "party-popper";
    public static final String GAMEPAD = "gamepad-2";
    public static final String SWEEP = "trash-2";
    public static final String CHECK_SQUARE = "list-checks";
    public static final String LAYOUT_GRID = "layout-grid";
    /** 错误态标题上方那枚警示三角（SPlayer 的 {@code IconLucideTriangleAlert}）。 */
    public static final String TRIANGLE_ALERT = "triangle-alert";

    // 一起听专用线稿，与播放器共用 24 格网、圆端描边及蒙版生命周期。
    public static final String KEY_ROUND = "key-round";
    public static final String DOOR_EXIT = "door-exit";
    public static final String LOCK = "lock";
    public static final String VOTE = "vote";
    public static final String MAIL = "mail";
    public static final String MAIL_DOT = "mail-dot";
    public static final String COMPASS = "compass";
    public static final String CIRCLE_PAUSE = "circle-pause";
    public static final String CIRCLE_CLOSE = "circle-close";
    public static final String BAN = "ban";
    public static final String SHIELD = "shield";
    public static final String CLOUD_CHECK = "cloud-check";
    public static final String CLOUD_OFF = "cloud-off";
    public static final String LISTEN_TOGETHER = "listen-together";

    static {
        SPlayerIconData.STROKE.put(KEY_ROUND, new String[] {
                "M15 13a5.5 5.5 0 1 0-4-4l-8 8v4h4v-3h3v-3h2z M16.5 7h.2"});
        SPlayerIconData.STROKE.put(DOOR_EXIT, new String[] {
                "M10 3H5Q3 3 3 5V19Q3 21 5 21H10M10 12H22M17 7l5 5-5 5"});
        SPlayerIconData.STROKE.put(LOCK, new String[] {
                "M6 10H18Q20 10 20 12V19Q20 21 18 21H6Q4 21 4 19V12Q4 10 6 10ZM7 10V7a5 5 0 0 1 10 0v3M12 15v2"});
        SPlayerIconData.STROKE.put(VOTE, new String[] {
                "M6 4H18V14H6ZM9 9l2 2 4-4M3 13v7h18v-7M5 16h14"});
        SPlayerIconData.STROKE.put(MAIL, new String[] {
                "M4 5h16q2 0 2 2v10q0 2-2 2H4q-2 0-2-2V7q0-2 2-2ZM3 7l9 6 9-6"});
        SPlayerIconData.STROKE.put(MAIL_DOT, new String[] {
                "M13 5H4q-2 0-2 2v10q0 2 2 2h16q2 0 2-2v-6M3 7l9 6 4-3M22 5a3 3 0 1 1-6 0 3 3 0 1 1 6 0"});
        SPlayerIconData.STROKE.put(COMPASS, new String[] {
                "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M17 7l-3 7-7 3 3-7z"});
        SPlayerIconData.STROKE.put(CIRCLE_PAUSE, new String[] {
                "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M10 9v6M14 9v6"});
        SPlayerIconData.STROKE.put(CIRCLE_CLOSE, new String[] {
                "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M9 9l6 6M15 9l-6 6"});
        SPlayerIconData.STROKE.put(BAN, new String[] {
                "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M5 5l14 14"});
        SPlayerIconData.STROKE.put(SHIELD, new String[] {
                "M12 2Q8 5 4 5v6q0 7 8 11 8-4 8-11V5q-4 0-8-3ZM9 12l2 2 4-5"});
        SPlayerIconData.STROKE.put(CLOUD_CHECK, new String[] {
                "M8 19H7a5 5 0 0 1-1-10 7 7 0 0 1 14 1q3 1 2 5M11 17l3 3 6-6"});
        SPlayerIconData.STROKE.put(CLOUD_OFF, new String[] {
                "M3 3l18 18M9 5a7 7 0 0 1 11 5q3 1 2 5M6 9a5 5 0 0 0 1 10h9"});
        SPlayerIconData.STROKE.put(LISTEN_TOGETHER, new String[] {
                "M3 14v-2a9 9 0 1 1 18 0v2M3 13h4v8H5q-2 0-2-2ZM21 13h-4v8h2q2 0 2-2ZM10 13v4m4-6v8"});
    }

    private static final double GRID = 24.0;
    private static final double STROKE_WIDTH = 2.0;

    private static final Map<String, Path> STROKE_CACHE = new HashMap<>();
    private static final Map<String, Path> FILL_CACHE = new HashMap<>();

    // Only the player render pass borrows these masks. No GL texture or host snapshot is retained.
    // 每个图标仅按需生成 18、24、30、36、42、48 px 六档，动画跨档后可复用。
    private static final Map<String, Mask[]> MASKS = new HashMap<>();
    private static double playerScale;
    private static boolean masksUnavailable;

    public static void beginPlayer(double pixelsPerUnit) {
        playerScale = pixelsPerUnit;
    }

    public static void endPlayer() {
        playerScale = 0;
    }

    public static void clearPlayerMasks() {
        for (Mask[] sizes : MASKS.values()) {
            for (Mask mask : sizes) if (mask != null) mask.image.close();
        }
        MASKS.clear();
        masksUnavailable = false;
    }

    private record Mask(Image image, Rect source) {
        static Mask create(Path path, double grid, int pixels) {
            int pad = (pixels + 5) / 6;
            int side = pixels + pad * 2;
            try (Surface surface = Surface.makeRaster(ImageInfo.makeA8(side, side));
                 Paint paint = new Paint()) {
                Canvas canvas = surface.getCanvas();
                float scale = (float) (pixels / grid);
                canvas.clear(0).translate(pad, pad).scale(scale, scale);
                canvas.drawPath(path, paint.setAntiAlias(true).setColor(-1).setStroke(true)
                        .setStrokeWidth((float) (STROKE_WIDTH * grid / GRID))
                        .setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND));
                Image image = surface.makeImageSnapshot();
                if (image == null) throw new IllegalStateException("Empty icon snapshot");
                return new Mask(image, Rect.makeXYWH(0, 0, side, side));
            }
        }

        void draw(Canvas canvas, double x, double y, double size, int argb) {
            float side = (float) (size * 4 / 3);
            Rect dst = Rect.makeXYWH((float) x - side * .5f, (float) y - side * .5f, side, side);
            canvas.drawImageRect(image, source, dst, SamplingMode.LINEAR, SkijaGfx.fill(argb), true);
        }
    }

    private SPlayerIcons() {
    }

    /** 这张表里有没有这枚图标。 */
    public static boolean has(String name) {
        return name != null && (SPlayerIconData.STROKE.containsKey(name) || SPlayerIconData.FILL.containsKey(name));
    }

    /** 按 lucide 默认描边、空心画。 */
    public static boolean draw(String name, double centerX, double centerY, double size, int argb) {
        return draw(name, centerX, centerY, size, argb, false);
    }

    /**
     * 同 {@link #draw(String, double, double, double, int, boolean)}，但本表没有这枚图标时
     * 回退到 {@link FoliaLucideIcons}（同一份 lucide 24 网格、同一种描边画法）。
     *
     * <p>{@link #draw} 的语义保持不变——表里没有就返回 false，由调用方决定要不要降级；
     * 只有明确写了「两张表里找一枚」的地方才走这个入口，例如队列表头的定位按钮。</p>
     */
    public static boolean drawWithFallback(String name, double centerX, double centerY, double size,
                                           int argb, boolean solid) {
        if (has(name)) {
            return draw(name, centerX, centerY, size, argb, solid);
        }
        return !solid && FoliaLucideIcons.draw(name, centerX, centerY, size, argb);
    }

    /**
     * 把图标画进以 {@code (centerX, centerY)} 为中心、边长 {@code size} 的方格。
     *
     * @param solid true 时描边路径本身也整块填充（实心心形、实心播放键这类 SPlayer 的「激活」态）
     * @return 真的画了才返回 true；不在 Skija 帧内或名字未知时返回 false，由调用方决定是否降级
     */
    public static boolean draw(String name, double centerX, double centerY, double size, int argb, boolean solid) {
        if (!(size > 0) || !SkijaGfx.active() || (argb >>> 24) == 0) {
            return false;
        }
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) {
            return false;
        }
        double pixels = size * playerScale;
        int bucket = !solid && !masksUnavailable && pixels > 0 && pixels <= 48
                ? Math.max(0, (int) Math.ceil(pixels / 6) - 3) : -1;
        Mask[] sizes = bucket >= 0 ? MASKS.get(name) : null;
        if (sizes != null && sizes[bucket] != null) {
            sizes[bucket].draw(canvas, centerX, centerY, size, argb);
            return true;
        }
        Path stroked = pathOf(name, SPlayerIconData.STROKE, STROKE_CACHE);
        Path filled = pathOf(name, SPlayerIconData.FILL, FILL_CACHE);
        if (stroked == null && filled == null) {
            return false;
        }
        Double customGrid = SPlayerIconData.GRID.get(name);
        double grid = customGrid == null ? GRID : customGrid.doubleValue();
        // Keep multiple paint operations separate for translucent filled / solid icons.
        if (bucket >= 0 && filled == null) {
            if (sizes == null) {
                sizes = new Mask[6];
                MASKS.put(name, sizes);
            }
            try {
                sizes[bucket] = Mask.create(stroked, grid, 18 + 6 * bucket);
            } catch (RuntimeException failure) {
                masksUnavailable = true;
                System.err.println("[MuoniumPlayer] Icon masks unavailable: " + failure);
            }
            if (sizes[bucket] != null) {
                sizes[bucket].draw(canvas, centerX, centerY, size, argb);
                return true;
            }
        }
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(centerX - size * .5, centerY - size * .5);
            SkijaGfx.scale(size / grid, size / grid);
            if (filled != null) {
                canvas.drawPath(filled, SkijaGfx.fill(argb));
            }
            if (stroked != null) {
                if (solid) {
                    canvas.drawPath(stroked, SkijaGfx.fill(argb));
                }
                Paint paint = SkijaGfx.stroke(argb, STROKE_WIDTH * grid / GRID);
                paint.setStrokeCap(PaintStrokeCap.ROUND);
                paint.setStrokeJoin(PaintStrokeJoin.ROUND);
                canvas.drawPath(stroked, paint);
            }
        } finally {
            SkijaGfx.popMatrix();
        }
        return true;
    }

    /** 全部图标名，给单测用。 */
    public static Set<String> namesForTest() {
        Set<String> names = new HashSet<>(SPlayerIconData.STROKE.keySet());
        names.addAll(SPlayerIconData.FILL.keySet());
        return names;
    }

    /** 网格边长，给单测用。 */
    public static double gridForTest(String name) {
        Double grid = SPlayerIconData.GRID.get(name);
        return grid == null ? GRID : grid.doubleValue();
    }

    /**
     * 描边（或纯填充图标的填充）路径，给单测用。<b>不要关闭返回值</b>：那是缓存里的同一份。
     */
    public static Path pathForTest(String name) {
        Path stroked = pathOf(name, SPlayerIconData.STROKE, STROKE_CACHE);
        return stroked != null ? stroked : pathOf(name, SPlayerIconData.FILL, FILL_CACHE);
    }

    private static Path pathOf(String name, Map<String, String[]> table, Map<String, Path> cache) {
        if (name == null || !table.containsKey(name)) {
            return null;
        }
        synchronized (cache) {
            Path cached = cache.get(name);
            if (cached != null || cache.containsKey(name)) {
                return cached;
            }
            cached = build(table.get(name));
            cache.put(name, cached); // null 也记住，避免每帧重试损坏的路径。
            return cached;
        }
    }

    private static Path build(String[] parts) {
        PathBuilder builder = new PathBuilder();
        try {
            for (String d : parts) {
                Path raw = Path.makeFromSVGString(d);
                if (raw == null) {
                    return null;
                }
                try {
                    builder.addPath(raw);
                } finally {
                    raw.close();
                }
            }
            return builder.snapshot();
        } finally {
            builder.close();
        }
    }
}
