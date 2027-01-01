package com.muoniumplayer.core.management;

import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaText;

import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.FontMgr;
import io.github.humbleui.skija.FontStyle;
import io.github.humbleui.skija.Typeface;

import java.awt.Font;
import java.io.ByteArrayInputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 内置正文的系统字体栈：主包不再打包文本字体（2026-12-08），正文直接用玩家系统里的
 * 界面字体。拉丁与汉字都由同一个 CJK 系统族画出，不再有「SF Pro 半角 + 苹方汉字」
 * 的双字体拼接。
 *
 * <h2>两级解析</h2>
 * <ol>
 * <li><b>族名链</b>（桌面）：按 {@code os.name} 给一个有序候选表，第一个被 Skia
 * {@code FontMgr}（Windows 上是 DirectWrite）认出来的族生效；一款都认不出时回退 AWT
 * 逻辑字体 {@code Dialog}——它是 AWT 的「平台默认界面字体」，Java 17 的 Windows 实现
 * 背后就是 Segoe UI 一族，汉字由 AWT 的逻辑组合落在系统 CJK 字体上。候选表刻意不含
 * 具体版本号：族名是 {@link UiFont} 里那条「系统字体记族名不记文件」的同一套稳定性约定。</li>
 * <li><b>设备字体文件直载</b>（Android 等）：Skija 的 Android .so 不带系统字体管理器
 * 后端（桌面是 DirectWrite/CoreText/fontconfig），{@code matchFamilyStyle} 对任何族名
 * 都返回 null，2.7.4 在 FCL/Zalith 真机上 20 个正文槽全部解析失败（2026-12-09 用户日志）。
 * 这一级直接读设备字体文件（{@code /system/fonts} 等目录的 Noto Sans SC / MiSans /
 * HarmonyOS Sans 等），走图标字体同一套字节管线——{@code Font.createFont} 造 AWT 句柄、
 * {@link SkijaText#registerTypeface} 按实例登记 {@code makeFromData} 出的 Typeface；
 * 这条路在 Android 真机上由图标字体长期验证可用。覆盖检查用 AWT {@code canDisplay('中')}：
 * Roboto 这类只有拉丁的文件会被挡掉。</li>
 * </ol>
 *
 * <h2>注册</h2>
 * 两条路都遵循 {@link UiFontLibrary} 的同一约定：AWT 侧拿句柄（量墨迹），Skia 侧拿
 * Typeface、按 AWT 实例身份登记（真光栅化）。族名链不读字节（DirectWrite 自己处理
 * 集合字体）；文件直载读完字节就交给 Skia 拷贝，Java 侧不留长生命周期引用。
 *
 * <p>两级都失败（极端裁剪的宿主）时返回 {@code null}，调用方必须自行兜底（渲染器
 * 拿不到 typeface 时会画不出字形，但不会崩溃）。</p>
 */
final class SystemTextFonts {

    /** 每个平台的候选族，按优先级排序。粗体与常规各自独立解析。 */
    private static final String[][] CANDIDATES = {
            // Windows: 微软雅黑 UI 族（Win8.1+ 的标准界面字体，常规/粗体齐全），
            // 退回雅黑本体，再退回「等线」与 Segoe UI（后者无 CJK，会由 Dialog 逻辑兜底）。
            {"Microsoft YaHei UI", "Microsoft YaHei", "微软雅黑", "DengXian", "Segoe UI"},
            // macOS: 苹方系统栈。
            {"PingFang SC", "Helvetica Neue"},
            // Linux: 思源黑体/Noto CJK 的常见包名族。
            {"Noto Sans CJK SC", "Source Han Sans SC", "Noto Sans CJK SC Regular",
             "WenQuanYi Micro Hei", "Droid Sans Fallback"},
    };

    /**
     * 设备字体文件直载的探测目录。Android 的系统字体分布在几个镜像分区里；
     * 桌面 Linux 若 Skia 恰好也没带 fontconfig 后端，常见包路径顺带探一轮。
     */
    private static final String[] DEVICE_FONT_DIRS = {
            "/system/fonts", "/product/fonts", "/system_ext/fonts", "/vendor/fonts",
            "/usr/share/fonts/truetype/noto", "/usr/share/fonts/opentype/noto",
            "/usr/share/fonts/truetype/wqy", "/usr/share/fonts/truetype/droid",
    };

    /**
     * 常规档的直载文件名优先序。.ttc 只会取到首面（通常是 JP 变体）：个别汉字的字形
     * 是日式写法，但覆盖完整——比正文不可见好得多；纯 .otf/.ttf 在它前面。
     */
    private static final String[] DEVICE_REGULAR_FILES = {
            "NotoSansSC-Regular.otf", "NotoSansSC-Regular.ttf",
            "MiSans-Regular.ttf", "MiSans-Normal.ttf",
            "HarmonyOS_Sans_SC.ttf", "HarmonyOS Sans SC.ttf",
            "SourceHanSansSC-Regular.otf", "NotoSansCJK-Regular.ttc",
            "NotoSansCJKsc-Regular.otf", "DroidSansFallback.ttf",
            "DroidSansFallbackFull.ttf",
    };

    /** 粗体档的直载文件名优先序；一个都加载不到就退回常规档 + 描边假粗。 */
    private static final String[] DEVICE_BOLD_FILES = {
            "NotoSansSC-Bold.otf", "NotoSansSC-Bold.ttf",
            "MiSans-Bold.ttf", "MiSans-Semibold.ttf",
            "HarmonyOS_Sans_SC_Bold.ttf", "HarmonyOS Sans SC Bold.ttf",
            "SourceHanSansSC-Bold.otf", "NotoSansCJK-Bold.ttc",
    };

    /** 目录扫描的加分词：文件名带上这些的，排在裸 {@code sans} 前面。 */
    private static final String[] CJK_FILE_HINTS = {
            "notosanscjk", "notosanssc", "misans", "harmonyos", "opposans",
            "sourcehansans", "droidsansfallback", "cjk",
    };

    /** 解析结果缓存：键是 bold，值是装配好的栈（或 null 表示解析失败过，不再重试）。 */
    private static volatile Prepared cachedRegular;
    private static volatile Prepared cachedBold;

    /**
     * 设备文件直载栈的缓存。值是 {@link DeviceStack}，或 {@link #DEVICE_FAILED}
     * 哨兵——目录扫描和大字体文件解析都不便宜，失败也要记住，不能每次取栈都重来。
     */
    private static volatile Object cachedDevice;
    private static final Object DEVICE_FAILED = new Object();

    /** 一档装配好的正文栈：AWT 句柄 + 是否需要描边假粗。 */
    record Prepared(Font awt, boolean fakeBold) {
    }

    /** 设备文件直载出的成对栈；粗体文件缺位时 {@code awtBold} 就是常规档实例本身。 */
    private record DeviceStack(Font awtRegular, Font awtBold, boolean fakeBold) {
    }

    private SystemTextFonts() {
    }

    /** 常规档。失败返回 null。 */
    static Prepared regular() {
        Prepared p = cachedRegular;
        if (p == null) {
            p = resolve(false);
            cachedRegular = p;
        }
        return p;
    }

    /** 粗体档。失败返回 null。 */
    static Prepared bold() {
        Prepared p = cachedBold;
        if (p == null) {
            p = resolve(true);
            cachedBold = p;
        }
        return p;
    }

    private static Prepared resolve(boolean bold) {
        Prepared byFamily = resolveByFamily(bold);
        if (byFamily != null) {
            return byFamily;
        }
        return resolveFromDevice(bold);
    }

    private static Prepared resolveByFamily(boolean bold) {
        String[] candidates = candidates();
        for (String family : candidates) {
            Typeface regularTf = matchFamily(family, FontStyle.NORMAL);
            if (regularTf == null) {
                continue;
            }
            Typeface boldTf = matchFamily(family, FontStyle.BOLD);
            boolean realBold = boldTf != null && boldTf.getFontStyle().getWeight() >= 600;
            if (boldTf == null) {
                boldTf = regularTf;
            }
            Font awt = awtHandle(family, bold);
            if (awt == null) {
                continue;
            }
            // 两个 AWT 句柄分别登记两档 typeface：registerTypeface 按对象身份存，
            // 常规与粗体必须是不同实例（awtHandle 用 PLAIN/BOLD 两个 style 天然分开）。
            SkijaText.registerTypeface(awtRegularHandle(family), regularTf);
            SkijaText.registerTypeface(awt, bold ? boldTf : regularTf);
            return new Prepared(awt, !realBold);
        }
        return null;
    }

    /** 设备文件直载。栈解析失败返回 null；成功时按 bold 档给对应句柄。 */
    private static Prepared resolveFromDevice(boolean bold) {
        Object cached = cachedDevice;
        if (cached == null) {
            DeviceStack stack = resolveDeviceStack();
            if (stack == null && !SkijaNatives.ensureLoaded()) {
                // 原生库还没就位（模组初始化早于伴生包装好的窗口期）：不缓存失败，
                // 与图标字体的「登记字节、渲染时懒解析 + rebuildAllRenderers 重建」
                // 同一条自愈路径；库就位后下一次取栈会真解析。
                return null;
            }
            cachedDevice = cached = (stack != null ? stack : DEVICE_FAILED);
        }
        if (cached == DEVICE_FAILED) {
            return null;
        }
        DeviceStack stack = (DeviceStack) cached;
        return new Prepared(bold ? stack.awtBold : stack.awtRegular, bold && stack.fakeBold);
    }

    private static DeviceStack resolveDeviceStack() {
        Font regular = loadNamedDeviceFont(DEVICE_REGULAR_FILES);
        if (regular == null) {
            regular = scanDeviceFonts(false);
        }
        if (regular == null) {
            return null;
        }
        Font bold = loadNamedDeviceFont(DEVICE_BOLD_FILES);
        if (bold == null) {
            bold = scanDeviceFonts(true);
        }
        if (bold == null) {
            // 没有真粗体文件：粗体档复用常规档实例（同一个 AWT 实例登记同一个
            // typeface），假粗由调用方按档开描边。
            return new DeviceStack(regular, regular, true);
        }
        return new DeviceStack(regular, bold, false);
    }

    /** 按文件名优先序在各探测目录里找第一份能解析且真覆盖汉字的字体。 */
    private static Font loadNamedDeviceFont(String[] names) {
        for (String dir : DEVICE_FONT_DIRS) {
            for (String name : names) {
                Font font = loadDeviceFont(Paths.get(dir, name));
                if (font != null) {
                    return font;
                }
            }
        }
        return null;
    }

    /**
     * 兜底目录扫描：设备碎片化下厂商字体名五花八门（OPPO/vivo/一加各自的定制族），
     * 固定文件名表覆盖不到时按名字打分挑候选，再交给同一套覆盖检查。
     */
    private static Font scanDeviceFonts(boolean wantBold) {
        for (String dirName : DEVICE_FONT_DIRS) {
            Path dir = Paths.get(dirName);
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
                record Candidate(Path file, int score) {
                }
                List<Candidate> pool = new ArrayList<>();
                for (Path file : files) {
                    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (!name.endsWith(".ttf") && !name.endsWith(".otf") && !name.endsWith(".ttc")) {
                        continue;
                    }
                    if (name.contains("serif") || name.contains("mono") || name.contains("italic")
                            || name.contains("condensed") || name.contains("narrow")
                            || name.contains("emoji") || name.contains("thin")
                            || name.contains("light") || name.contains("demo")) {
                        continue;
                    }
                    boolean boldNamed = name.contains("bold") || name.contains("semibold")
                            || name.contains("heavy") || name.contains("black");
                    if (boldNamed != wantBold) {
                        continue;
                    }
                    int score = 0;
                    for (String hint : CJK_FILE_HINTS) {
                        if (name.contains(hint)) {
                            score += 4;
                            break;
                        }
                    }
                    if (name.contains("sans")) {
                        score += 2;
                    }
                    if (!name.endsWith(".ttc")) {
                        score += 1;
                    }
                    if (score > 0) {
                        pool.add(new Candidate(file, score));
                    }
                }
                pool.sort((a, b) -> Integer.compare(b.score(), a.score()));
                for (Candidate candidate : pool) {
                    Font font = loadDeviceFont(candidate.file());
                    if (font != null) {
                        return font;
                    }
                }
            } catch (Throwable ignored) {
                // 目录不可读就换下一个：设备碎片化下这是常态
            }
        }
        return null;
    }

    /**
     * 读一份设备字体文件并登记进 Skija：AWT 句柄负责墨迹度量，Skia 负责光栅化。
     * {@code canDisplay('中')} 是真正的覆盖闸门——只有拉丁的文件（Roboto 等）在这里
     * 被挡掉；字节读完即拷给 Skia，不留 Java 侧长生命周期引用。
     */
    private static Font loadDeviceFont(Path file) {
        try {
            if (!Files.isRegularFile(file)) {
                return null;
            }
            byte[] data = Files.readAllBytes(file);
            if (data.length == 0) {
                return null;
            }
            Font awt = Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(data));
            if (!awt.canDisplay('中')) {
                return null;
            }
            Typeface typeface;
            try (Data skData = Data.makeFromBytes(data)) {
                typeface = FontMgr.getDefault().makeFromData(skData);
            }
            if (typeface == null) {
                return null;
            }
            SkijaText.registerTypeface(awt, typeface);
            return awt;
        } catch (Throwable failure) {
            return null;
        }
    }

    /**
     * 给 CFontRenderer 用的 AWT 句柄：bold 档用 BOLD style 的实例。
     * AWT 认不出该族时会静默给 Dialog——那也是可接受的兜底（见类注释），
     * 所以这里不再做「认不出就换内置」的检查：内置已经没有了。
     */
    private static Font awtHandle(String family, boolean bold) {
        try {
            return new Font(family, bold ? Font.BOLD : Font.PLAIN, 1);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 常规档的独立 AWT 实例，专用于登记 regular typeface（对象身份表一个实例一个映射）。 */
    private static Font awtRegularHandle(String family) {
        return new Font(family, Font.PLAIN, 1);
    }

    private static String[] candidates() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return CANDIDATES[0];
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return CANDIDATES[1];
        }
        return CANDIDATES[2];
    }

    private static Typeface matchFamily(String family, FontStyle style) {
        if (!SkijaNatives.ensureLoaded()) {
            return null;
        }
        try {
            return FontMgr.getDefault().matchFamilyStyle(family, style);
        } catch (Throwable failure) {
            return null;
        }
    }
}
