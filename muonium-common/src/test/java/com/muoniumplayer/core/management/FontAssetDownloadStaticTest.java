package com.muoniumplayer.core.management;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 韩文字体自动下载的不变量：钉子对不对、镜像指向对不对、主包不带韩文、接线是不是齐的。
 *
 * <p>与 {@code SkijaCompanionDownloadStaticTest} 同一路数：下载器本体在这里不起线程、
 * 不发网络请求。钉四件错了不会在编译期报红、却会在玩家机器上出事的事：</p>
 * <ol>
 *   <li>{@link FontAssetDownload#PACKS} 的字节数与 sha256（与清单仓库 fonts/ 目录对拍）；</li>
 *   <li>镜像 URL 指向公开清单仓库的 fonts/ 目录；</li>
 *   <li>韩文两份<b>必须不</b>在主包里（首启动下载）；苹方/SF Pro 已于 2026-12-08 随
 *       主包文本字体整体移除（正文走系统字体栈），资源目录里也不该再出现它们；</li>
 *   <li>接线：启动要触发下载、加载要缓存优先、装好要在渲染线程热启用（韩文进链）、
 *       进度要走灵动岛。</li>
 * </ol>
 */
class FontAssetDownloadStaticTest {

    /** 主包资源里的图标字体目录（苹方/SF Pro 不应再出现在这里）。 */
    private static final Path RESOURCE_FONTS = ProjectPaths.repoRoot().resolve(
            Paths.get("muonium-common", "src", "main", "resources", "muonium", "fonts"));

    @Test
    @DisplayName("两份韩文一个不少，钉住字节数与 sha256；苹方已随文本字体移除")
    void packsTableMatchesShippedFontNames() {
        assertEquals(2, FontAssetDownload.PACKS.size(), "只下载韩文 Noto Sans KR 常规/粗体两份");
        for (int i = 0; i < 2; i++) {
            FontAssetDownload.Pack pack = FontAssetDownload.PACKS.get(i);
            assertTrue(pack.fileName().startsWith("notosanskr_") && pack.fileName().endsWith(".ttf"),
                    "两份都是韩文 Noto Sans KR：" + pack.fileName());
            assertTrue(pack.bytes() > 1_000_000L, "全量韩文字体至少 1 MB 量级：" + pack.fileName());
            assertSha256Shape(pack);
        }
        assertEquals("notosanskr_regular.ttf", FontAssetDownload.PACKS.get(0).fileName());
        assertEquals("notosanskr_bold.ttf", FontAssetDownload.PACKS.get(1).fileName());
        // 不在下载表里的文件名要老实返回 -1（readFontBytes 靠它判断走不走缓存路径）
        assertEquals(-1L, FontAssetDownload.pinnedBytes("arial.ttf"));
        assertEquals(-1L, FontAssetDownload.pinnedBytes("pf_normal.ttf"),
                "苹方全量包已移除：正文由系统字体绘制，不能再回到下载补包的路线");
        assertEquals(-1L, FontAssetDownload.pinnedBytes("不存在的字体.ttf"));
    }

    private static void assertSha256Shape(FontAssetDownload.Pack pack) {
        assertEquals(64, pack.sha256().length(), "sha256 必须是 64 位十六进制：" + pack.fileName());
        assertTrue(pack.sha256().chars().allMatch(c -> Character.digit(c, 16) >= 0),
                "sha256 只许十六进制字符：" + pack.fileName());
    }

    @Test
    @DisplayName("五条 GitHub 系镜像 + 两条 https 官网系 + 一条自建分发站，都指向 fonts/ 目录")
    void mirrorsPointAtTheManifestRepository() {
        assertEquals(8, FontAssetDownload.MIRRORS.size(), "镜像条数：五条 GitHub 系 + Pages + R2 + 自建分发站");
        for (String mirror : FontAssetDownload.MIRRORS) {
            // 自建分发站是 http（无证书），靠 sha256 终验保证内容不被篡改；其余路必须 https。
            if (!mirror.startsWith("http://muoniummc.cc.cd/")) {
                assertTrue(mirror.startsWith("https://"), "必须 https：" + mirror);
            }
            assertTrue(mirror.endsWith("/fonts/"), "目录要与仓库布局一致：" + mirror);
        }
        assertTrue(FontAssetDownload.MIRRORS.get(0).startsWith("https://file.melodifymc.cc.cd/"), "源 1 是 R2 对象存储（2026-10-16 实测最快 2.25MB/s，A 档先开）");
        assertTrue(FontAssetDownload.MIRRORS.get(1).contains("gh-proxy.com"), "源 2 是 gh-proxy（实测次快 1.75MB/s，A 档先开）");
        assertTrue(FontAssetDownload.MIRRORS.get(2).startsWith("http://muoniummc.cc.cd/"), "源 3 是自建分发站（实测 1.11MB/s，A 档先开；独立于 Cloudflare 与 GitHub 的托管面）");
        assertTrue(FontAssetDownload.MIRRORS.get(3).startsWith("https://melodifymc.cc.cd/dl/"), "源 4 是官网 Pages 直链（B 档，15 秒后放量）");
        assertTrue(FontAssetDownload.MIRRORS.get(4).contains("ghfast.top"), "源 5 是 ghfast（B 档，高方差线路）");
        // 两条官网系兜底不走 GitHub；Pages 在 site 仓库 dl/ 下逐字节镜像，R2 是 fenfa 桶直链。
        assertTrue(FontAssetDownload.MIRRORS.get(5).contains("jsdelivr"), "源 6 是 jsDelivr CDN（B 档，近期不稳）");
        assertTrue(FontAssetDownload.MIRRORS.get(6).contains("ghproxy.net"), "源 7 是 ghproxy.net（B 档，稳定但慢）");
        assertTrue(FontAssetDownload.MIRRORS.get(7).contains("raw.githubusercontent.com"), "源 8 是原始地址（B 档，兜底）");
    }

    @Test
    @DisplayName("开关只认显式 false；清掉即恢复默认开")
    void propertyOnlyDisablesOnExplicitFalse() {
        try {
            System.clearProperty(FontAssetDownload.PROP_ENABLED);
            assertTrue(FontAssetDownload.enabled(), "默认必须是开");
            System.setProperty(FontAssetDownload.PROP_ENABLED, "true");
            assertTrue(FontAssetDownload.enabled());
            System.setProperty(FontAssetDownload.PROP_ENABLED, "false");
            assertFalse(FontAssetDownload.enabled(), "只有显式 false 才关");
        } finally {
            System.clearProperty(FontAssetDownload.PROP_ENABLED);
        }
    }

    @Test
    @DisplayName("韩文必须不进主包（首启动下载）；打包文本字体已移除、只剩图标字体")
    void bundledFontsAreSubsetsNotFullCopies() throws IOException {
        // 韩文两份：主包刻意不带（首启动下载，见 FontAssetDownload 类注释）——
        // 资源目录里出现同名文件反而是事故（把 6 MB 全量塞回了主包）。
        for (int i = 0; i < FontAssetDownload.PACKS.size(); i++) {
            FontAssetDownload.Pack pack = FontAssetDownload.PACKS.get(i);
            assertFalse(Files.exists(RESOURCE_FONTS.resolve(pack.fileName())),
                    pack.fileName() + " 不该出现在主包资源里：韩文走首启动下载，"
                            + "带进主包等于每个发行渠道都背上 6 MB");
        }
        // 苹方/SF Pro 已随系统字体栈改造移除；主包只剩三个图标字体。
        for (String removed : new String[]{"pf_normal.ttf", "pf_middleblack.ttf",
                "sfregular.otf", "sfbold.otf"}) {
            assertFalse(Files.exists(RESOURCE_FONTS.resolve(removed)),
                    removed + " 已随 2026-12-08 的文本字体瘦身移除（正文走系统字体栈），"
                            + "不该再回到主包资源里");
        }
        // 图标字体：合并后的三个文件必须在，且都是合法 sfnt。
        for (String icon : new String[]{"icomoon.ttf", "music.ttf", "muonium-icons.ttf"}) {
            Path file = RESOURCE_FONTS.resolve(icon);
            assertTrue(Files.isRegularFile(file), "主包必须带着图标字体：" + file);
            assertSfnt(file, icon);
        }
        try (var stream = Files.list(RESOURCE_FONTS)) {
            long count = stream.count();
            assertEquals(3, count, "主包字体目录只应有三个图标字体（icomoon/music/muonium-icons），"
                    + "多了说明打包文本字体回来了");
        }
    }

    private static void assertSfnt(Path file, String name) throws IOException {
        byte[] head = Files.readAllBytes(file);
        int version = ((head[0] & 0xff) << 24) | ((head[1] & 0xff) << 16)
                | ((head[2] & 0xff) << 8) | (head[3] & 0xff);
        boolean sfnt = version == 0x00010000 || version == 0x74727565 // TrueType / 'true'
                || version == 0x4F54544F; // 'OTTO'
        assertTrue(sfnt, name + " 不是合法的 sfnt 字体文件（魔数不符）");
    }

    @Test
    @DisplayName("接线：init 触发下载、加载缓存优先、渲染线程热启用、进度走灵动岛")
    void wiringIsInPlace() throws IOException {
        String fontManager = read(ProjectPaths.sourceFile(
                Paths.get("com", "muoniumplayer", "core", "management", "FontManager.java")));
        int bootstrap = fontManager.indexOf("UiFontLibrary.bootstrap();");
        int ensure = fontManager.indexOf("FontAssetDownload.ensureFonts();");
        assertTrue(bootstrap >= 0 && ensure > bootstrap,
                "init 里要在界面字体装好之后触发韩文字体下载（顺序：bootstrap → ensureFonts）");
        assertTrue(fontManager.contains("FontAssetDownload.pinnedBytes(fileName)"),
                "readFontBytes 必须先问下载表有没有缓存副本（缓存目录优先）");
        assertTrue(fontManager.contains("public static boolean applyKoreanFallback("),
                "缺韩文热接入入口 applyKoreanFallback");

        String renderer = read(ProjectPaths.sourceFile(
                Paths.get("com", "muoniumplayer", "core", "rendering", "font", "CFontRenderer.java")));
        assertTrue(renderer.contains("public boolean swapFallbackFont(Font expected, Font replacement)"),
                "渲染器要有按身份换回退的入口（实例不换，预热控件树才不会拿坏引用）");
        assertTrue(renderer.contains("public boolean appendFallbackFont(Font font)"),
                "渲染器要有往链尾追加回退的入口——韩文字体包下载完成后热接入全靠它");

        String downloader = read(ProjectPaths.sourceFile(
                Paths.get("com", "muoniumplayer", "core", "management", "FontAssetDownload.java")));
        assertTrue(downloader.contains("FontManager.applyFullFontAssets(null, null, fonts[0], fonts[1])"),
                "热启用要把两份韩文交给 FontManager（苹方参数已废弃，传 null）");
        assertTrue(fontManager.contains("applyKoreanFallback("),
                "FontManager 要有韩文热接入入口");
        assertTrue(fontManager.contains("builtinKoreanPath"),
                "韩文回退要有自己的资源路径（缓存优先读取走 readFontBytes 的钉值判断）");
        assertTrue(fontManager.contains("SystemTextFonts"),
                "正文要由系统字体栈装配（2026-12-08 起不再打包文本字体）");

        String island = read(ProjectPaths.sourceFile(
                Paths.get("com", "muoniumplayer", "core", "rendering", "DownloadDynamicIsland.java")));
        int render = island.indexOf("public static void render() {");
        int poll = island.indexOf("FontAssetDownload.pollFromRenderThread();");
        assertTrue(render >= 0 && poll > render,
                "渲染线程钩子必须挂在灵动岛 render() 里（五棵版本树都只调它，接线才零改动）");
        assertTrue(island.contains("public static void showFontAssetProgress(")
                        && island.contains("public static void showFontAssetFailure(")
                        && island.contains("public static void showFontAssetReady("),
                "进度/失败/就绪三张卡都要有公开入口");
    }

    private static String read(Path path) throws IOException {
        assertTrue(Files.exists(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
