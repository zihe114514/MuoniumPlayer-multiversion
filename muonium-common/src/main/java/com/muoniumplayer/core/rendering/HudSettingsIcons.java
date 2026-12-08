package com.muoniumplayer.core.rendering;

/**
 * HUD 设置界面图标的码位（合并图标字体 {@code muonium/fonts/muonium-icons.ttf}，E080 段）。
 *
 * <p>字形来自 Material Design Icons 的 round 一档（Apache-2.0）。历史上这份字体单独成文件、
 * 码位在 U+E200~E21F + U+E2FF；2026-12-08 十份 PUA 图标字体合并为 {@code muonium-icons.ttf}，
 * 本类码位按「源字体分块、块内按旧码位升序」重映射（fontello E000、music-brand E010、
 * youtube E020、qq-music E030、player-queue E040、player-action E050、island-status E060、
 * island-volume E070、hud-settings E080、party E0C0）。</p>
 *
 * <p><b>{@link #LOCATOR} 是一枚满格实心方块，不用来显示。</b>图标在 24 网格里的原始位置被
 * 完整保留（这样 chevron 这类细长字形不会被撑成和实心块一样高），代价是不能按各自的墨迹盒居中。
 * 渲染时改为量 {@code LOCATOR} 的墨迹盒 —— 它就等于 em 方格相对 {@code drawString} 原点的
 * 位置与尺寸 —— 再让这个方格居中，于是所有图标都落在与 Material 设计一致的对齐网格上。</p>
 */
public final class HudSettingsIcons {

    /** 放大镜：搜索框。 */
    public static final String SEARCH = "\ue080";

    /** 叉：关闭取色器、清空搜索。 */
    public static final String CLOSE = "\ue081";

    /** 上折角：把面板收起。 */
    public static final String COLLAPSE = "\ue082";

    /** 下折角：把面板展开。 */
    public static final String EXPAND = "\ue083";

    /** 右折角：选项行「点一下进下一个」。 */
    public static final String CHEVRON_RIGHT = "\ue084";

    /** 左折角。 */
    public static final String CHEVRON_LEFT = "\ue085";

    /** 环形箭头：恢复默认。 */
    public static final String RESTORE = "\ue086";

    /** 面板格：切到现代界面。 */
    public static final String MODERN_UI = "\ue087";

    /** 侧栏格：切到经典界面。 */
    public static final String CLASSIC_UI = "\ue088";

    /** 六点栅格：可拖动的把手。 */
    public static final String DRAG_HANDLE = "\ue089";

    /** 对勾。 */
    public static final String CHECK = "\ue08a";

    /** 警告三角：恢复默认的确认弹窗。 */
    public static final String WARNING = "\ue08b";

    /** 麦克风：当前歌词分类。 */
    public static final String MIC = "\ue08c";

    /** 字幕条：普通歌词分类。 */
    public static final String SUBTITLES = "\ue08d";

    /** 响铃：灵动岛分类。 */
    public static final String ISLAND = "\ue08e";

    /** 唱片：封面分类。 */
    public static final String ALBUM = "\ue08f";

    /** 调色盘：主题分类。 */
    public static final String PALETTE = "\ue090";

    /** 四向箭头：HUD 位置分类。 */
    public static final String MOVE = "\ue091";

    /** 推子：基础/排版分组。 */
    public static final String TUNE = "\ue092";

    /** 滴管：颜色条目。 */
    public static final String COLORIZE = "\ue093";

    /** 全屏角标：全屏歌词分组。 */
    public static final String FULLSCREEN = "\ue094";

    /** CC 标记：桌面歌词分组。 */
    public static final String CAPTION = "\ue095";

    /** 速度表：时序与动画分组。 */
    public static final String SPEED = "\ue096";

    /** 直尺：摆放分组。 */
    public static final String RULER = "\ue097";

    /** 信息圆：说明。 */
    public static final String INFO = "\ue098";

    /** 眼睛：显示分组。 */
    public static final String VISIBILITY = "\ue099";

    /** 星火：特效相关分组。 */
    public static final String SPARKLE = "\ue09a";

    /** 计时器：常驻显示分组。 */
    public static final String TIMER = "\ue09b";

    /** 音符。 */
    public static final String NOTE = "\ue09c";

    /** 刷新。 */
    public static final String REFRESH = "\ue09d";

    /** 左箭头：返回。 */
    public static final String BACK = "\ue09e";

    /** 三横线：标题栏的拖动区标记。 */
    public static final String GRIP = "\ue09f";

    public static final String STORAGE = "\ue0a0";

    public static final String SWEEP = "\ue0a1";

    /**
     * 满格实心方块，<b>只用于量测，不要画出来</b>。
     *
     * <p>量它的墨迹盒即得 em 方格相对 {@code drawString} 原点的位置，据此把图标按网格居中。</p>
     */
    public static final String LOCATOR = "\ue0a2";

    private HudSettingsIcons() {
    }
}
