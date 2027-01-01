# -*- coding: utf-8 -*-
"""生成 Folia 设置界面用的矢量图标表 FoliaLucideIcons.java。

图标几何取自 lucide，与 本项目 渲染的是同一批字形 —— Folia 界面的图标必须用它
原生的那套，才谈得上 1:1，而拿 lucide 上游的数据也就不必把它的组件源码搬进本工程。

**版本必须锁死**：本项目的 package-lock 锁的是 lucide-react 1.31.0，而 lucide 在小版本
之间会微调字形（描边端点、圆角半径），不锁版本的话「重跑脚本」就是一次无人察觉的视觉改动，
界面上也和 folia 对不上了。升级时同步改 SOURCE 里的版本号，并且把四个工程的产物一起重生成。

用法：
    pip install requests
    python tools/make_lucide_icons.py

产物会写进四个版本工程的
  muonium-common/src/main/java/com/muoniumplayer/core/rendering/FoliaLucideIcons.java
四份字节完全相同。需要能访问 unpkg.com。
"""

import hashlib
import os
import re
import sys

try:
    import requests
except ImportError:      # --icons-dir 这条离线路不需要它，别为了读两个本地文件装一整包
    requests = None

LUCIDE_VERSION = "1.31.0"   # 本项目的 package-lock 锁的就是这一版
SOURCE = "https://unpkg.com/lucide-static@" + LUCIDE_VERSION + "/icons/%s.svg"

# (Java 常量名, lucide 图标名, 用在界面上哪里)
# 常量名沿用 HudSettingsIcons 的语义名，好让四套界面在同一分组上指的是同一件事。
ICONS = [
    # ── 分类 / 分组图标（HudSettingsModel 的 icon 字段） ──
    ("TUNE",            "settings-2",        "「基础」「调整」分组：推子/参数调整"),
    ("SPEED",           "gauge",             "「时序与动画」「过渡模式」：速率"),
    ("SPARKLE",         "sparkles",          "「特效」相关分组"),
    ("SWEEP",           "eraser",            "「音频缓存」：清理"),
    ("STORAGE",         "database",          "「存储」「分析模型」"),
    ("RULER",           "ruler",             "「摆放」「大小与换行」「窗口缩放」"),
    ("PALETTE",         "palette",           "「主题」分类"),
    ("CAPTION",         "captions",          "「桌面面板」「逐字效果」「信息标签」"),
    ("SUBTITLES",       "subtitles",         "「普通歌词」分类"),
    ("ISLAND",          "bell",              "「灵动岛」分类"),
    ("ALBUM",           "disc",              "「封面」「动态封面」"),
    ("NOTE",            "music-2",           "「播放器界面」分类"),
    ("VISIBILITY",      "eye",               "「显示」分组"),
    ("TIMER",           "timer",             "「常驻显示」分组"),
    ("MIC",             "mic",               "「当前歌词」分类"),
    ("MOVE",            "move",              "「HUD 位置」分类"),
    ("MODERN_UI",       "panels-top-left",   "切到现代界面"),
    ("CLASSIC_UI",      "list",              "切到经典界面"),
    ("FOLIA_UI",        "sparkle",           "切到 Folia 界面"),
    ("FULLSCREEN",      "maximize",          "「全屏歌词」分组"),
    # ── 控件图标 ──
    ("CLOSE",           "x",                 "关闭弹窗、清空输入"),
    ("CHECK",           "check",             "下拉菜单选中态、色卡已选"),
    ("CHEVRON_DOWN",    "chevron-down",      "下拉展开（200ms rotate-180）"),
    ("CHEVRON_UP",      "chevron-up",        "面板收起"),
    ("CHEVRON_LEFT",    "chevron-left",      "二级面板返回"),
    ("CHEVRON_RIGHT",   "chevron-right",     "选项行「点一下进下一个」、进入子面板大条尾部"),
    ("RESTORE",         "rotate-ccw",        "恢复默认"),
    ("REFRESH",         "refresh-cw",        "重新检测"),
    ("SEARCH",          "search",            "搜索框"),
    ("FOLDER",          "folder-open",       "「更改位置」这类挑目录的按钮"),
    ("CLOUD_DOWNLOAD",  "cloud-download",   "网易云发现页「音乐云盘」入口"),
    ("TRASH",           "trash-2",           "「删除所有模型」这类破坏性按钮"),
    ("COLORIZE",        "pipette",           "颜色条目、取色器"),
    ("SUN",             "sun",               "日间模式切换"),
    ("MOON",            "moon",              "夜间模式切换"),
    ("INFO",            "info",              "说明"),
    ("WARNING",         "triangle-alert",    "恢复默认的确认弹窗"),
    ("KEYBOARD",        "keyboard",          "快捷键相关"),
    ("DRAG_HANDLE",     "grip",              "可拖动的把手"),
    ("GRIP",            "menu",              "标题栏的拖动区标记"),
    # ── 歌词搜索弹窗（照 OnlineLyricMatchModal / LyricPreviewPanel 用到的那几枚）──
    ("MUSIC",           "music",             "候选列表空态、封面缺图时的占位音符"),
    ("LOADER",          "loader-2",          "「搜索中」「匹配中」的旋转指示（ animate-spin ）"),
    ("LANGUAGES",       "languages",         "歌词预览的「含翻译」「含罗马音」标签"),
    # ── 播放器侧边栏底部快捷操作条（NavigateBar 的 SidebarActionButton）──
    # 同一条按钮上还复用着已有的 PALETTE（主题）与 REFRESH（刷新），这里只缺字体和缩放两枚。
    ("TYPOGRAPHY",      "a-large-small",     "侧边栏「字体选择」按钮"),
    ("SCALING",         "scaling",           "侧边栏「调整大小」按钮"),
    # 公告按钮过去一直走手绘兜底的实心文档，五颗里唯独它不是 lucide 线性字形，
    # 墨量密度与邻居对不上——这里补上同一族的那一枚。
    ("MEGAPHONE",       "megaphone",         "侧边栏「公告中心」按钮"),
    # 歌单详情页的「定位到正在播放」按钮：把列表滚到当前播放的那一行。
    ("LOCATE",          "locate-fixed",      "歌单页「定位当前播放」按钮"),
    # ── 音质档位（播放条 ControlsBar 的音质菜单，一档一枚）──
    # 前四档是一条递增的信号阶梯，说的就是「码率一档比一档高」；后四档不再是码率而是另一种东西
    # ——Hi-Res 是采样规格、环绕/沉浸是渲染出来的声场、母带是来源级别——所以各自用自己那一枚，
    # 硬塞进阶梯反而会说谎。仓库里唯一已有的「等级」视觉语言是 IslandVolumeIcons 那四根等高竖条，
    # 它读起来是「大小」而不是「档位」，所以这里用 signal 那一组阶梯。
    ("SIGNAL_LOW",      "signal-low",        "音质·标准"),
    ("SIGNAL_MEDIUM",   "signal-medium",     "音质·高品质"),
    ("SIGNAL_HIGH",     "signal-high",       "音质·极高"),
    ("SIGNAL",          "signal",            "音质·无损"),
    ("AUDIO_LINES",     "audio-lines",       "音质·Hi-Res"),
    ("WAVES",           "waves",             "音质·高清环绕"),
    ("ORBIT",           "orbit",             "音质·沉浸音质"),
    ("CROWN",           "crown",             "音质·母带"),
    # ── 首启设置向导（侧栏六个条目 + 各页的行图标）──
    # 侧栏过去只有一个小圆点 + 一行字，扫一眼读不出「这一步是干什么的」；而向导正文里
    # 「个性化」那页的主题卡整块是透明的（拿主题色当 ARGB 用），等于三张空卡。
    # 这批与播放器侧栏、Folia 设置弹窗同源同网格，向导不必再自带一套图标语言。
    # 欢迎页复用已有的 SPARKLE，账号页的字体/动画行复用 TYPOGRAPHY 与 SPEED。
    ("USER",            "circle-user",       "向导「连接账号」条目、完成页账号摘要"),
    ("SOURCES",         "radio",             "向导「选择音源」条目、完成页音源摘要"),
    ("AUTOMIX",         "brain-circuit",     "向导「Automix 模型」条目"),
    ("DONE",            "check-check",       "向导「设置完成」条目"),
    ("SHIELD",          "shield-check",      "账号页那条登录/未登录状态"),
    ("BEAT",            "activity",          "Automix·Beat This!（节拍与乐段）"),
    ("SEPARATION",      "wand-sparkles",     "Automix·HTDemucs（人声与伴奏）"),
    ("RUNTIME",         "cpu",               "Automix·必要运行组件（本机推理）"),
]

# 共享层落地后（2026-10-01）只有一份：各版本工程共用 muonium-common 里这一支，
# 再往各树写就会在树里留下没人编译的副本。
TARGETS = [
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "muonium-common", "src", "main", "java", "com", "muoniumplayer", "core", "rendering", "FoliaLucideIcons.java"),
]

NUM = r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?"


def fmt(value):
    """把坐标写成最短的精确形式：lucide 的数据本来就是十进制短数，别引入浮点噪声。"""
    text = ("%.6f" % float(value)).rstrip("0").rstrip(".")
    return text if text not in ("", "-0") else "0"


def path_from_circle(attrs):
    cx, cy, r = (float(attrs[k]) for k in ("cx", "cy", "r"))
    if r <= 0:
        return None
    d = fmt(cx - r), fmt(cy)
    return ("M%s %s a%s %s 0 1 0 %s 0 a%s %s 0 1 0 %s 0"
            % (d[0], d[1], fmt(r), fmt(r), fmt(2 * r), fmt(r), fmt(r), fmt(-2 * r)))


def path_from_line(attrs):
    return "M%s %s L%s %s" % tuple(fmt(attrs[k]) for k in ("x1", "y1", "x2", "y2"))


def path_from_poly_points(points, close):
    nums = [float(n) for n in re.findall(NUM, points)]
    if len(nums) < 4 or len(nums) % 2:
        raise RuntimeError("points 数量不对：%r" % points)
    parts = ["M%s %s" % (fmt(nums[0]), fmt(nums[1]))]
    for i in range(2, len(nums), 2):
        parts.append("L%s %s" % (fmt(nums[i]), fmt(nums[i + 1])))
    return "".join(parts) + ("Z" if close else "")


def path_from_rect(attrs):
    x, y = float(attrs.get("x", 0)), float(attrs.get("y", 0))
    w, h = float(attrs["width"]), float(attrs["height"])
    rx = min(float(attrs.get("rx", 0)), w / 2, h / 2)
    if rx <= 0:
        return ("M%s %s H%s V%s H%s Z"
                % (fmt(x), fmt(y), fmt(x + w), fmt(y + h), fmt(x)))
    r = fmt(rx)
    return ("M%s %s H%s A%s %s 0 0 1 %s %s V%s A%s %s 0 0 1 %s %s H%s "
            "A%s %s 0 0 1 %s %s V%s A%s %s 0 0 1 %s %s Z") % (
        fmt(x + rx), fmt(y), fmt(x + w - rx), r, r, fmt(x + w), fmt(y + rx),
        fmt(y + h - rx), r, r, fmt(x + w - rx), fmt(y + h),
        fmt(x + rx), r, r, fmt(x), fmt(y + h - rx),
        fmt(y + rx), r, r, fmt(x + rx), fmt(y))


def parse(svg, name):
    """每个图元转成一条 path 数据，并判定它是「只描边」「既填充又描边」还是「只填充」。

    lucide 的根 `<svg>` 上有 `fill="none" stroke="currentColor" stroke-width="2"`，图元默认
    继承；个别图元（palette 的色孔、captions 的 CC 底）自己写了 `fill="currentColor"`，这时
    它**仍然要被描边** —— 半径 0.5 的点靠那 2 个单位的描边才长到设计尺寸，只填充会明显偏小。
    意外的属性一律报错而不是静默按默认画，静默的差异是最难查的那种对不上。
    """
    box = re.search(r'viewBox="([^"]+)"', svg)
    if not box or box.group(1).split() != ["0", "0", "24", "24"]:
        raise RuntimeError("%s: 不是 24x24 网格（%s）" % (name, box and box.group(1)))

    elements = []
    for tag, body in re.findall(r'<(path|circle|line|polyline|polygon|rect)\b([^>]*?)/?>', svg):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', body))
        if tag == "path":
            d = attrs.get("d")
        elif tag == "circle":
            d = path_from_circle(attrs)
        elif tag == "line":
            d = path_from_line(attrs)
        elif tag == "polyline":
            d = path_from_poly_points(attrs.get("points", ""), False)
        elif tag == "polygon":
            d = path_from_poly_points(attrs.get("points", ""), True)
        else:
            d = path_from_rect(attrs)
        if not d:
            continue
        fill = attrs.get("fill", "none") == "currentColor"
        if attrs.get("fill", "none") not in ("none", "currentColor"):
            raise RuntimeError("%s: 图元填充色非预期（%s）" % (name, attrs.get("fill")))
        stroke = attrs.get("stroke", "currentColor") != "none"
        if not stroke:
            pass
        width = attrs.get("stroke-width")
        if width not in (None, "2", "0"):
            raise RuntimeError("%s: 图元描边宽度非预期（%s）" % (name, width))
        if width == "0":
            stroke = False
        for key in ("opacity", "transform"):
            if key in attrs:
                raise RuntimeError("%s: 图元带 %s，需要单独处理" % (name, key))
        if fill and attrs.get("class"):
            raise RuntimeError("%s: 图元带 class，先确认它不影响渲染" % name)
        elements.append((d, fill, stroke))

    if not elements:
        raise RuntimeError("%s: 没解析出任何图元" % name)
    for d, _fill, _stroke in elements:
        commands = set(re.findall(r"[AaCcHhLlMmQqSsTtVvZz]", d))
        unsupported = commands - set("MmLlHhVvCcSsQqTtAaZz")
        if unsupported:
            raise RuntimeError("%s: 出现未验证过的路径命令 %s" % (name, unsupported))
    return elements


def java_literal(text):
    """长路径折成相邻的字符串字面量：拼接结果与原串逐字符相同。"""
    joined = '"%s"' % text
    if len(joined) <= 110:
        return joined
    lines = []
    for i in range(0, len(text), 92):
        lines.append(' ' * 12 + '"%s"' % text[i:i + 92])
    return ("\n" + " " * 12 + "+ ").join(lines)


DATA = {}

IMPORTS = """import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.types.Rect;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
"""

HEADER = """/**
 * Folia 设置界面用的 <b>lucide 矢量图标</b>。
 *
 * <p>本文件由 {@code tools/make_lucide_icons.py} 从 lucide %s 生成，不要手改：重跑脚本会
 * 整文件覆盖。本项目的设置弹窗渲染的就是这批字形（它锁的是同版本的 lucide-react），
 * 所以这里的图标与它是同一套几何，而不是「看着像」。</p>
 *
 * <p>lucide 的设计网格是 24x24，默认描边 2、圆头圆角、只描边不填充。绘制时按目标边长等比
 * 缩放，描边宽度也跟着缩放（{@code 2 * size / 24}）—— 这正是网页上 CSS 的行为，写死成
 * 2px 会让大图标明显偏细。</p>
 *
 * <p>图标数据来自 lucide（ISC 许可，Copyright (c) Lucide Icons and Contributors），
 * 按 ISC 的要求在此保留版权声明。</p>
 */
public final class FoliaLucideIcons {

    /** lucide 的设计网格边长。 */
    public static final double GRID = 24.0;

    /** lucide 的默认描边宽度，落在 {@link #GRID} 网格里。 */
    public static final double STROKE_WIDTH = 2.0;

"""

BODY = r"""
    /** 图标名 → 需要描边的图元路径。 */
    private static final Map<String, String[]> TABLE = new HashMap<>();
    /** 图标名 → 需要填充的图元路径；只有带填充图元的图标（如 palette）才在这里。 */
    private static final Map<String, String[]> FILL = new HashMap<>();
    /** 解析失败过的名字：每帧重试一次解析既不划算也不会成功。 */
    private static final Set<String> FAILED = new HashSet<>();
    private static final Map<String, Path> CACHE = new HashMap<>();
    private static final Map<String, Path> FILL_CACHE = new HashMap<>();

    static {
%s%s    }

    private FoliaLucideIcons() {
    }

    /** 这张表里有哪些图标名，给单测和排查用。 */
    public static Set<String> names() {
        return TABLE.keySet();
    }

    /**
     * 把 {@code name} 这枚图标以 {@code (centerX, centerY)} 为中心画进边长 {@code size} 的方格。
     *
     * <p>描边宽度传的是网格内的那个数：Skia 会连描边一起按当前变换放大，于是观感与网页上
     * {@code stroke-width:2} 配 {@code width:20px} 完全一致。写死 2px 会让大图标明显偏细。</p>
     *
     * <p>有填充图元的图标先整体填充、再整体描边。SVG 是按文档顺序逐图元画的，两者只在
     * 「填充的那一小块与别的描边笔画重叠」时才可能有肉眼差别，而 lucide 这批图标里填充的
     * 都是些孤立的小圆点，不重叠。</p>
     *
     * @param strokeWidth 网格内的描边宽度，传 0 及以下用 lucide 默认的 {@link #STROKE_WIDTH}
     * @return 真的画了才返回 true。名字未知、不在 Skija 帧内、路径解析失败都返回 false，
     *         由调用方退回字形图标 —— 一枚图标画不出来绝不能把整个界面开崩。
     */
    public static boolean draw(String name, double centerX, double centerY, double size,
                              int argb, double strokeWidth) {
        if (!(size > 0) || !SkijaGfx.active()) {
            return false;
        }
        Path stroked = pathOf(name, TABLE, CACHE);
        Path filled = pathOf(name, FILL, FILL_CACHE);
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null || (stroked == null && filled == null)) {
            return false;
        }
        double grid = strokeWidth > 0 ? strokeWidth : STROKE_WIDTH;
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(centerX - size * .5, centerY - size * .5);
            SkijaGfx.scale(size / GRID, size / GRID);
            if (filled != null) {
                canvas.drawPath(filled, SkijaGfx.fill(argb));
            }
            if (stroked != null) {
                Paint paint = SkijaGfx.stroke(argb, grid);
                paint.setStrokeCap(PaintStrokeCap.ROUND);
                paint.setStrokeJoin(PaintStrokeJoin.ROUND);
                canvas.drawPath(stroked, paint);
            }
        } catch (Throwable ignored) {
            return false;
        } finally {
            SkijaGfx.popMatrix();
        }
        return true;
    }

    /** 按 lucide 默认描边画。 */
    public static boolean draw(String name, double centerX, double centerY, double size, int argb) {
        return draw(name, centerX, centerY, size, argb, 0);
    }

    /**
     * 24 网格里的描边路径，只给测试用 —— 测试里没有正在画的一帧，走不了 {@link #draw}。
     *
     * <p><b>不要关闭返回的 {@link Path}</b>：那是缓存里的同一份，关掉之后所有界面都画不出来。</p>
     */
    public static Path pathForTest(String name) {
        return pathOf(name, TABLE, CACHE);
    }

    private static Path pathOf(String name, Map<String, String[]> table, Map<String, Path> cache) {
        if (name == null) {
            return null;
        }
        synchronized (cache) {
            Path cached = cache.get(name);
            if (cached == null && !FAILED.contains(name)) {
                cached = build(table.get(name));
                if (cached == null) {
                    if (cache == CACHE) {
                        FAILED.add(name);   // 只有描边集合缺席才算这枚图标整体不可用
                    }
                } else {
                    cache.put(name, cached);
                }
            }
            return cached;
        }
    }

    /**
     * 逐条 {@code d} 解析后并成一个路径。
     *
     * <p>合并子路径再描边，与 SVG 逐个图元描边的结果一致：lucide 的图元之间从不需要分别
     * 上色或分别填色。</p>
     */
    private static Path build(String[] paths) {
        if (paths == null || paths.length == 0) {
            return null;
        }
        PathBuilder builder = new PathBuilder();
        try {
            for (String d : paths) {
                try (Path raw = Path.makeFromSVGString(d)) {
                    builder.addPath(raw);
                }
            }
            Path merged = builder.snapshot();
            Rect bounds = merged.getBounds();
            if (bounds.getWidth() <= 0 && bounds.getHeight() <= 0) {
                merged.close();
                return null;
            }
            return merged;
        } catch (Throwable ignored) {
            return null;
        } finally {
            builder.close();
        }
    }
"""


def render(entries):
    out = ["package com.muoniumplayer.core.rendering;\n\n", IMPORTS, "\n", HEADER % LUCIDE_VERSION]
    stroke_puts, fill_puts = [], []
    for const, lucide_name, usage in entries:
        elements = DATA[const]
        stroked = [d for d, _fill, stroke in elements if stroke]
        filled = [d for d, fill, _stroke in elements if fill]
        out.append("    /** %s（lucide {@code %s}）。 */\n" % (usage, lucide_name))
        out.append('    public static final String %s = "%s";\n' % (const, lucide_name))
        out.append("    static final String[] D_%s = {\n" % const)
        for d in stroked:
            out.append("        %s,\n" % java_literal(d))
        out.append("    };\n")
        if filled:
            out.append("    /** 同一枚图标里需要填充的那几个图元。 */\n")
            out.append("    static final String[] FD_%s = {\n" % const)
            for d in filled:
                out.append("        %s,\n" % java_literal(d))
            out.append("    };\n")
            fill_puts.append('        FILL.put("%s", FD_%s);\n' % (lucide_name, const))
        out.append("\n")
        stroke_puts.append('        TABLE.put("%s", D_%s);\n' % (lucide_name, const))
    out.append(BODY % ("".join(stroke_puts), "".join(fill_puts)))
    out.append("}\n")
    return "".join(out)


def main():
    # --icons-dir：改从本地解包好的 lucide-static-<版本>/package/icons 读 SVG。
    # unpkg 在这台机器上不通而 npm registry 通，抓下来的 tarball 与 unpkg 供的是同一个包，
    # 所以两条路的产物字节一致。
    icons_dir = None
    for i, arg in enumerate(sys.argv):
        if arg == "--icons-dir" and i + 1 < len(sys.argv):
            icons_dir = sys.argv[i + 1]
    session = None if icons_dir else requests.Session()
    entries = []
    for const, lucide_name, usage in ICONS:
        if icons_dir:
            with open(os.path.join(icons_dir, lucide_name + ".svg"), encoding="utf-8") as handle:
                svg = handle.read()
        else:
            response = session.get(SOURCE % lucide_name, timeout=30)
            response.raise_for_status()
            svg = response.text
        DATA[const] = parse(svg, lucide_name)
        entries.append((const, lucide_name, usage))
        filled = sum(1 for _d, fill, _s in DATA[const] if fill)
        print("%-14s %-17s %d 图元%s" % (const, lucide_name, len(DATA[const]),
                                          "（填充 %d）" % filled if filled else ""))

    payload = render(entries).encode("utf-8")
    digest = hashlib.sha1(payload).hexdigest()[:12]
    for target in TARGETS:
        with open(target, "wb") as handle:
            handle.write(payload)
    print("\n%d 枚图标，%d 字节，sha1 %s，已写入 %d 个工程"
          % (len(entries), len(payload), digest, len(TARGETS)))


if __name__ == "__main__":
    sys.exit(main())
