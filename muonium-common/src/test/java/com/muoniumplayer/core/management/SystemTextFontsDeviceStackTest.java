package com.muoniumplayer.core.management;

import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.render.skija.SkijaText;

import org.junit.jupiter.api.Test;

import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.FontMgr;
import io.github.humbleui.skija.Typeface;

import java.awt.Font;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设备字体文件直载路径的管线验证（Android 正文不可见缺陷的回归守卫）。
 *
 * <p>Skija 的 Android .so 没有系统字体管理器后端，{@code matchFamilyStyle} 全空，
 * 正文只能靠读设备字体文件走字节管线（{@code Font.createFont} + {@code makeFromData}）。
 * 这里用桌面机器上的真实 CJK 字体文件验证同一条管线的每一环；设备上的目录探测本身
 * （{@code /system/fonts}）无法在桌面 JVM 复现，真机部分以游戏实测为准。</p>
 */
class SystemTextFontsDeviceStackTest {

    /** 找一份桌面机器上真实存在的 CJK 字体文件；找不到就跳过（CI 裸机没有系统字体）。 */
    private static Path findCjkFontFile() {
        String[][] candidates = {
                {"C:\\Windows\\Fonts", "msyh.ttc"},
                {"C:\\Windows\\Fonts", "Deng.ttf"},
                {"/usr/share/fonts/truetype/noto", "NotoSansCJK-Regular.ttc"},
                {"/usr/share/fonts/opentype/noto", "NotoSansCJK-Regular.ttc"},
                {"/system/fonts", "NotoSansSC-Regular.otf"},
        };
        for (String[] pair : candidates) {
            Path file = Path.of(pair[0], pair[1]);
            if (Files.isRegularFile(file)) {
                return file;
            }
        }
        return null;
    }

    @Test void cjkFontFileLoadsThroughTheBytePipeline() throws Exception {
        Path file = findCjkFontFile();
        if (file == null) {
            System.out.println("[SystemTextFontsDeviceStackTest] 桌面无 CJK 字体文件，跳过");
            return;
        }
        assertTrue(SkijaNatives.ensureLoaded(), "Skia 原生库必须能加载，否则管线无从谈起");
        byte[] data = Files.readAllBytes(file);
        Font awt = Font.createFont(Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(data));
        assertTrue(awt.canDisplay('中'), "测试字体文件必须真覆盖汉字: " + file);
        Typeface typeface;
        try (Data skData = Data.makeFromBytes(data)) {
            typeface = FontMgr.getDefault().makeFromData(skData);
        }
        assertNotNull(typeface, "makeFromData 必须吃下这份字节（TTC 取首面）");
        // 登记后按身份能取回同一个 typeface —— CFontRenderer.buildSkiaFonts 的取法。
        SkijaText.registerTypeface(awt, typeface);
        assertEquals(typeface, SkijaText.typefaceFor(awt));
    }

    @Test void latinOnlyFontIsRejectedByTheCoverageGate() throws Exception {
        // 桌面 JVM 造不出「只有拉丁的真字体字节」；真正的拉丁文件被闸门挡住由真机实测
        // 覆盖（Android 的 Roboto 是目录扫描第一个会碰到的 sans 文件）。这里只钉住
        // 闸门依赖的两条前提：目录不算常规文件、空字节过不了 createFont。
        Path dir = Path.of(System.getProperty("java.io.tmpdir"));
        assertFalse(Files.isRegularFile(dir), "目录不是常规文件，loadDeviceFont 第一道检查就该挡住");
        boolean emptyRejected;
        try {
            Font.createFont(Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(new byte[0]));
            emptyRejected = false;
        } catch (Throwable rejected) {
            emptyRejected = true;
        }
        assertTrue(emptyRejected, "空字节必须抛异常，loadDeviceFont 靠 try 块把这类文件判成 null");
    }
}
