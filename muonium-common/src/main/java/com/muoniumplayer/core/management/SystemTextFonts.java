package com.muoniumplayer.core.management;

import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaText;

import io.github.humbleui.skija.FontMgr;
import io.github.humbleui.skija.FontStyle;
import io.github.humbleui.skija.Typeface;

import java.awt.Font;
import java.util.Locale;

/**
 * 内置正文的系统字体栈：主包不再打包文本字体（2026-12-08），正文直接用玩家系统里的
 * 界面字体。拉丁与汉字都由同一个 CJK 系统族画出，不再有「SF Pro 半角 + 苹方汉字」
 * 的双字体拼接。
 *
 * <h2>族选择</h2>
 * 按 {@code os.name} 给一个有序候选表，第一个被 Skia {@code FontMgr}（Windows 上是
 * DirectWrite）认出来的族生效；一款都认不出时回退 AWT 逻辑字体 {@code Dialog}——
 * 它是 AWT 的「平台默认界面字体」，Java 17 的 Windows 实现背后就是 Segoe UI 一族，
 * 汉字由 AWT 的逻辑组合落在系统 CJK 字体上。候选表刻意不含具体版本号：族名是
 * {@link UiFont} 里那条「系统字体记族名不记文件」的同一套稳定性约定。
 *
 * <h2>注册</h2>
 * 与 {@link UiFontLibrary} 的系统字体路径完全一致：AWT 侧 {@code new Font(族名, style, 1)}
 * 拿句柄（量墨迹），Skia 侧 {@code matchFamilyStyle} 拿 Typeface、按 AWT 实例身份
 * {@link SkijaText#registerTypeface} 登记（真光栅化）。读字节、挑 ttc 索引这些事
 * 都不发生——DirectWrite 自己处理集合字体。
 *
 * <p>没有可用的系统族（理论上只出现在极端裁剪的 JRE）时返回 {@code null}，
 * 调用方必须自行兜底（渲染器拿不到 typeface 时会画不出字形，但不会崩溃）。</p>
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

    /** 解析结果缓存：键是 bold，值是装配好的栈（或 null 表示解析失败过，不再重试）。 */
    private static volatile Prepared cachedRegular;
    private static volatile Prepared cachedBold;

    /** 一档装配好的正文栈：AWT 句柄 + 已登记的 Skia typeface。 */
    static final class Prepared {
        final Font awt;
        final Typeface regular;
        final Typeface bold;
        final boolean fakeBold;
        Prepared(Font awt, Typeface regular, Typeface bold, boolean fakeBold) {
            this.awt = awt;
            this.regular = regular;
            this.bold = bold;
            this.fakeBold = fakeBold;
        }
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
            return new Prepared(awt, regularTf, boldTf, !realBold);
        }
        return null;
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
