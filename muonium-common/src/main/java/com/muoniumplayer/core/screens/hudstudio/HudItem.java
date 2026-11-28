package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;

/**
 * HUD 工作室里的一块可编辑组件：它在屏幕上的矩形、能做哪些操作、操作怎样写回 {@link HudConfig}。
 *
 * <p>只做数值，不画。位置单位是<b>布局轴</b>像素（{@code RenderSystem.getLayoutWidth/Height}），
 * 与 HUD 真实渲染同轴；只有读写 {@link HudConfig} 时才做归一化换算。</p>
 *
 * <p>每块能做的事由它自己的持久化字段决定，不凭交互习惯硬造：没有横向位置字段的只能纵向拖，
 * 没有位置字段的只能开关。</p>
 */
public enum HudItem {
    /** 歌曲信息卡：任意位置，整体缩放，宽高锁定比例。 */
    INFO("歌曲信息"),
    /** 桌面歌词：任意位置，宽高可分别调，另有整体缩放。 */
    LYRICS("桌面歌词"),
    /** 灵动岛：恒定居中，只能上下移动，可整体缩放。 */
    ISLAND("灵动岛"),
    /** 频谱：贴底通栏，没有位置字段；滚轮调高度。 */
    SPECTRUM("频谱"),
    /** 3D 世界歌词：不在屏幕平面上。 */
    WORLD_LYRICS("3D 歌词");

    public final String title;

    HudItem(String title) {
        this.title = title;
    }

    /** 屏幕上的一块矩形（布局轴像素）。 */
    public static final class Rect {
        public final double x, y, width, height;

        public Rect(double x, double y, double width, double height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        public boolean contains(double px, double py) {
            return px >= x && py >= y && px < x + width && py < y + height;
        }

        public double right() {
            return x + width;
        }

        public double bottom() {
            return y + height;
        }
    }

    /** 能否拖动改变位置。频谱与世界歌词没有屏幕位置。 */
    public boolean draggable() {
        return this == INFO || this == LYRICS || this == ISLAND;
    }

    /** 能否拖把手分别改宽或高。只有桌面歌词有独立的宽高字段。 */
    public boolean resizable() {
        return this == LYRICS;
    }

    /** 滚轮能否改变整体大小。 */
    public boolean scalable() {
        return this != SPECTRUM;
    }

    /** 滚轮调的是高度而不是整体大小。 */
    public boolean wheelAdjustsHeight() {
        return this == SPECTRUM;
    }

    /** 有屏幕矩形、参与命中与拖动。世界歌词没有。 */
    public boolean onScreen() {
        return this != WORLD_LYRICS;
    }

    /**
     * 当前是否显示。
     *
     * <p>信息卡与桌面歌词的<b>真实来源是模块的 enabled</b>（{@code WidgetWrapper} 的 renderPredicate
     * 读 {@code module.isEnabled()}，不读 HudConfig）；{@code HudConfig.musicInfoEnabled} 是启动时
     * 灌进去、之后两头同步写的镜像。所以这里读模块状态，取不到（测试环境 / 模块系统没加载）
     * 才退回 HudConfig。</p>
     */
    public boolean visible() {
        return switch (this) {
            case INFO -> moduleEnabled(Module.INFO, HudConfig.musicInfoEnabled);
            case LYRICS -> moduleEnabled(Module.LYRICS, HudConfig.musicLyricsEnabled);
            case ISLAND -> HudConfig.dynamicIslandEnabled;
            case SPECTRUM -> HudConfig.spectrumEnabled && HudConfig.spectrumInHud;
            case WORLD_LYRICS -> HudConfig.worldLyricsEnabled;
        };
    }

    private enum Module { INFO, LYRICS }

    private static boolean moduleEnabled(Module module, boolean fallback) {
        try {
            MuoniumPlayerExtension ext = MuoniumPlayerExtension.getInstance();
            if (ext == null) return fallback;
            return module == Module.INFO ? ext.musicInfo.isEnabled() : ext.musicLyrics.isEnabled();
        } catch (RuntimeException | LinkageError ignored) {
            return fallback;
        }
    }

    /**
     * 写显隐。只改内存，不落盘 —— 调用方在合适的时候统一 {@code HudConfig.save()}。
     *
     * <p>信息卡与桌面歌词要<b>两头都写</b>：只写 HudConfig 的话模块还 enabled 着，真实 HUD 照画，
     * 眼睛开关就成了摆设。口径与 {@code HudSettingsModel.setInfoEnabled/setLyricsEnabled} 一致。</p>
     *
     * <p>频谱打开时顺带把「在游戏界面显示」也打开：否则总开关是开的、界面上却看不到。
     * 关的时候只关总开关，不动那一档，下次打开还原样。</p>
     */
    public void setVisible(boolean visible) {
        switch (this) {
            case INFO -> {
                setModuleEnabled(Module.INFO, visible);
                HudConfig.musicInfoEnabled = visible;
            }
            case LYRICS -> {
                setModuleEnabled(Module.LYRICS, visible);
                HudConfig.musicLyricsEnabled = visible;
            }
            case ISLAND -> HudConfig.dynamicIslandEnabled = visible;
            case SPECTRUM -> {
                HudConfig.spectrumEnabled = visible;
                if (visible) HudConfig.spectrumInHud = true;
            }
            case WORLD_LYRICS -> HudConfig.worldLyricsEnabled = visible;
        }
    }

    private static void setModuleEnabled(Module module, boolean enabled) {
        try {
            MuoniumPlayerExtension ext = MuoniumPlayerExtension.getInstance();
            if (ext == null) return;
            if (module == Module.INFO) ext.musicInfo.setEnabled(enabled);
            else ext.musicLyrics.setEnabled(enabled);
        } catch (RuntimeException | LinkageError ignored) {
            // 模块系统没加载（单测）：HudConfig 已经写好。
        }
    }

    // ──────────────────────────── 尺寸 ────────────────────────────

    /** 信息卡与歌词卡在 scale = 1 时的基准尺寸，与两个 widget 的渲染口径一致。 */
    public static final double INFO_BASE_WIDTH = 230, INFO_BASE_HEIGHT = 56;

    /** 信息卡与歌词卡的缩放区间。 */
    private static final float CARD_SCALE_MIN = HudConfig.SCALE_MIN, CARD_SCALE_MAX = HudConfig.SCALE_MAX;

    /** 歌词宽高的钳制区间，来自滑条声明，与设置页同一条。 */
    private static final float LYRIC_WIDTH_MIN = HudSetting.OSD_WIDTH.getMin(),
            LYRIC_WIDTH_MAX = HudSetting.OSD_WIDTH.getMax(),
            LYRIC_HEIGHT_MIN = HudSetting.OSD_HEIGHT.getMin(),
            LYRIC_HEIGHT_MAX = HudSetting.OSD_HEIGHT.getMax();

    public float scaleMin() {
        return switch (this) {
            case ISLAND -> HudSetting.DYNAMIC_ISLAND_SCALE.getMin();
            case SPECTRUM -> HudSetting.SPECTRUM_HEIGHT.getMin();
            case WORLD_LYRICS -> HudSetting.WORLD_LYRICS_SCALE.getMin();
            default -> CARD_SCALE_MIN;
        };
    }

    public float scaleMax() {
        return switch (this) {
            case ISLAND -> HudSetting.DYNAMIC_ISLAND_SCALE.getMax();
            case SPECTRUM -> HudSetting.SPECTRUM_HEIGHT.getMax();
            case WORLD_LYRICS -> HudSetting.WORLD_LYRICS_SCALE.getMax();
            default -> CARD_SCALE_MAX;
        };
    }

    /** 当前整体缩放。频谱是高度档，世界歌词是自己的 scale。 */
    public float scale() {
        return switch (this) {
            case INFO -> HudConfig.infoScale;
            case LYRICS -> HudConfig.lyricScale;
            case ISLAND -> HudConfig.dynamicIslandScale;
            case SPECTRUM -> HudConfig.spectrumHeight;
            case WORLD_LYRICS -> HudConfig.worldLyricsScale;
        };
    }

    /** 写整体缩放，夹到本组件的区间。 */
    public void setScale(float scale) {
        float value = clamp(scale, scaleMin(), scaleMax());
        switch (this) {
            case INFO -> HudConfig.infoScale = value;
            case LYRICS -> HudConfig.lyricScale = value;
            case ISLAND -> HudConfig.dynamicIslandScale = value;
            case SPECTRUM -> HudConfig.spectrumHeight = value;
            case WORLD_LYRICS -> HudConfig.worldLyricsScale = value;
        }
    }

    /** 歌词卡的宽/高（未缩放单位）。其它组件没有，返回 0。 */
    public float sizeWidth() {
        return this == LYRICS ? HudConfig.lyricWidth : 0f;
    }

    public float sizeHeight() {
        return this == LYRICS ? HudConfig.lyricHeight : 0f;
    }

    /** 写歌词卡的宽/高（未缩放单位），钳制走 OSD_WIDTH/OSD_HEIGHT 的滑条声明。 */
    public void setSize(float width, float height) {
        if (this != LYRICS) return;
        HudConfig.lyricWidth = clamp(width, LYRIC_WIDTH_MIN, LYRIC_WIDTH_MAX);
        HudConfig.lyricHeight = clamp(height, LYRIC_HEIGHT_MIN, LYRIC_HEIGHT_MAX);
    }

    // ──────────────────────────── 位置 ────────────────────────────

    /** 归一化的横向/纵向位置（0..1，相对于「屏幕减去自身尺寸」的余量）。 */
    public float posX() {
        return switch (this) {
            case INFO -> HudConfig.infoX;
            case LYRICS -> HudConfig.lyricX;
            case ISLAND -> .5f;
            default -> 0f;
        };
    }

    public float posY() {
        return switch (this) {
            case INFO -> HudConfig.infoY;
            case LYRICS -> HudConfig.lyricY;
            default -> 0f;
        };
    }

    /** 灵动岛的挂高（像素，即 {@code dynamicIslandY}）。 */
    public float islandOffset() {
        return HudConfig.dynamicIslandY;
    }

    /** 灵动岛挂高的区间，与渲染器 {@code clamp(dynamicIslandY, -20, 400)} 同值。 */
    public static final float ISLAND_Y_MIN = -20f, ISLAND_Y_MAX = 400f;

    /** 灵动岛在 scale = 1 时的占位尺寸：渲染器按样式推算真实尺寸，这里只在没有量到时兜底。 */
    public static final double ISLAND_BASE_WIDTH = 150, ISLAND_BASE_HEIGHT = 36;

    /**
     * 没拿到渲染器量出的矩形时，灵动岛用的顶距基准。
     * 取 {@code DownloadDynamicIsland.TOP_MARGIN}（private，= 6；Bounce 样式是 7），无法引用只能写明来源。
     * 拖动逻辑不依赖这个数（见 {@code StudioDrag}：按增量直接写挂高）。
     */
    public static final double ISLAND_TOP_MARGIN = 6;

    /**
     * 3D 歌词在编辑器里的「控制卡」矩形：它不是 HUD 的屏幕位置，而是给世界歌词的两个参数
     * （距离 / 缩放）留下的一块可拖可滚的把手。放在左侧偏中，不压住其它组件通常所在的位置。
     */
    public Rect controlCardBounds(double screenW, double screenH) {
        // 只占屏幕左侧一小条：默认的桌面歌词宽 450、居中铺得很开，卡片再宽就会压到它上面。
        double w = Math.min(150, Math.max(96, screenW * .18)), h = 86;
        double x = Math.max(6, screenW * .035);
        double y = Math.max(6, (screenH - h) * .42);
        return new Rect(x, y, Math.min(w, Math.max(1, screenW - x - 6)), h);
    }

    /**
     * 此刻在屏幕上的矩形。
     *
     * @param screenW  屏幕宽（布局轴）
     * @param screenH  屏幕高（布局轴）
     * @param measured 灵动岛渲染器量出的 {@code [x, y, w, h]}（已含缩放与挂高），仅 ISLAND 用，可为 null
     * @return 世界歌词返回 null
     */
    public Rect bounds(double screenW, double screenH, double[] measured) {
        return switch (this) {
            case INFO -> cardBounds(screenW, screenH, HudConfig.infoX, HudConfig.infoY,
                    INFO_BASE_WIDTH * HudConfig.infoScale, INFO_BASE_HEIGHT * HudConfig.infoScale);
            case LYRICS -> cardBounds(screenW, screenH, HudConfig.lyricX, HudConfig.lyricY,
                    HudConfig.lyricWidth * HudConfig.lyricScale, HudConfig.lyricHeight * HudConfig.lyricScale);
            case ISLAND -> islandBounds(screenW, measured);
            case SPECTRUM -> spectrumBounds(screenW, screenH);
            case WORLD_LYRICS -> null;
        };
    }

    private static Rect cardBounds(double screenW, double screenH, float nx, float ny, double w, double h) {
        return new Rect(nx * (screenW - w), ny * (screenH - h), w, h);
    }

    private Rect islandBounds(double screenW, double[] measured) {
        double w, h, top;
        if (measured != null) {
            w = measured[2];
            h = measured[3];
            top = measured[1];
        } else {
            w = ISLAND_BASE_WIDTH * HudConfig.dynamicIslandScale;
            h = ISLAND_BASE_HEIGHT * HudConfig.dynamicIslandScale;
            top = ISLAND_TOP_MARGIN + clamp(HudConfig.dynamicIslandY, ISLAND_Y_MIN, ISLAND_Y_MAX);
        }
        return new Rect(screenW * .5 - w * .5, top, w, h);
    }

    private static Rect spectrumBounds(double screenW, double screenH) {
        // 频谱贴底通栏。真实高度随音频起伏，没有稳定几何；这里给一条可点中的带子。
        double h = clamp(screenH * .08, 18, 90);
        return new Rect(0, screenH - h, screenW, h);
    }

    /**
     * 按像素左/上沿写位置（已夹到屏幕内）。
     *
     * <p>信息卡与歌词卡换算成归一化坐标；灵动岛只吃纵向，直接写挂高；频谱与世界歌词无效果。</p>
     *
     * @param width  此刻的像素宽/高（换算余量用）
     */
    public void place(double left, double top, double width, double height,
                      double screenW, double screenH) {
        if (this == ISLAND) {
            HudConfig.dynamicIslandY = clamp((float) top, ISLAND_Y_MIN, ISLAND_Y_MAX);
            return;
        }
        if (this != INFO && this != LYRICS) return;
        double maxX = Math.max(0, screenW - width), maxY = Math.max(0, screenH - height);
        float nx = maxX > 0 ? (float) (clamp(left, 0, maxX) / maxX) : 0f;
        float ny = maxY > 0 ? (float) (clamp(top, 0, maxY) / maxY) : 0f;
        if (this == INFO) {
            HudConfig.infoX = nx;
            HudConfig.infoY = ny;
        } else {
            HudConfig.lyricX = nx;
            HudConfig.lyricY = ny;
        }
    }

    private static double clamp(double v, double min, double max) {
        return v < min ? min : Math.min(v, max);
    }

    private static float clamp(float v, float min, float max) {
        return v < min ? min : Math.min(v, max);
    }
}
