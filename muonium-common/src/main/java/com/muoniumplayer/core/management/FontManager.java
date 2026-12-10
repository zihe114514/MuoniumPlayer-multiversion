package com.muoniumplayer.core.management;

import lombok.SneakyThrows;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.FontKerning;

import java.awt.*;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * @since 4/8/2023 11:09 AM
 */
public class FontManager extends AbstractManager {

    /**
     * 2026-12-08 起正文不再由随包字体绘制：主包移除了苹方两份子集与 SF Pro 两份
     * （约 3.9 MB 压缩后），正文统一走 {@link SystemTextFonts} 的系统字体栈；
     * {@code muonium/fonts} 只保留三个图标字体（icomoon / music / 合并的 muonium-icons）。
     * 韩文回退（Noto Sans KR）仍走 {@link FontAssetDownload} 首启动下载。
     */

    public FontManager() {
        super("FontManager");
    }

    public static CFontRenderer pf10bold, pf12bold, pf14bold, pf16bold, pf18bold, pf20bold, pf24bold, pf25bold, pf28bold, pf34bold, pf40bold, pf65bold, pf50bold;
    public static CFontRenderer pf11, pf12, pf14, pf16, pf18, pf20, pf25, pf32;
    public static CFontRenderer icon30;
    public static CFontRenderer music14, music18, music40;
    /**
     * 合并图标字体 {@code muonium-icons.ttf} 的渲染器档位（fontello 登录/返回/警告字形等）。
     *
     * <p>2026-12-08 十份 PUA 图标字体合并为一份 {@code muonium-icons.ttf}，码位按源字体分块
     * 重映射（见各常量类 javadoc）；本组保留的档位是常量类有真实引用的档位，零引用的
     * {@code fontello14}/{@code fontello40}/{@code qqMusicIcon16}/{@code settingsIcon24/32/40}
     * 随合并一并删除——每档各占一张 2048² 图集（约 4MB 显存），不为无人使用的档位付费。</p>
     */
    public static CFontRenderer fontello16, fontello18, fontello22;
    /** QQ 音乐等音源品牌字形与登录图标（合并字体 E010/E020/E030 段）。 */
    public static CFontRenderer musicBrand16, musicBrand18;
    /**
     * 音乐来源二级菜单卡片上的品牌标记。
     *
     * <p>这一档的字号是按「墨迹高度等于 18 逻辑像素」反算出来的，而不是和别处取同一个字号：三个
     * 图标字形在自己的 em 方格里占的比例差很多（网易云 0.69em、QQ 音乐 0.53em、fontello 的链条
     * 0.91em），统一字号会让它们看起来一大一小。反算后 create(52)/create(68)/create(40) 分别得到
     * 17.94 / 17.88 / 18.22 像素的墨迹，肉眼一致。</p>
     *
     * <p>刻意不靠绘制时缩放去放大小字号的渲染器：字形图集是 2 倍超采样 + 精确 0.5 倍缩小，任何
     * 额外的非整数倍率都会重采样发虚。代价是每个 CFontRenderer 各自持有一张 2048² 的 GL_ALPHA
     * 图集（约 4MB 显存），所以只加了这三档，其它地方要用大号品牌图标时请复用它们。</p>
     */
    public static CFontRenderer musicBrand52;
    /**
     * 「下一首播放」图标（合并字体 E040 段，原 player-queue-icons U+E309）的两档字号。
     *
     * <p>两档而不是一档：这枚图标出现在两种大小的按钮里（歌曲行 20 像素、播放条 18 像素），而
     * 字形是按字号栅格化的，同一个渲染器画进不同大小的按钮就会一大一小。{@code PlayerQueueIcons}
     * 会按按钮边长挑墨迹最接近目标比例的那一档，把两处的观感对齐到相邻贴图图标的水平。</p>
     */
    public static CFontRenderer queueIcon34, queueIcon38;
    /**
     * 播放器动作图标（合并字体 E050 段，原 player-action-icons：U+E113 添加到歌单 / U+E144 下一首播放列表）的两档字号。
     *
     * <p>和 {@code queueIcon*} 同样的理由要两档：同一枚字形出现在 20 像素与 18 像素的按钮里。
     * 历史上这是一份单独的字体文件；2026-12-08 随十份 PUA 图标字体合并进 {@code muonium-icons.ttf}。</p>
     */
    public static CFontRenderer actionIcon34, actionIcon38;
    // Java 8u51 是受影响的目标环境。让更新的 Java 8
    public static CFontRenderer youtubeIcon24, youtubeIcon34;
    // 运行时仍使用原本的 SF Pro 外观。
    public static CFontRenderer qqMusicIcon20;
    /** 与 {@link #musicBrand52} 配套：QQ 音乐的品牌字形在合并字体的 E030 段。 */
    public static CFontRenderer qqMusicIcon68;
    /**
     * 灵动岛状态/结果图标（合并字体 E060 段，原 island-status-icons：U+E901~E904 与 U+E803/E807/E808）。
     *
     * <p>两档字号分别给常驻状态栏的小图标（12）和左侧通知托盘（16）用，
     * 字形是按字号栅格化的，共用一档会在其中一处明显发虚。</p>
     */
    public static CFontRenderer islandIcon12, islandIcon16;
    /**
     * 灵动岛音量/仪表图标（合并字体 E070 段，原 island-volume-icons）。
     *
     * <p>历史上与状态图标是两份字体：码位在 U+E902~U+E904 上撞车而字形完全不同
     * （对勾/链条/心跳 对 仪表盘/喇叭三档）。合并时按源字体分块重映射，撞车消除，
     * 两族字形如今同住一份 {@code muonium-icons.ttf} 的不同段。</p>
     *
     * <p>字号按「落屏边长 × 2」选：图集是 2 倍超采样、
     * 落屏时固定再乘 0.5，只有额外倍率恰好为 1 时每个图集像素才正对一个屏幕像素。常驻条目的
     * 图标方格是 9px（{@code 18}），通知托盘与常驻左侧标记是 12px（{@code 24}）。之前只注册
     * 12/16 两档、再在绘制时放大 1.4~1.9 倍，正是图标发虚的原因。</p>
     */
    public static CFontRenderer islandVolumeIcon18, islandVolumeIcon24;
    /** {@link #islandVolumeIcon18} 的名义字号；图标几何要按它换算 em 方格，不能写死。 */
    public static final int ISLAND_VOLUME_ICON_SMALL = 18;
    /** {@link #islandVolumeIcon24} 的名义字号。 */
    public static final int ISLAND_VOLUME_ICON_LARGE = 24;

    /**
     * 一起听界面的图标（合并字体 E0C0 段，原 party-icons，Material Icons round 一档）。
     *
     * <p>四档字号对应 12 / 16 / 20 / 28 逻辑像素的图标方格，规矩与图标字体的其他档完全
     * 相同（{@code create(N)} 的 em 方格落屏是 N×0.5 像素），行内小标记用 12，按钮与列表用 16，
     * 页签与状态用 20，空状态那枚大图标用 28。</p>
     *
     * <p>这份字形刻意保留了 Material 24 网格里的原始 x 坐标（hud-settings 那批把字形推到了 x=0），
     * 所以窄字形按 {@code PartyIcons.FRAME} 居中时是真的居中，chevron 之类不会偏。</p>
     *
     * <p>不做「取一档再缩放」：字形按字号栅格化，额外的非整数倍率会让图标发虚。</p>
     */
    public static CFontRenderer partyIcon24, partyIcon32, partyIcon40, partyIcon56;

    /**
     * 可以被用户换掉字体的<b>正文</b>渲染器。
     *
     * <p>白名单式登记，不靠字段名前缀去猜：十几份图标字体也是 {@link CFontRenderer}，一旦被
     * 一起换掉，界面上所有图标会变成方块或者别的字形，而这种错误只有肉眼能发现。往
     * {@link #loadFonts()} 里新加一档正文字号时记得走 {@link #createText}，加图标字号走
     * {@link #create}。</p>
     */
    private static final List<TextSlot> TEXT_SLOTS = new ArrayList<>();

    /**
     * 一档正文字号：渲染器本身 + 它的内置字体（系统字体栈的 AWT 句柄），
     * 换回内置时按这套还原。字节回退与字距表随打包字体一起移除：系统栈没有字节、
     * {@code FontKerning} 本就是空实现。
     */
    private static final class TextSlot {
        private final CFontRenderer renderer;
        /** 粗体字号档的选择器：韩文回退选档与用户换字体选档都按它分流。 */
        private final boolean bold;
        /**
         * 内置（系统字体栈）的假粗状态，按档记录：设备直载路径粗体文件缺位时粗体档
         * 也是描边假粗，{@link #restoreBuiltinTextFonts} 换回内置时按它还原，
         * 不能一律写 false。
         */
        private final boolean builtinFakeBold;
        private final Font builtinMain;
        /**
         * 韩文回退（Noto Sans KR）。主包刻意不带：首启动为 {@code null}，字体包下载完成后由
         * {@link FontManager#applyKoreanFallback} 追加进链并登记到这里，之后用户换字体/
         * 换回内置的组链都会带上它；字体包更新重下时按身份整体替换
         * （见 {@link #swapKoreanFallback}）。
         */
        private Font koreanFallback;
        /**
         * 内置字体下的行盒，锁定用。
         *
         * <p>懒取而不是构造时取：{@link CFontRenderer#lineBox()} 要等 Skia 把字体解析出来才有值，
         * 而首次换字体一定发生在那之后。</p>
         */
        private int lineBox = -1;

        private TextSlot(CFontRenderer renderer, boolean bold, boolean builtinFakeBold, Font builtinMain) {
            this.renderer = renderer;
            this.bold = bold;
            this.builtinFakeBold = builtinFakeBold;
            this.builtinMain = builtinMain;
        }

        private int lockedLineBox() {
            if (this.lineBox <= 0) {
                this.lineBox = this.renderer.lineBox();
            }
            return this.lineBox;
        }

        /**
         * 韩文字体包热接入/换版时同步这里：按身份替换（两把都是 {@code null} 也是一次合法
         * 替换——首启动下载完成，槽位从无到有）。
         */
        private void swapKoreanFallback(Font oldKorean, Font newKorean) {
            if (this.koreanFallback == oldKorean) {
                this.koreanFallback = newKorean;
            }
        }
    }

    /**
     * 把界面正文字体换成给定的一套。回退链固定留着内置字体，缺字才不会画成豆腐块。
     *
     * @param regular          正文字号用的主字体
     * @param bold             粗体字号用的主字体（可以和 {@code regular} 是同一款）
     * @param fakeBoldRegular  正文是否描边加粗（一般是 false）
     * @param fakeBoldBold     粗体位置是否描边加粗（字体族没有粗体文件时为 true）
     */
    public static void retargetTextFonts(Font regular, Font bold,
                                         boolean fakeBoldRegular, boolean fakeBoldBold) {
        for (TextSlot slot : TEXT_SLOTS) {
            Font main = slot.bold ? bold : regular;
            if (main == null) {
                continue;
            }
            slot.renderer.retarget(main,
                    withKorean(slot, new Font[]{slot.builtinMain}),
                    slot.lockedLineBox(),
                    slot.bold ? fakeBoldBold : fakeBoldRegular,
                    null);
        }
        // 3D 世界歌词的烘焙字体从正文槽派生 —— 字体换它也换，字形图集整批作废。
        com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas.onFontChanged();
    }

    /** 换回内置正文（系统字体栈）：度量口径不再锁，行盒恢复字体自己的；假粗按栈还原。 */
    public static void restoreBuiltinTextFonts() {
        for (TextSlot slot : TEXT_SLOTS) {
            slot.renderer.retarget(slot.builtinMain,
                    withKorean(slot, new Font[0]),
                    -1, slot.builtinFakeBold, null);
        }
        com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas.onFontChanged();
    }

    /** 组回退链时把韩文回退（若已就位）挂在链尾；没就位就原样返回。 */
    private static Font[] withKorean(TextSlot slot, Font[] base) {
        if (slot.koreanFallback == null) {
            return base;
        }
        Font[] grown = new Font[base.length + 1];
        System.arraycopy(base, 0, grown, 0, base.length);
        grown[base.length] = slot.koreanFallback;
        return grown;
    }

    /**
     * 内置正文字体的主字体实例：系统字体栈的 AWT 句柄（见 {@link SystemTextFonts}）。
     * 用户挑的字体解析不出 AWT 句柄时拿它兜底量墨迹；系统栈本身解析失败时返回 null，
     * 调用方已有各自的兜底路径。
     */
    public static Font builtinTextMain(boolean bold) {
        SystemTextFonts.Prepared prepared = bold ? SystemTextFonts.bold() : SystemTextFonts.regular();
        return prepared == null ? null : prepared.awt();
    }

    /**
     * 给别的 UI（MuoniumConfig 的设置界面）取当前生效字体的原始字节。
     *
     * <p>按 {@code UiFontLibrary} 记录下来的 AWT 句柄去 {@code SkijaText} 的字节表里查：
     * 那份数据就是当初解析进 Skia 的同一份，不必重新读盘，也不必猜玩家的字体文件在哪。
     * 系统字体按族名走 DirectWrite，<b>拿不到字节</b>（句柄不在字节表里），返回 null——
     * 调用方按「没有独立字节」处理，退回常规档或自绘兜底。内置正文如今也是系统栈，
     * 同样返回 null。</p>
     *
     * @param wantBold 要粗体那一档；返回 null 表示没有可提取的字节
     */
    public static byte[] fontBytesForUi(UiFont font, boolean wantBold) {
        UiFont active = font == null ? UiFont.BUILTIN : font;
        Font handle = wantBold ? UiFontLibrary.getWiredBoldAwt() : UiFontLibrary.getWiredRegularAwt();
        if (handle != null) {
            byte[] bytes = com.muoniumplayer.render.skija.SkijaText.sourceBytesFor(handle);
            if (bytes != null) return bytes;
        }
        return null;
    }

    /** 从字体字节建 AWT Font 并登记给 Skia；韩文字体包在下载线程上先行解析时用。 */
    static Font createRegisteredFont(byte[] data) throws Exception {
        return createAndRegister(new java.io.ByteArrayInputStream(data));
    }

    /**
     * 韩文回退字体热启用：把 Noto Sans KR 两档挂进正文渲染器的链尾。
     *
     * <p>苹方全量包已随主包文本字体移除（2026-12-08，中文由系统字体绘制），下载器只
     * 下载韩文两份并直接走 {@link #applyKoreanFallback}；本方法保留签名以兼容旧调用方
     * 的四参形态，苹方两参不再是回退链的一部分——调用方传 null 即可。</p>
     *
     * <p>调用约定：韩文 {@code Font} 必须已在 {@code SkijaText} 登记过字节
     * （{@link FontAssetDownload} 在下载线程上解析好再传过来），
     * 且本方法只能在<b>渲染线程</b>上调——引用替换本身不碰 GL，但渲染器内部的
     * Skia 字体对象要就地重建。渲染器实例一概不换：预热控件树、按实例缓存的
     * 墨迹度量全部继续有效。</p>
     *
     * @return 成功挂进韩文返回 true；韩文参数为 null 时返回 false
     */
    public static boolean applyFullFontAssets(Font newNormal, Font newBold,
                                              Font newKoreanRegular, Font newKoreanBold) {
        if (newKoreanRegular == null || newKoreanBold == null) {
            return false;
        }
        return applyKoreanFallback(newKoreanRegular, newKoreanBold);
    }

    /**
     * 韩文回退字体热接入：把 Noto Sans KR（常规/粗体）挂进所有正文渲染器的回退链尾。
     *
     * <p>两种入口形态：首启动字体包刚下完——链里还没有韩文，{@code fonts} 里也查不到
     * 旧实例，走 {@link CFontRenderer#appendFallbackFont} 追加；之后字体包更新重下——
     * 链里是旧实例，走 {@link CFontRenderer#swapFallbackFont} 按身份替换。
     * 调用约定与 {@link #applyFullFontAssets} 相同：字体字节先在 {@code SkijaText}
     * 登记过，且只能在渲染线程上调。{@link TextSlot#koreanFallback} 同步登记，
     * 用户之后再换字体/换回内置时韩文不会从链里丢掉。</p>
     *
    /**
     * 韩文回退字体热接入：把 Noto Sans KR（常规/粗体）挂进所有正文渲染器的回退链尾。
     *
     * <p>苹方全量包已随主包文本字体移除（2026-12-08，中文由系统字体绘制），本方法不再
     * 处理苹方；调用方（{@code FontAssetDownload}）也只下载韩文两份。两种入口形态：
     * 首启动字体包刚下完——链里还没有韩文，{@code fonts} 里也查不到旧实例，
     * 走 {@link CFontRenderer#appendFallbackFont} 追加；之后字体包更新重下——
     * 链里是旧实例，走 {@link CFontRenderer#swapFallbackFont} 按身份替换。
     * 调用约定不变：字体字节先在 {@code SkijaText} 登记过，且只能在渲染线程上调。
     * {@link TextSlot#koreanFallback} 同步登记，用户之后再换字体/换回内置时韩文
     * 不会从链里丢掉。</p>
     *
     * @return 有渲染器的回退链被改动返回 true
     */
    public static boolean applyKoreanFallback(Font newRegular, Font newBold) {
        if (newRegular == null || newBold == null) {
            return false;
        }
        String regularPath = builtinKoreanPath(false);
        String boldPath = builtinKoreanPath(true);
        Font oldRegular = fonts.get(regularPath);
        Font oldBold = fonts.get(boldPath);
        fonts.put(regularPath, newRegular);
        fonts.put(boldPath, newBold);
        int changed = 0;
        for (TextSlot slot : TEXT_SLOTS) {
            Font old = slot.bold ? oldBold : oldRegular;
            Font replacement = slot.bold ? newBold : newRegular;
            slot.swapKoreanFallback(old, replacement);
            boolean hit = old != null && old != replacement
                    ? slot.renderer.swapFallbackFont(old, replacement)
                    : slot.renderer.appendFallbackFont(replacement);
            if (hit) {
                changed++;
            }
        }
        System.out.println("[MuoniumPlayer] 韩文回退热接入：更新了 " + changed
                + " 个渲染器的回退链");
        // 3D 歌词的烘焙字体从正文槽派生，韩文进链后图集同样要作废重烘焙。
        com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas.onFontChanged();
        return changed > 0;
    }

    public static List<CFontRenderer> getAllFontRenderers() {

        return Arrays.stream(FontManager.class.getDeclaredFields())
                .filter(field -> field.getType() == CFontRenderer.class)
                .map(method -> {
            try {
                return (CFontRenderer) method.get(null);
            } catch (IllegalAccessException e) {
                throw new RuntimeException(e);
            }
        }).collect(Collectors.toList());

    }

    public static void deleteLoadedTextures() {
        getAllFontRenderers().forEach(c -> {
            if (c != null) {
                c.close();
            }
        });
    }

    /**
     * 用当前可用的原生库重建所有文字渲染器的 Skia 字体。渲染层热启用的收尾动作。
     *
     * <p>无原生库窗口期（模组初始化早于伴生包装好）构造的渲染器，Skia 侧字体是空数组——
     * 形状照画、文字全无。原生库就位后由跃迁钩子（{@code SkijaNatives} 的 FALSE→TRUE
     * 翻转）调到这里：逐个重跑 Skia 字体装配，并清掉两个 AWT 墨迹缓存——无库期间量出的
     * 墨迹高度可能基于坏行盒，重建后按需重测。</p>
     *
     * <p>线程约定：跃迁钩子把它投回主线程执行（Skia 的 Typeface/Font 是 CPU 对象，
     * 但与渲染器其余状态保持同线程更稳）。图片不需要同类处理——{@code SkijaImages.wrap}
     * 不缓存失败，上下文就位后当帧自愈。</p>
     *
     * @return 实际重建成功的渲染器个数（诊断用）
     */
    public static int rebuildAllRenderers() {
        // 正文槽缺失（启动时系统字体栈没解析出来——原生库窗口期或设备直载尚未尝试）
        // 的场合，refreshSkiaFonts 救不了「渲染器本来就不存在」：先把槽位建出来。
        if (TEXT_SLOTS.isEmpty() && anyTextRendererMissing()) {
            System.out.println("[MuoniumPlayer] 渲染层热启用：正文槽缺失，重跑 loadFonts 补建");
            loadFonts();
        }
        int rebuilt = 0;
        for (CFontRenderer renderer : getAllFontRenderers()) {
            if (renderer != null && renderer.refreshSkiaFonts()) {
                rebuilt++;
            }
        }
        com.muoniumplayer.core.rendering.font.GlyphInk.clearCache();
        com.muoniumplayer.core.rendering.font.GlyphInkMetrics.clearCache();
        System.out.println("[MuoniumPlayer] 渲染层热启用：重建了 " + rebuilt + " 个文字渲染器");
        return rebuilt;
    }

    /** 20 个正文字号槽只要有任一字段还是 null，就说明正文没建起来。 */
    private static boolean anyTextRendererMissing() {
        return pf11 == null || pf32 == null || pf18 == null || pf65bold == null
                || pf10bold == null || pf50bold == null;
    }

    public static void loadFonts() {
        // 2026-12-08 起主包不再打包文本字体（苹方子集/SF Pro 随约 3.9 MB 压缩后字节一起移除），
        // 正文改用系统字体栈（{@link SystemTextFonts}）：常规档与粗体档各解析一次，
        // 全部字号档共享同一对 AWT 句柄与 Skia typeface，只有字号不同。
        SystemTextFonts.Prepared regularStack = SystemTextFonts.regular();
        SystemTextFonts.Prepared boldStack = SystemTextFonts.bold();

        // 重新加载字体时白名单要跟着重建，否则里面留着一批已经 close() 的渲染器。
        TEXT_SLOTS.clear();

        pf11 = createText(11, regularStack, false);
        pf12 = createText(12, regularStack, false);
        pf14 = createText(14, regularStack, false);
        pf16 = createText(16, regularStack, false);
        pf20 = createText(20, regularStack, false);
        pf25 = createText(25, regularStack, false);
        pf32 = createText(32, regularStack, false);
        pf18 = createText(18, regularStack, false);

        pf10bold = createText(10, boldStack, true);
        pf12bold = createText(12, boldStack, true);
        pf14bold = createText(14, boldStack, true);
        pf16bold = createText(16, boldStack, true);
        pf18bold = createText(18, boldStack, true);
        pf20bold = createText(20, boldStack, true);
        pf24bold = createText(24, boldStack, true);
        pf25bold = createText(25, boldStack, true);
        pf28bold = createText(28, boldStack, true);
        pf34bold = createText(34, boldStack, true);
        pf40bold = createText(40, boldStack, true);
        pf50bold = createText(50, boldStack, true);
        pf65bold = createText(65, boldStack, true);

        icon30 = create(30, "icomoon");

        music14 = create(14, "music");
        music18 = create(18, "music");
        music40 = create(40, "music");

        fontello16 = create(16, "muonium-icons");
        fontello18 = create(18, "muonium-icons");
        fontello22 = create(22, "muonium-icons");

        musicBrand16 = create(16, "muonium-icons");
        musicBrand18 = create(18, "muonium-icons");
        musicBrand52 = create(52, "muonium-icons");
        youtubeIcon24 = create(24, "muonium-icons");
        youtubeIcon34 = create(34, "muonium-icons");
        // QQ 音乐品牌字形比网易云音乐字形有更多内部空白。
        // 在源切换器中使用专门的更大渲染器，使两个提供方在相同视觉大小下显示。
        qqMusicIcon20 = create(20, "muonium-icons");
        qqMusicIcon68 = create(68, "muonium-icons");
        queueIcon34 = create(34, "muonium-icons");
        queueIcon38 = create(38, "muonium-icons");
        actionIcon34 = create(34, "muonium-icons");
        actionIcon38 = create(38, "muonium-icons");
        islandIcon12 = create(12, "muonium-icons");
        islandIcon16 = create(16, "muonium-icons");
        islandVolumeIcon18 = create(ISLAND_VOLUME_ICON_SMALL, "muonium-icons");
        islandVolumeIcon24 = create(ISLAND_VOLUME_ICON_LARGE, "muonium-icons");

        partyIcon24 = create(24, "muonium-icons");
        partyIcon32 = create(32, "muonium-icons");
        partyIcon40 = create(40, "muonium-icons");
        partyIcon56 = create(56, "muonium-icons");
    }

    /**
     * 字体渲染器在 {@link #loadFonts()} 中同步构造；没有任何一个
     * 由后续 worker 初始化。因此之前的无限轮询循环永远无法
     * 修复缺失的赋值/资源，只会冻结 Forge 的加载界面
     * 同时刷屏日志。改为一次性验证后继续启动。
     */
    public static void waitUntilAllLoaded() {
        List<String> missing = Arrays.stream(FontManager.class.getDeclaredFields())
                .filter(field -> field.getType() == CFontRenderer.class)
                .filter(field -> {
                    try {
                        return field.get(null) == null;
                    } catch (IllegalAccessException ignored) {
                        return true;
                    }
                })
                .map(field -> field.getName())
                .collect(Collectors.toList());
        if (!missing.isEmpty()) {
            System.err.println("[MuoniumPlayer] Font initialization incomplete: " + missing
                    + ". Continuing without a blocking retry loop.");
        }
    }

    @Override
    public void init() {
        loadFonts();
        waitUntilAllLoaded();
        // 用户上次选的界面字体。同步装：这时界面还没起来，几十毫秒没人看得见，而异步会让
        // 开头几帧先用内置字体画一遍再突然换掉。
        UiFontLibrary.bootstrap();
        // 韩文回退字体没就位就在后台拉取：进度走灵动岛，装好由渲染线程热接入
        // （pollFromRenderThread）。正文由系统字体绘制，下载失败不影响界面，不阻塞启动。
        FontAssetDownload.ensureFonts();
    }
    
    private static final HashMap<String, Font> fonts = new HashMap<>();
    private static final HashMap<String, FontKerning> fontKernings = new HashMap<>();
    
    private static Font readFont(String path) {
        return fonts.computeIfAbsent(path, p -> {
            try {
                byte[] data = readFontBytes(p);
                Font font = Font.createFont(Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(data));
                // 同一份字节既给 AWT（墨迹度量还在用它）也给 Skia（真正的光栅化）。
                // 必须在这里登记：AWT 的 Font 对象拿不回字体文件的字节，
                // 而按字体名字查会撞车——多份 fontello 导出的内部名字都叫 fontello。
                com.muoniumplayer.render.skija.SkijaText.register(font, data);
                return font;
            } catch (Exception e) {
                e.printStackTrace();
                return null;
            }
        });
    }

    /**
     * 取一份字体的字节：可下载的韩文字体优先读缓存目录——
     * {@link FontAssetDownload} 装好的全量版；没有再读主包 classpath（图标字体走这条）。
     * 判据只看字节数是否等于钉住的全量值，sha256 在下载时已校验，启动路径不重算。
     */
    private static byte[] readFontBytes(String path) throws java.io.IOException {
        String fileName = path.substring(path.lastIndexOf('/') + 1);
        long pinned = FontAssetDownload.pinnedBytes(fileName);
        if (pinned > 0) {
            java.io.File cached = FontAssetDownload.cachedFile(fileName);
            if (cached.isFile() && cached.length() == pinned) {
                try (InputStream in = new java.io.FileInputStream(cached)) {
                    return readAll(in);
                }
            }
        }
        try (InputStream resourceAsStream = FontManager.class.getResourceAsStream(path)) {
            return readAll(resourceAsStream);
        }
    }

    /**
     * 把字体流一次读干净。
     *
     * <p>不能直接把流交给 {@code Font.createFont}：那样字节就被 AWT 吃掉了，
     * Skia 侧再也拿不到，而两边必须用同一份字节，才能保证「量出来的宽度」和「画出来的字」
     * 出自同一个字体文件。
     */
    private static byte[] readAll(InputStream in) throws java.io.IOException {
        if (in == null) {
            return new byte[0];
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(1 << 16);
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /** 从任意字体流建 AWT Font，并同时把字节登记给 Skia。 */
    private static Font createAndRegister(InputStream stream) throws Exception {
        byte[] data = readAll(stream);
        Font font = Font.createFont(Font.TRUETYPE_FONT, new java.io.ByteArrayInputStream(data));
        com.muoniumplayer.render.skija.SkijaText.register(font, data);
        return font;
    }
    
    private static FontKerning readFontKerning(String path) {

        return fontKernings.computeIfAbsent(path, p -> {
            try {
                return new FontKerning(path);
            } catch (Exception e) {
                e.printStackTrace();
                return null;
            }
        });
    }

    @SneakyThrows
    public static CFontRenderer create(float size, InputStream fontStream, InputStream fallBackStream) {
        Font font = createAndRegister(fontStream);
        Font fallBack = createAndRegister(fallBackStream);

        return new CFontRenderer(font, size * 0.5f, fallBack);
    }

    @SneakyThrows
    public static CFontRenderer create(float size, String name) {

        Font font = readFont("/muonium/fonts/" + name + ".ttf");
        FontKerning kerning = readFontKerning("/muonium/fonts/" + name + ".ttf");

        // 图标字体：主字体就是回退字体（缺字形会画豆腐块——码位是按字体配对的，
        // 不存在「换一款补上」的语义）。
        return new CFontRenderer(font, size * 0.5f, kerning, font);

    }

    /**
     * 建一档<b>正文</b>渲染器并登记进 {@link #TEXT_SLOTS}，于是它能被用户换字体。
     *
     * <p>图标字号一律走 {@link #create}：换掉图标字体等于把界面上所有图标画成别的字形。</p>
     *
     * <p>韩文回退在启动装配期就尝试挂链：字体缓存里已有全量 Noto Sans KR（此前某次启动
     * 下载好了）就启动即用；没有就是 {@code null}，链里先不放韩文，等
     * {@link FontAssetDownload} 下载完成后由 {@link #applyKoreanFallback} 热接入。
     * 此刻渲染还没开始，{@code appendFallbackFont} 与构造器是一回事。</p>
     */
    private static CFontRenderer createText(float size, SystemTextFonts.Prepared prepared, boolean boldSlot) {
        if (prepared == null || prepared.awt() == null) {
            System.err.println("[MuoniumPlayer] 系统正文字体解析失败，正文将不可见（界面图标不受影响）");
            return null;
        }
        CFontRenderer renderer = new CFontRenderer(prepared.awt(), size * 0.5f);
        boolean bold = prepared.fakeBold();
        Font korean = koreanFontOrNull(boldSlot);
        if (korean != null) {
            renderer.appendFallbackFont(korean);
        }
        TextSlot slot = new TextSlot(renderer, boldSlot, bold, prepared.awt());
        slot.koreanFallback = korean;
        TEXT_SLOTS.add(slot);
        return renderer;
    }

    /** 内置正文字体的韩文回退（Noto Sans KR）。主包不带，走 {@code readFontBytes} 的缓存优先路径。 */
    private static String builtinKoreanPath(boolean bold) {
        return bold ? "/muonium/fonts/notosanskr_bold.ttf" : "/muonium/fonts/notosanskr_regular.ttf";
    }

    /**
     * 韩文回退字体：只在字体缓存里已有全量文件时读（{@link FontAssetDownload} 下载完成之后
     * 的启动起生效）。缓存没有就安静地返回 {@code null}——主包刻意不带韩文子集，这个
     * {@code null} 是正常形态，不算错误、不打堆栈。
     */
    private static Font koreanFontOrNull(boolean bold) {
        String path = builtinKoreanPath(bold);
        String fileName = path.substring(path.lastIndexOf('/') + 1);
        long pinned = FontAssetDownload.pinnedBytes(fileName);
        if (pinned <= 0) {
            return null;
        }
        java.io.File cached = FontAssetDownload.cachedFile(fileName);
        if (!cached.isFile() || cached.length() != pinned) {
            return null;
        }
        return readFont(path);
    }

    @Override
    public void stop() {

    }
}
