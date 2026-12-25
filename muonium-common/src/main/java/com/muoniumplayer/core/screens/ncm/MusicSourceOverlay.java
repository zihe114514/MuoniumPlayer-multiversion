package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ui.motion.ExponentialFollow;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.lxsource.LxRuntime;
import com.muoniumplayer.core.ncm.lxsource.LxSourceService;
import com.muoniumplayer.core.ncm.lxsource.LxSourceStore;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.qishui.QishuiBackend;
import com.muoniumplayer.core.ncm.qishui.QishuiCompanionDownload;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioMusicService;
import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.switching.NeteaseUnblockSettings;
import com.muoniumplayer.core.ncm.music.switching.SwitchSourceSettings;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import com.muoniumplayer.core.ncm.youtube.YouTubeProxySettings;
import com.muoniumplayer.core.ncm.youtube.YouTubeBrowserLogin;
import com.muoniumplayer.core.ncm.youtube.YouTubeSessionStore;
import com.muoniumplayer.core.ncm.spotify.SpotifyConfigStore;
import com.muoniumplayer.core.ncm.spotify.SpotifyMusicService;
import com.muoniumplayer.core.ncm.spotify.SpotifyOAuthFlow;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.MusicBrandIcons;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedButtonWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.panels.HomePanel;
import com.muoniumplayer.core.screens.ncm.panels.NavigateBar;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.party.ui.PartyIcons;

import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import java.util.List;
import java.util.function.DoubleSupplier;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** 账号与音源中心的导航、内容来源和浏览器授权。账号表单由 AccountManagerOverlay 提供。 */
public abstract class MusicSourceOverlay extends NcmSheet {
    private static final double LABEL_ROW = 22;
    private static final double LABEL_ROW_2 = 26;
    private static final double CELL_DISC = 18;
    private static final double CELL_TEXT_LEFT = 10;
    /** GD 平台列表的行高与卡高。 */
    private static final double PLATFORM_ROW = 56.0;
    private static final double PLATFORM_CARD = 48.0;
    private static final int LX_COLOR = 0x9C7CF4;
    /** 自定义源页：页眉（返回键 + 标题 + 副标题）加一行状态，共 88。 */
    private static final double LX_HEADER_H = 88.0;
    /**
     * 自定义源页页脚：只剩一行四颗导入/刷新按钮。
     *
     * <p>原来页脚还挤着两行权限开关与一行安全警告（整段 138 高），把脚本列表压到只剩两三行；
     * 权限是脚本的属性、警告是权限的说明，都搬进滚动区跟脚本放在一起，页脚只留动作。</p>
     */
    private static final double LX_FOOTER_H = 44.0;
    private static final double LX_CARD_H = 50.0;
    private static final double LX_ROW_H = LX_CARD_H + 7.0;
    private static final double LX_DISC = 36.0;
    private static final double LX_TEXT_LEFT = 12.0 + LX_DISC + 11.0;
    /** 行右端留给「使用中」胶囊与删除键的宽度，长脚本名必须在这之前收住。 */
    private static final double LX_RESERVE = 112.0;
    private static final double LX_RUNTIME_CARD = 82.0;
    private static final double LX_RUNTIME_ROW = LX_RUNTIME_CARD + 7.0;
    /** 权限开关行的高（挂进滚动区之后与脚本行同一条 feed）。 */
    private static final double LX_PERM_ROW = 34.0;
    /** 运行状态卡上摊开几行 console。三行刚好放得下一条堆栈的头尾。 */
    private static final int LX_LOG_LINES = 3;

    private static final int PAGE_OVERVIEW = 0;
    private static final int PAGE_GD = 1;
    private static final int PAGE_LX = 2;
    private static final int PAGE_YOUTUBE_PROXY = 3;
    private static final int PAGE_YOUTUBE_LOGIN = 4;
    private static final int PAGE_SPOTIFY_LOGIN = 5;

    /** Cookie 校验要联网（最坏 25 秒），期间把按钮钉成「正在验证…」，不让人连点。 */
    private boolean youtubeLoginBusy;
    private boolean browserPending;

    /** OAuth 有一次浏览器往返（可能几分钟），期间登录态由 SpotifyOAuthFlow 的阶段接管。 */
    private boolean spotifyLoginBusy;

    /** 网址导入弹窗的开合。组件随页面重建，开合状态由它独立保管。 */
    private boolean lxUrlDialogOpen;
    /** 弹窗里的半成品网址：误触关闭后重开还在，提交成功才清。 */
    private String lxUrlDraft = "";
    /** 弹窗内那行提示：空串表示没有要专门说的话（此时显示默认说明）。 */
    private String lxUrlDialogStatus = "";
    /** 上面那行是不是坏消息（坏消息用红色与关闭图标）。 */
    private boolean lxUrlDialogBad;
    /** 二级弹窗的入场进度：遮罩暗下去、卡片从下方落上来都读它。 */
    private double lxUrlReveal;
    /** 弹窗组件：开合就是切 hidden，页面重建时由 {@link #buildLxUrlDialog()} 重新构建。 */
    private RectWidget lxUrlMask;
    private RoundedRectWidget lxUrlCard;
    private TextFieldWidget lxUrlField;

    /**
     * 当前在哪一页。
     *
     * <p>原来是一个 {@code choosingGdPlatform} 布尔值；加进自定义源之后就有三页了，
     * 再叠一个布尔值会让「两个都为 false 才是总览」这种隐式约定散落在返回键和 ESC 两处。</p>
     */
    private int page = PAGE_OVERVIEW;
    /** 建这一页时的脚本列表版本号。只有导入 / 删除会让它落后（那时行数变了，必须重建）。 */
    private int lxRevision = -1;
    private int summaryRevision = -1;
    private int scriptCount;
    private String statusText = "选一个平台后即可直接搜索与播放该平台的曲目";
    /**
     * 状态行的语气：0 说明、1 成功、2 失败。
     *
     * <p>存语气而不是直接存颜色：说明态的颜色要跟着主题走（原来写死 {@code 0xAEB5C4}，
     * 浅色主题下这行字几乎看不见），而图标也得按语气挑，拿颜色反推会在主题切换后错配。</p>
     */
    private int statusTone;

    static final List<MusicPlatform> OFFICIAL = List.of(
            MusicPlatform.NETEASE, MusicPlatform.QQ, MusicPlatform.BODIAN,
            MusicPlatform.KUGOU, MusicPlatform.YOUTUBE, MusicPlatform.BILIBILI,
            MusicPlatform.QISHUI, MusicPlatform.SPOTIFY, MusicPlatform.APPLE);
    private static final double RAIL = 190;
    private static final double GRID_WIDTH = 274;
    private static final double GRID_ROW = 78;
    private static final double TOP = 38;
    private static final double OVERVIEW_HEIGHT = 300;
    private static final double ACTION_ROW = 28;
    private static final double PAIR_WIDTH = 282;
    private static final int PAGE_ACCOUNT = 6;

    // 每个入口保留自己的平台列表。详情页替换时，列表的滚动、悬停和选中动画继续运行。
    private final class Section {
        MusicPlatform selected;
        Panel rail;
        boolean lx;
        boolean drill;
        boolean entering = true;
    }

    private final Section accounts = new Section();
    private final Section sources = new Section();
    private Section section;
    private final ExponentialFollow tabPosition = new ExponentialFollow(0);
    private Runnable previous;
    private boolean fromSource;
    private MusicPlatform returnPlatform;
    private long generation;
    private long successAt;

    protected abstract void leaveAccountPage();
    protected abstract void showDetail(MusicPlatform platform);
    protected abstract void accountAvatar(Card card, MusicPlatform platform, double size, boolean landing);
    protected abstract boolean hasMembership(MusicPlatform platform);
    protected abstract void savedAccounts(MusicPlatform platform);
    protected abstract boolean needsLogin(MusicPlatform platform);

    @Override
    public void onInit() {
        openCenter(false);
    }

    public final void openCenter(boolean music) {
        MusicPlatform current = MusicServices.getCurrentPlatform();
        accounts.selected = OFFICIAL.contains(current) ? current : MusicPlatform.NETEASE;
        sources.selected = isGdActive() ? MusicPlatform.GD : accounts.selected;
        section = music ? sources : accounts;
        tabPosition.jump(music ? 1 : 0);
        showOverview();
    }

    public final void openPlatform(MusicPlatform platform) {
        if (!OFFICIAL.contains(platform)) return;
        returnPlatform = null;
        fromSource = section == sources;
        section = accounts;
        section.selected = platform;
        section.drill = true;
        leaveAccountPage();
        page = PAGE_ACCOUNT;
        switch (platform) {
            case YOUTUBE -> showYouTubeLogin();
            case SPOTIFY -> showSpotifyLogin();
            default -> showDetail(platform);
        }
    }

    private boolean split() {
        double detailWidth = section == accounts ? 244 : PAIR_WIDTH;
        return getWidth() >= railWidth() + (page == PAGE_OVERVIEW ? detailWidth : 424) + 24;
    }

    private double railWidth() {
        return section == accounts ? GRID_WIDTH : RAIL;
    }

    private int accountSurface() {
        int foreground = primary();
        int tone = ((foreground >> 16) & 255) + ((foreground >> 8) & 255) * 2 + (foreground & 255);
        return tone > 510 ? 0x191A20 : 0xF7F8FC;
    }

    private void changeSection(Section next) {
        if (next == section || closing || lxUrlDialogOpen) return;
        returnPlatform = null;
        fromSource = false;
        section = next;
        showOverview();
    }

    public final void handleEscape() {
        if (closing) return;
        if (lxUrlDialogOpen) closeLxUrlDialog();
        else if (previous != null) previous.run();
        else if (!split() && section.drill) {
            section.drill = false;
            back(this::showOverview).run();
        } else dispose();
    }

    @Override
    protected RoundedButtonWidget backButton(Panel dialog, Runnable action) {
        previous = action;
        return super.backButton(dialog, action);
    }

    @Override
    protected void beginPage() {
        if (section.rail != null) section.entering = false;
        generation++;
        successAt = 0;
        previous = null;
        super.beginPage();
    }

    protected final void showOverview() {
        leaveAccountPage();
        if (section == sources && returnPlatform != null) {
            section.selected = returnPlatform;
            section.lx = false;
        }
        returnPlatform = null;
        if (fromSource) {
            section = sources;
            fromSource = false;
        }
        page = PAGE_OVERVIEW;
        beginPage();
        Panel detail = sheet(section == accounts ? 268 : 302, () -> OVERVIEW_HEIGHT);
        if (section.lx) {
            overviewLink(detail, "LX 自定义解析", this::buildLxSummary, this::showLxSources);
        } else if (section.selected == MusicPlatform.GD) {
            overviewLink(detail, "GD 音乐台", this::buildGdSummary, this::showGdPlatforms);
        } else {
            platformSummary(detail, section.selected);
        }
    }

    @Override
    protected Panel sheet(double preferredWidth, DoubleSupplier preferredHeight) {
        Section owner = section;
        double railSize = railWidth();
        Panel frame = super.sheet(railSize + preferredWidth, () -> TOP + Math.max(OVERVIEW_HEIGHT,
                preferredHeight.getAsDouble()), () -> owner == accounts ? accountSurface()
                : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER));
        Panel header = new Panel();
        frame.addChild(header);
        tabs(header);
        if (owner.rail == null) buildRail(owner);
        Panel rail = owner.rail;
        Panel detail = new Panel();
        RoundedRectWidget seam = new RoundedRectWidget();
        frame.addChild(rail, seam, detail);
        seam.setClickable(false).setBeforeRenderCallback(() -> {
            seam.setHidden(!split());
            seam.setBounds(railSize, TOP + 15, 1, Math.max(1, frame.getHeight() - TOP - 30));
            seam.setColor(primary());
            seam.setFillAlpha(.075f);
        });
        header.setBeforeRenderCallback(() -> {
            header.setBounds(frame.getWidth(), TOP);
            boolean wide = split();
            boolean root = page == PAGE_OVERVIEW && !owner.drill;
            rail.setHidden(!wide && !root);
            detail.setHidden(!wide && root);
            double left = wide ? railSize : 0;
            double height = Math.max(1, frame.getHeight() - TOP);
            rail.setBounds(0, TOP, wide ? railSize : frame.getWidth(), height);
            detail.setBounds(left, TOP, Math.max(1, frame.getWidth() - left), height);
        });
        divider(frame, () -> TOP - 1);
        return detail;
    }

    private void tabs(Panel header) {
        RoundedRectWidget indicator = new RoundedRectWidget();
        header.addChild(indicator);
        indicator.setClickable(false).setRadius(10).setBeforeRenderCallback(() -> {
            double position = tabPosition.update(section == sources ? 1 : 0, 52 / SheetClock.speed(),
                    SPlayerStyle.frameNanos());
            double width = tabWidth(header);
            indicator.setBounds(24 + position * width, TOP - 3, width - 20, 2);
            indicator.setColor(accent());
            indicator.setFillAlpha(1f);
        });
        tab(header, accounts, PartyIcons.PERSON, "账号管理", 0);
        tab(header, sources, PartyIcons.NOTE, "音源选择", 1);
        RoundedButtonWidget close = action(header, () -> PartyIcons.CLOSE, () -> "", FontManager.pf12,
                this::secondary, this::dispose);
        close.setBeforeRenderCallback(() -> {
            close.setBounds(header.getWidth() - 36, 7, 24, 24);
            close.setRadius(13);
            close.setColor(primary());
            close.setFillAlpha(close.isHovering() ? .12f : .05f);
        });
    }

    private double tabWidth(Panel header) {
        return Math.min(78, Math.max(1, (header.getWidth() - 66) / 2));
    }

    private void tab(Panel header, Section target, String glyph, String title, int index) {
        RoundedButtonWidget tab = action(header, () -> glyph, () -> title, FontManager.pf16bold,
                () -> mix(accent(), primary(), Math.abs(tabPosition.value() - index)), () -> changeSection(target));
        tab.setBeforeRenderCallback(() -> {
            double width = tabWidth(header);
            tab.setBounds(14 + width * index, 6, width, 26);
            tab.setColor(primary());
            tab.setFillAlpha(tab.isHovering() ? .045f : 0f);
        });
    }

    private int primary() { return NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT); }
    private int secondary() { return NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT); }
    private int accent() { return NCMScreen.getColor(NCMScreen.ColorType.ACCENT); }

    private void caption(ScrollPanel list, String title) {
        line(strip(list, 20), () -> title, FontManager.pf16bold, 20, 10, 42, this::secondary);
    }

    private void buildRail(Section owner) {
        owner.rail = new Panel();
        ScrollPanel list = feed(body(owner.rail, () -> 0, () -> 8));
        if (owner == accounts) {
            Panel heading = strip(list, 41);
            line(heading, () -> "我的平台", FontManager.pf20bold, 20, 23, 95, this::primary);
            LabelWidget count = label(heading, this::accountCount, FontManager.pf14);
            count.setBeforeRenderCallback(() -> {
                count.setPosition(heading.getWidth() - 21 - count.getWidth(), inkTop(count, 23));
                count.setColor(secondary());
            });
            for (int first = 0; first < OFFICIAL.size(); first += 3) {
                Panel row = strip(list, GRID_ROW);
                for (int i = first; i < Math.min(first + 3, OFFICIAL.size()); i++) {
                    platformRow(owner, row, i, OFFICIAL.get(i));
                }
            }
            return;
        }
        caption(list, "音源与解析");
        int slot = 0;
        for (MusicPlatform platform : OFFICIAL) platformRow(owner, strip(list, 24), slot++, platform);
        divider(strip(list, 6), () -> 2.5);
        platformRow(owner, strip(list, 24), slot++, MusicPlatform.GD);
        platformRow(owner, strip(list, 24), slot, null);
        strip(list, 2);
    }

    private int lastOnline = -1;
    private String onlineCaption;

    private String accountCount() {
        int online = 0;
        for (int i = 0; i < OFFICIAL.size(); i++) {
            MusicPlatform platform = OFFICIAL.get(i);
            if (MusicServices.isLoggedIn(platform) && !needsLogin(platform)) online++;
        }
        if (online != lastOnline) {
            lastOnline = online;
            onlineCaption = "已登录  " + online + " / " + OFFICIAL.size();
        }
        return onlineCaption;
    }

    private void centered(AbstractWidget<?> host, Supplier<String> text, CFontRenderer font,
                          double y, IntSupplier color) {
        LabelWidget name = label(host, text, font);
        name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        name.setBeforeRenderCallback(() -> {
            name.setMaxWidth(Math.max(1, host.getWidth() - 8));
            name.setPosition(Math.max(4, (host.getWidth() - name.getWidth()) * .5), inkTop(name, y));
            name.setColor(color.getAsInt());
        });
    }

    private void accountTile(Card card, MusicPlatform platform, ExponentialFollow picked, boolean landing) {
        if (landing) hero(card);
        card.setRadius(11);
        stroke(card, 11, this::accent, () -> .85 * picked.value());
        brandMark(card, platform, 30, brandGlyph(platform), brandFont(platform),
                () -> card.getWidth() * .5, () -> 26, platform::getBrandColor);
        centered(card, () -> platform == MusicPlatform.YOUTUBE ? "YouTube" : platform.getDisplayName(),
                FontManager.pf16bold, 55, this::primary);
        RoundedRectWidget dot = new RoundedRectWidget();
        card.addChild(dot);
        dot.setClickable(false).setRadius(3).setBeforeRenderCallback(() -> {
            dot.setHidden(!needsLogin(platform) && !MusicServices.isLoggedIn(platform));
            dot.setBounds(card.getWidth() - 13, 8, 5, 5);
            dot.setColor(needsLogin(platform) ? WARN_COLOR : OK_COLOR);
        });
    }

    private void platformRow(Section owner, Panel row, int slot, MusicPlatform platform) {
        boolean music = owner == sources;
        boolean lx = platform == null;
        boolean gd = platform == MusicPlatform.GD;
        boolean official = !lx && !gd;
        BooleanSupplier selected = () -> lx ? owner.lx : !owner.lx && owner.selected == platform;
        BooleanSupplier active = () -> lx ? LxSourceService.isEnabled()
                : MusicServices.getCurrentPlatform() == platform;
        ExponentialFollow amount = new ExponentialFollow(selected.getAsBoolean() ? 1 : 0);
        Card card = new Card();
        row.addChild(card);
        card.outlined = false;
        card.setRadius(7);
        card.setShouldOverrideMouseCursor(true);
        card.setBeforeRenderCallback(() -> {
            card.reveal = owner.entering ? cardGate(slot) : 1;
            double picked = amount.update(selected.getAsBoolean() ? 1 : 0, 54 / SheetClock.speed(),
                    SPlayerStyle.frameNanos());
            if (music) {
                card.setBounds(10, 1 + 5 * (1 - card.reveal), Math.max(1, row.getWidth() - 20), row.getHeight() - 2);
                card.setColor(mix(primary(), accent(), picked));
                card.setFillAlpha((float) (.065 * card.hover + .14 * picked));
            } else {
                double step = Math.max(1, (row.getWidth() - 30) / 3);
                card.setBounds(19 + slot % 3 * step, 6 * (1 - card.reveal), Math.max(1, step - 8), GRID_ROW - 8);
                card.setColor(mix(primary(), accent(), picked));
                card.setFillAlpha((float) (.048 + .055 * card.hover + .075 * picked));
            }
            card.setAlpha((float) card.reveal);
        });
        card.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            if (page == PAGE_OVERVIEW && selected.getAsBoolean() && split() && official) return true;
            fromSource = false;
            returnPlatform = null;
            owner.lx = lx;
            if (!lx) owner.selected = platform;
            owner.drill = true;
            if (lx) showLxSources();
            else if (gd) showGdPlatforms();
            else showOverview();
            return true;
        });
        if (music && !lx && active.getAsBoolean()) hero(card);
        if (!music) {
            accountTile(card, platform, amount, selected.getAsBoolean());
            return;
        } else if (official || gd) cellDisc(card, platform, amount);
        else icon(card, PartyIcons.LINK, ICON_M, () -> 19, () -> card.getHeight() * .5, () -> LX_COLOR);
        double reserve = official ? 79 : 55;
        line(card, () -> gd ? "GD 音乐台" : lx ? "LX 自定义解析" : platform.getDisplayName(),
                FontManager.pf16bold, 34, 11, reserve, this::primary);
        if (gd || lx) {
            line(card, () -> lx ? (active.getAsBoolean() ? "已启用" : "未启用") : gdLabel(),
                    FontManager.pf16, 34, 16, reserve, this::secondary);
        }
        if (official) {
            RoundedButtonWidget use = action(card, null, () -> active.getAsBoolean() ? "使用中" : "使用",
                    FontManager.pf16, () -> active.getAsBoolean() ? accent() : mix(secondary(), primary(), card.hover),
                    () -> useSource(platform));
            use.setBeforeRenderCallback(() -> {
                use.setBounds(card.getWidth() - 42, 1, 38, 20);
                use.setColor(accent());
                use.setFillAlpha(use.isHovering() ? .12f : 0f);
            });
        } else {
            icon(card, PartyIcons.CHEVRON_RIGHT, ICON_S, () -> card.getWidth() - 14, () -> card.getHeight() * .5, this::secondary);
        }
    }

    private String identity(MusicPlatform platform) {
        if (needsLogin(platform)) return "登录已过期";
        if (!MusicServices.isLoggedIn(platform)) return "未登录";
        return "已登录 · " + MusicServices.getAccountName(platform);
    }

    private String gdLabel() {
        String key = GdStudioSourceSettings.getPlatform();
        return key.isEmpty() ? "选择子平台" : (isGdActive() ? "使用中 · " : "") + GdStudioMusicService.displayName(key);
    }

    private void useSource(MusicPlatform platform) {
        if (closing || section != sources || !OFFICIAL.contains(platform)) return;
        selectOfficial(platform);
        dispose();
    }

    static void selectOfficial(MusicPlatform platform) {
        if (!OFFICIAL.contains(platform) || MusicServices.getCurrentPlatform() == platform) return;
        MusicServices.setCurrentPlatform(platform);
        NCMScreen.getInstance().handleSourceChanged();
    }

    public final void openGdSelector() {
        section = sources;
        section.selected = MusicPlatform.GD;
        section.drill = true;
        showGdPlatforms();
    }

    private void line(AbstractWidget<?> host, Supplier<String> value, CFontRenderer font, double x, double y,
                      double reserve, IntSupplier color) {
        LabelWidget label = label(host, value, font);
        label.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        label.setBeforeRenderCallback(() -> {
            label.setMaxWidth(Math.max(1, host.getWidth() - reserve));
            label.setPosition(x, inkTop(label, y));
            label.setColor(color.getAsInt());
        });
    }

    private ScrollPanel summary(Panel detail, String title) {
        RoundedButtonWidget back = super.backButton(detail, () -> {
            section.drill = false;
            back(this::showOverview).run();
        });
        Panel heading = new Panel();
        detail.addChild(heading);
        heading.setBeforeRenderCallback(() -> {
            back.setHidden(split());
            heading.setMargin(split() ? 24 : 56, split() ? 0 : 12, 14, 0);
            heading.setAlpha((float) headerGate());
        });
        line(heading, () -> title, FontManager.pf20bold, 0, 16, 10, this::primary);
        return feed(body(detail, () -> split() ? 30 : 54, () -> 10));
    }

    private void overviewLink(Panel detail, String title, Supplier<String> text, Runnable open) {
        ScrollPanel list = summary(detail, title);
        Panel row = strip(list, 46);
        line(row, text, FontManager.pf16, 24, 18, 48, this::secondary);
        option(list, 0, PartyIcons.LINK, () -> section.lx ? "管理解析脚本" : "选择子平台", open, true);
        if (!section.lx) playbackOptions(list);
        else settingsRow(strip(list, 98));
    }

    private void platformSummary(Panel detail, MusicPlatform platform) {
        if (section == accounts) {
            accountSummary(detail, platform);
            return;
        }
        ScrollPanel list = summary(detail, "内容来源");
        Card plate = plain(card(strip(list, 62), 0, () -> 2, () -> 58,
                () -> mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND), platform.getBrandColor(), .09)));
        accountAvatar(plate, platform, 36, false);
        line(plate, platform::getDisplayName, FontManager.pf18bold, 56, 14, 94, this::primary);
        line(plate, () -> identity(platform), FontManager.pf16, 56, 29, 94, this::primary);
        line(plate, () -> hasMembership(platform) ? "会员 · " + loginMethod(platform) : loginMethod(platform),
                FontManager.pf16, 56, 44, 94, this::secondary);
        checkBadge(plate, () -> MusicServices.getCurrentPlatform() == platform,
                this::accent, () -> plate.getWidth() - 24);
        Panel note = strip(list, 23);
        if (platform == MusicPlatform.QISHUI) {
            RoundedRectWidget dot = new RoundedRectWidget();
            note.addChild(dot);
            dot.setClickable(false).setRadius(3).setBeforeRenderCallback(() -> {
                dot.setBounds(24, 9, 6, 6);
                dot.setColor(qishuiBackendStatusColor());
            });
        }
        line(note, () -> needsLogin(platform) ? "登录已过期，请重新验证账号"
                : MusicServices.isLoggedIn(platform) && platform != MusicPlatform.QISHUI
                ? "切换来源会保留当前搜索关键词"
                : accountLine(platform), FontManager.pf16,
                platform == MusicPlatform.QISHUI ? 36 : 24, 12, 60, this::secondary);
        Panel actions = strip(list, () -> list.getWidth() < PAIR_WIDTH ? 2 * ACTION_ROW : ACTION_ROW);
        option(actions, 0, 1, PartyIcons.NOTE, () -> MusicServices.getCurrentPlatform() == platform
                ? "返回播放器" : "使用 " + platform.getDisplayName(), () -> useSource(platform), true);
        option(actions, 1, 2, PartyIcons.PERSON, () -> accountAction(platform),
                () -> openPlatform(platform), false);
        if (platform == MusicPlatform.YOUTUBE) {
            option(list, 4, PartyIcons.LINK, () -> YouTubeProxySettings.isEnabled()
                    ? "网络代理 · 已启用" : "网络代理 · 未启用", this::showYouTubeProxySettings, false);
        }
        Panel tools = strip(list, () -> list.getWidth() < PAIR_WIDTH ? 2 * ACTION_ROW : ACTION_ROW);
        option(tools, 0, 4, PartyIcons.EXPLORE, () -> "GD · " + gdLabel(), () -> {
            returnPlatform = platform;
            section.selected = MusicPlatform.GD;
            section.lx = false;
            showGdPlatforms();
        }, false);
        lxOption(tools, 1);
        playbackSettings(list);
    }

    private String accountAction(MusicPlatform platform) {
        if (needsLogin(platform)) return "重新登录";
        return MusicServices.isLoggedIn(platform) ? "管理账号" : "登录 " + platform.getDisplayName();
    }

    private void accountSummary(Panel detail, MusicPlatform platform) {
        ScrollPanel list = summary(detail, "账号概览");
        Panel profile = strip(list, 144);
        for (int size : new int[]{86, 68}) {
            RoundedRectWidget ring = new RoundedRectWidget();
            profile.addChild(ring);
            ring.setClickable(false).setRadius(size * .5).setBeforeRenderCallback(() -> {
                ring.setBounds((profile.getWidth() - size) * .5, 53 - size * .5, size, size);
                ring.setColor(platform.getBrandColor());
                ring.setFillAlpha(size == 86 ? .065f : .12f);
            });
        }
        Panel guest = veil(profile, () -> MusicServices.isLoggedIn(platform) ? 0 : 1);
        brandMark(guest, platform, 46, brandGlyph(platform), brandFont(platform),
                () -> profile.getWidth() * .5, () -> 53, platform::getBrandColor);
        Panel member = veil(profile, () -> MusicServices.isLoggedIn(platform) ? 1 : 0);
        Card avatar = new Card();
        member.addChild(avatar);
        avatar.outlined = false;
        avatar.setClickable(false).setBeforeRenderCallback(() -> {
            avatar.setBounds((profile.getWidth() - 80) * .5, 29, 80, 48);
            avatar.setFillAlpha(0);
        });
        accountAvatar(avatar, platform, 48, false);
        centered(profile, () -> MusicServices.isLoggedIn(platform) ? MusicServices.getAccountName(platform)
                : platform.getDisplayName(), FontManager.pf25bold, 109, this::primary);
        centered(profile, () -> needsLogin(platform) ? "登录已过期，请重新验证" :
                MusicServices.isLoggedIn(platform) ? platform.getDisplayName() + (hasMembership(platform) ? " · 会员" : " · 已登录")
                : loginMethod(platform), FontManager.pf16, 129, () -> needsLogin(platform) ? WARN_COLOR : secondary());
        accountButton(list, () -> accountAction(platform), true, () -> openPlatform(platform));
        if (platform == MusicPlatform.NETEASE || platform == MusicPlatform.BODIAN || platform == MusicPlatform.QISHUI) {
            accountButton(list, () -> "添加或切换账号", false, () -> {
                page = PAGE_ACCOUNT;
                savedAccounts(platform);
            });
        } else if (platform == MusicPlatform.YOUTUBE) {
            accountButton(list, () -> YouTubeProxySettings.isEnabled() ? "网络代理 · 已启用" : "网络代理 · 未启用",
                    false, this::showYouTubeProxySettings);
        }
        if (platform == MusicPlatform.QISHUI) {
            centered(strip(list, 22), () -> accountLine(platform), FontManager.pf14, 11, this::qishuiBackendStatusColor);
        }
    }

    private void accountButton(ScrollPanel list, Supplier<String> text, boolean main, Runnable click) {
        Panel row = strip(list, 39);
        RoundedButtonWidget button = action(row, null, text, FontManager.pf18bold,
                () -> main ? accountSurface() : primary(), click);
        button.setBeforeRenderCallback(() -> {
            double w = Math.max(1, Math.min(200, row.getWidth() - 32));
            button.setBounds((row.getWidth() - w) * .5, 4, w, 31);
            button.setRadius(16);
            button.setColor(main ? mix(accent(), primary(), button.isHovering() ? .32 : .14) : primary());
            button.setFillAlpha(main ? 1f : button.isHovering() ? .13f : .065f);
        });
    }

    private String loginMethod(MusicPlatform platform) {
        return switch (platform) {
            case YOUTUBE -> "浏览器登录 / Cookie 导入";
            case SPOTIFY -> "浏览器授权";
            case APPLE -> "导入 cookies.txt";
            case KUGOU -> "标准版 / 概念版 · 扫码或 Token";
            case QQ -> "QQ / 微信扫码";
            case NETEASE -> "扫码 / Cookie 导入";
            case QISHUI -> "扫码工具 / Cookie 导入";
            default -> "使用手机 App 扫码";
        };
    }

    private void playbackOptions(ScrollPanel list) {
        playbackSettings(list);
        lxOption(strip(list, ACTION_ROW), -1);
    }

    private void playbackSettings(ScrollPanel list) {
        caption(list, "播放解析 · 独立于内容来源");
        settingsRow(strip(list, 70));
    }

    private void lxOption(Panel row, int column) {
        option(row, column, 5, PartyIcons.LINK, () -> LxSourceService.isEnabled()
                ? "LX 解析 · 已启用" : "LX 解析 · 未启用", () -> {
            returnPlatform = section.selected;
            section.lx = true;
            showLxSources();
        }, false);
    }

    private void option(ScrollPanel list, int slot, String glyph, Supplier<String> text, Runnable click, boolean main) {
        option(strip(list, ACTION_ROW), -1, slot, glyph, text, click, main);
    }

    private void option(Panel row, int column, int slot, String glyph, Supplier<String> text, Runnable click, boolean main) {
        RoundedButtonWidget button = action(row, () -> glyph, text, FontManager.pf16bold,
                () -> main ? 0xFFFFFF : primary(), click);
        button.setRadius(8);
        button.setBeforeRenderCallback(() -> {
            double reveal = cardGate(slot);
            boolean paired = column >= 0 && row.getHeight() <= ACTION_ROW;
            double width = paired ? (row.getWidth() - 52) / 2 : row.getWidth() - 46;
            double x = paired && column == 1 ? 23 + width + 6 : 23;
            double y = !paired && column == 1 ? ACTION_ROW + 2 : 2;
            button.setBounds(x, y + 5 * (1 - reveal), Math.max(1, width), ACTION_ROW - 4);
            button.setAlpha((float) reveal);
            button.setColor(main ? mix(accent(), 0xFFFFFF, button.isHovering() ? .12 : 0) : primary());
            button.setFillAlpha(main ? 1f : button.isHovering() ? .12f : .06f);
        });
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (!closing && successAt != 0 && System.nanoTime() - successAt >= 0) {
            back(this::showOverview).run();
        }
        if (!closing && page == PAGE_LX) {
            LxSourceService.pollUpdateAlert();
            // 行数变了就重建。放在这里是安全的：renderWidget 先调 onRender，之后才遍历子组件，
            // 此时清空子组件列表不会撞上遍历（与 FontPickerOverlay 同一处理）。
            if (lxRevision != LxSourceService.getRevision()) {
                showLxSources();
            }
        }
        // 弹窗的入场只有一条补间：挂在 onRender 而不是某个组件的回调里，同一帧所有组件读到同一个数。
        if (lxUrlDialogOpen) {
            lxUrlReveal = Interpolations.interpolate(lxUrlReveal, 1.0, .22f);
        }
        super.onRender(mouseX, mouseY);
        if (pageFade >= .999) section.entering = false;
    }

    private void cellDisc(final Card card, final MusicPlatform platform,
                          final ExponentialFollow pickedProgress) {
        final IntSupplier accent = platform::getBrandColor;
        brandMark(card, platform, 16,
                brandGlyph(platform), brandFont(platform),
                () -> CELL_TEXT_LEFT + CELL_DISC * .5, () -> card.getHeight() * .5,
                () -> mix(accent.getAsInt(), 0xFFFFFF, pickedProgress.value()));
    }

    /** 品牌字形的兜底字形（矢量画不出来时用）。配对关系与品牌盘一致。 */
    protected static String brandGlyph(final MusicPlatform platform) {
        return switch (platform) {
            case GD -> "GD";
            case KUGOU -> MusicBrandIcons.KUGOU_MONOGRAM;
            case QQ -> MusicBrandIcons.QQ_MUSIC;
            case YOUTUBE -> MusicBrandIcons.YOUTUBE;
            case BILIBILI -> MusicBrandIcons.BILIBILI_MONOGRAM;
            case QISHUI -> MusicBrandIcons.QISHUI_MONOGRAM;
            case SPOTIFY -> MusicBrandIcons.SPOTIFY_MONOGRAM;
            case APPLE -> MusicBrandIcons.APPLE_MONOGRAM;
            case BODIAN -> "点";
            default -> MusicBrandIcons.NETEASE_CLOUD_MUSIC;
        };
    }

    /** 品牌字形的兜底字体。酷狗/哔哩/汽水/Spotify/Apple 用正文字体画一枚字符字标。 */
    protected static CFontRenderer brandFont(final MusicPlatform platform) {
        return switch (platform) {
            case GD -> FontManager.pf12bold;
            case KUGOU, BILIBILI, QISHUI, SPOTIFY, APPLE, BODIAN -> FontManager.pf34bold;
            case YOUTUBE -> FontManager.youtubeIcon34;
            case QQ -> FontManager.qqMusicIcon68;
            default -> FontManager.musicBrand52;
        };
    }

    private void showYouTubeProxySettings() {
        page = PAGE_YOUTUBE_PROXY;
        beginPage();

        statusText = YouTubeProxySettings.describe();
        statusTone = YouTubeProxySettings.isEnabled() ? 1 : 0;

        final Panel dialog = sheet(476, () -> 300.0);
        subHeader(dialog, back(this::showOverview), () -> "YouTube · 网络代理",
                () -> "仅影响 YouTube 搜索、取流、音频下载与封面下载",
                MusicPlatform.YOUTUBE::getBrandColor);
        tip(dialog, this::statusGlyph, () -> statusText, this::statusColor, () -> 60.0);

        final Panel body = body(dialog, () -> 88.0, () -> 54.0);
        final ScrollPanel feed = feed(body);
        sectionLabel(strip(feed, 20.0), "HTTP 代理", () -> 4.0,
                MusicPlatform.YOUTUBE::getBrandColor);
        youtubeProxyToggleRow(strip(feed, 48.0));
        sectionLabel(strip(feed, 24.0), "代理地址", () -> 8.0,
                () -> NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        final TextFieldWidget input = youtubeProxyInputRow(strip(feed, 46.0));

        youtubeProxyFooter(dialog, input);
    }

    /** 二级页：YouTube 登录（粘贴浏览器 Cookie）。 */
    private void showYouTubeLogin() {
        page = PAGE_YOUTUBE_LOGIN;
        beginPage();

        browserPending = YouTubeBrowserLogin.isBusy();
        youtubeLoginBusy = browserPending;
        statusText = YouTubeSessionStore.describe();
        statusTone = YouTubeSessionStore.isLoggedIn() ? 1 : 0;

        final Panel dialog = sheet(476, () -> 372.0);
        subHeader(dialog, back(this::showOverview), () -> "YouTube · 登录",
                () -> "浏览器登录后同步账号资料与私人歌单",
                MusicPlatform.YOUTUBE::getBrandColor);
        tip(dialog, this::statusGlyph, this::youtubeLiveStatus, this::youtubeLiveColor, () -> 60.0);

        final Panel body = body(dialog, () -> 88.0, () -> 54.0);
        final ScrollPanel feed = feed(body);
        youtubeBrowserLoginRow(strip(feed, 46.0));
        sectionLabel(strip(feed, 18.0), "Google 登录态仅存于专用资料；退出登录会清除", () -> 2.0,
                MusicPlatform.YOUTUBE::getBrandColor);
        sectionLabel(strip(feed, 20.0), "粘贴 Cookie", () -> 4.0,
                MusicPlatform.YOUTUBE::getBrandColor);
        final TextFieldWidget input = youtubeCookieInputRow(strip(feed, 46.0));
        youtubeLoginFooter(dialog, input);
    }

    private void youtubeBrowserLoginRow(final Panel row) {
        final RoundedButtonWidget login = action(row, () -> YouTubeBrowserLogin.isBusy()
                        ? PartyIcons.WARNING : PartyIcons.LINK,
                () -> YouTubeBrowserLogin.isBusy() ? "取消浏览器登录" : "使用浏览器登录 YouTube Music",
                FontManager.pf12bold, () -> 0xFFFFFF, () -> {
                    if (YouTubeBrowserLogin.isBusy()) {
                        YouTubeBrowserLogin.cancel();
                        browserPending = false;
                        youtubeLoginBusy = false;
                        statusText = YouTubeBrowserLogin.message();
                        statusTone = 0;
                    } else if (!youtubeLoginBusy && YouTubeBrowserLogin.begin()) {
                        browserPending = true;
                        youtubeLoginBusy = true;
                        statusTone = 3;
                    }
                });
        login.setBeforeRenderCallback(() -> {
            login.setBounds(Math.max(1, row.getWidth() - (PAD + CARD_INSET) * 2), 36);
            login.setPosition(PAD + CARD_INSET, 4.0);
            login.setColor(login.isHovering()
                    ? mix(MusicPlatform.YOUTUBE.getBrandColor(), 0xFFFFFF, .16)
                    : MusicPlatform.YOUTUBE.getBrandColor());
        });
    }

    protected final void loginComplete() {
        if (successAt == 0) successAt = System.nanoTime() + 650_000_000L;
    }

    private String youtubeLiveStatus() {
        YouTubeBrowserLogin.State flow = YouTubeBrowserLogin.state();
        if (YouTubeBrowserLogin.isBusy()) return YouTubeBrowserLogin.message();
        if (browserPending && flow == YouTubeBrowserLogin.State.DONE) {
            browserPending = false;
            statusText = YouTubeBrowserLogin.message();
            loginComplete();
            youtubeLoginBusy = false;
            statusTone = 1;
            return YouTubeBrowserLogin.message();
        }
        if (browserPending && flow == YouTubeBrowserLogin.State.FAILED) {
            browserPending = false;
            statusText = YouTubeBrowserLogin.message();
            youtubeLoginBusy = false;
            statusTone = 2;
            return YouTubeBrowserLogin.message();
        }
        return statusText;
    }

    private int youtubeLiveColor() {
        if (YouTubeBrowserLogin.isBusy() || statusTone == 0 || statusTone == 3) {
            return NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
        }
        return statusTone == 1 ? OK_COLOR : statusTone == 2 ? BAD_COLOR
                : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
    }

    /**
     * Cookie 输入行。
     *
     * <p>Cookie 是一整行上千个字符，所以按单行长文本用，并在旁边留一颗「填入剪贴板」——
     * 不然用户得在聊天框里选中上千字再粘贴。</p>
     */
    private TextFieldWidget youtubeCookieInputRow(final Panel row) {
        final RoundedRectWidget field = new RoundedRectWidget();
        row.addChild(field);
        field.setGlassRim(GlassLook.Surface.PLAYER);
        field.setClickable(false);
        field.setRadius(9);
        field.setBeforeRenderCallback(() -> {
            field.setBounds(Math.max(1, row.getWidth() - (PAD + CARD_INSET) * 2), 40);
            field.setPosition(PAD + CARD_INSET, 4.0);
            field.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
            field.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        final TextFieldWidget input = new TextFieldWidget(FontManager.pf12);
        row.addChild(input);
        input.setEnabled(true).setFocused(true);
        input.setPlaceholder("从已登录 music.youtube.com 的浏览器复制整串 Cookie");
        input.drawUnderline(false);
        input.setBeforeRenderCallback(() -> {
            input.setBounds(Math.max(1, field.getWidth() - 22), 24);
            input.setPosition(field.getRelativeX() + 11, field.getRelativeY() + 8);
            input.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            input.setDisabledTextColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        });
        stroke(field, 9.0, MusicPlatform.YOUTUBE::getBrandColor, () -> input.isFocused() ? .62 : 0.0);
        return input;
    }

    private void youtubeLoginFooter(final Panel dialog, final TextFieldWidget input) {
        final RoundedButtonWidget paste = action(dialog, () -> PartyIcons.LINK,
                () -> "填入剪贴板", FontManager.pf12bold,
                () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT), () -> {
                    String text = KeyboardUtils.getClipboardString();
                    if (text == null || text.trim().isEmpty()) {
                        statusText = "剪贴板是空的";
                        statusTone = 2;
                        return;
                    }
                    input.setText(text.trim());
                    statusText = "已填入剪贴板内容，再点「验证并登录」";
                    statusTone = 1;
                });
        paste.setBeforeRenderCallback(() -> {
            paste.setBounds(footerTripleWidth(dialog), 30);
            paste.setPosition(PAD + CARD_INSET, dialog.getHeight() - 46);
            paste.setColor(paste.isHovering()
                    ? NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER)
                    : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
        });

        final RoundedButtonWidget verify = action(dialog, () -> PartyIcons.CHECK,
                () -> youtubeLoginBusy
                        ? (YouTubeBrowserLogin.isBusy() ? "浏览器登录中…" : "正在验证…")
                        : "验证并登录", FontManager.pf12bold,
                () -> 0xFFFFFF, () -> submitYouTubeCookie(input));
        verify.setBeforeRenderCallback(() -> {
            verify.setBounds(footerTripleWidth(dialog), 30);
            verify.setPosition(PAD + CARD_INSET + footerTripleWidth(dialog) + 8.0, dialog.getHeight() - 46);
            verify.setColor(verify.isHovering()
                    ? mix(NCMScreen.getColor(NCMScreen.ColorType.ACCENT), 0xFFFFFF, .16)
                    : NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
        });

        final RoundedButtonWidget signOut = action(dialog, () -> PartyIcons.LOGOUT, () -> "退出登录",
                FontManager.pf12bold, () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT),
                () -> {
                    if (!YouTubeSessionStore.isLoggedIn()) {
                        statusText = "现在本来就是未登录状态";
                        statusTone = 0;
                        return;
                    }
                    // 走账号分派那一层，别在这里直接清文件：账号名与头像的缓存要一起失效。
                    MusicServices.logout(MusicPlatform.YOUTUBE);
                    statusText = YouTubeSessionStore.describe();
                    statusTone = 0;
                    input.setText("");
                });
        signOut.setBeforeRenderCallback(() -> {
            signOut.setBounds(footerTripleWidth(dialog), 30);
            signOut.setPosition(PAD + CARD_INSET + (footerTripleWidth(dialog) + 8.0) * 2, dialog.getHeight() - 46);
            signOut.setColor(signOut.isHovering()
                    ? NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER)
                    : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
        });
    }

    /**
     * 登录页页脚三键的等分宽度：三键 + 两道 8 间隙铺满内容区。
     *
     * <p>原来是 96/118/96 三段定宽链（行尾 349/371px），弹窗被视口夹窄后整条链画出弹窗右缘、
     * 「退出登录」点不到。改成按当帧宽等分，极窄时靠 {@code action()} 的文字截断兜底。</p>
     */
    private double footerTripleWidth(final Panel dialog) {
        return Math.max(64.0, (dialog.getWidth() - (PAD + CARD_INSET) * 2 - 16.0) / 3.0);
    }

    /**
     * 后台校验 Cookie。
     *
     * <p>必须开在后台线程：这一步要打一次账号接口，最坏 25 秒，放主线程等于把整个游戏冻住。
     * 回写状态再切回主线程做。</p>
     */
    private void submitYouTubeCookie(final TextFieldWidget input) {
        if (youtubeLoginBusy || successAt != 0) return;
        final String cookie = input.getText() == null ? "" : input.getText().trim();
        if (cookie.isEmpty()) {
            statusText = "请先粘贴 Cookie";
            statusTone = 2;
            return;
        }
        youtubeLoginBusy = true;
        final long ticket = generation;
        statusText = "正在验证 Cookie…";
        statusTone = 3;
        MultiThreadingUtil.runAsync(() -> {
            final YouTubeMusicService.LoginResult result;
            try {
                result = YouTubeMusicService.loginWithCookie(cookie);
            } catch (Throwable throwable) {
                final String message = throwable.getMessage() == null
                        ? throwable.getClass().getSimpleName() : throwable.getMessage();
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (closing || generation != ticket) return;
                    youtubeLoginBusy = false;
                    statusText = "Cookie 登录失败：" + message;
                    statusTone = 2;
                });
                return;
            }
            MultiThreadingUtil.runOnMainThread(() -> {
                if (closing || generation != ticket) return;
                youtubeLoginBusy = false;
                if (result.ok) loginComplete();
                statusText = result.ok ? "已登录：" + result.accountName : result.message;
                statusTone = result.ok ? 1 : 2;
            });
        });
    }

    // ── Spotify 登录（自备 Client ID + OAuth PKCE） ───────────────────────────

    /**
     * 二级页：Spotify 登录。
     *
     * <p>与 YouTube 的粘贴 Cookie 同一版式，但两步走：先存 Client ID，再开浏览器授权。
     * 状态行是<b>活的</b> —— OAuth 的等待/换token 阶段由 {@link SpotifyOAuthFlow} 的事件推进，
     * 直接读它而不是抄一份快照，回调落地后页面自己翻成「已登录」。</p>
     */
    private void showSpotifyLogin() {
        page = PAGE_SPOTIFY_LOGIN;
        beginPage();

        // busy 标记按流程当前阶段复位：上次开着页面时流程被看门狗/取消收掉的，
        // 这里不复位的话「打开浏览器授权」会永远停在「等待授权…」。
        SpotifyOAuthFlow.Status flow = SpotifyOAuthFlow.currentStatus();
        spotifyLoginBusy = flow == SpotifyOAuthFlow.Status.WAITING_BROWSER
                || flow == SpotifyOAuthFlow.Status.EXCHANGING;

        statusText = SpotifyMusicService.describeStatus();
        statusTone = SpotifyMusicService.isLoggedIn() ? 1 : 0;

        final Panel dialog = sheet(476, () -> 356.0);
        subHeader(dialog, back(this::showOverview), () -> "Spotify · 登录",
                () -> "自备 Client ID · 播放始终由跨平台换源匹配",
                MusicPlatform.SPOTIFY::getBrandColor);
        tip(dialog, this::spotifyStatusGlyph, this::spotifyLiveStatus, this::spotifyLiveColor, () -> 60.0);

        final Panel body = body(dialog, () -> 88.0, () -> 54.0);
        final ScrollPanel feed = feed(body);
        sectionLabel(strip(feed, 20.0), "Client ID", () -> 4.0,
                MusicPlatform.SPOTIFY::getBrandColor);
        final TextFieldWidget input = spotifyClientIdInputRow(strip(feed, 46.0));
        spotifyStepsCard(strip(feed, 96.0));
        spotifyLoginFooter(dialog, input);
    }

    /** Client ID 输入行。预填已保存的值，用户换号时看得见自己粘过什么。 */
    private TextFieldWidget spotifyClientIdInputRow(final Panel row) {
        final RoundedRectWidget field = new RoundedRectWidget();
        row.addChild(field);
        field.setGlassRim(GlassLook.Surface.PLAYER);
        field.setClickable(false);
        field.setRadius(9);
        field.setBeforeRenderCallback(() -> {
            field.setBounds(Math.max(1, row.getWidth() - (PAD + CARD_INSET) * 2), 40);
            field.setPosition(PAD + CARD_INSET, 4.0);
            field.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
            field.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        final TextFieldWidget input = new TextFieldWidget(FontManager.pf12);
        row.addChild(input);
        input.setEnabled(true).setFocused(true);
        input.setPlaceholder("粘贴你的 Spotify Client ID（约 32 位字母数字）");
        String saved = SpotifyConfigStore.clientId();
        if (!saved.isEmpty()) input.setText(saved);
        input.drawUnderline(false);
        input.setBeforeRenderCallback(() -> {
            input.setBounds(Math.max(1, field.getWidth() - 22), 24);
            input.setPosition(field.getRelativeX() + 11, field.getRelativeY() + 8);
            input.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            input.setDisabledTextColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        });
        stroke(field, 9.0, MusicPlatform.SPOTIFY::getBrandColor, () -> input.isFocused() ? .62 : 0.0);
        return input;
    }

    /** 三行前置步骤说明。放卡片里而不是塞进 tip：步骤值得一块安静的底。 */
    private void spotifyStepsCard(final Panel row) {
        final RoundedRectWidget surface = new RoundedRectWidget();
        row.addChild(surface);
        surface.setGlassRim(GlassLook.Surface.PLAYER);
        surface.setClickable(false);
        surface.setRadius(11);
        surface.setBeforeRenderCallback(() -> {
            surface.setBounds(Math.max(1, row.getWidth() - (PAD + CARD_INSET) * 2), 90);
            surface.setPosition(PAD + CARD_INSET, 4.0);
            surface.setColor(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
            surface.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });
        String[][] steps = {
                {"①", "developer.spotify.com/dashboard 建应用：勾选 Web API，Redirect URI 填 "
                        + SpotifyConfigStore.REDIRECT_URI},
                {"②", "粘贴 Client ID 并保存，再点「打开浏览器授权」（应用所有者需要 Premium）"},
                {"③", "点播由换源在网易云 / QQ / 酷狗等平台找同名同歌手版本；侧栏「设备控制」"
                        + "可接管你的 Spotify 播放（Premium 账号）"},
        };
        for (int index = 0; index < steps.length; index++) {
            final LabelWidget label = label(surface, steps[index][1], FontManager.pf12);
            final double rowTop = 12.0 + index * 26.0;
            label.setBeforeRenderCallback(() -> {
                label.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
                label.setMaxWidth(Math.max(1, surface.getWidth() - 26));
                label.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
                label.setPosition(14, rowTop);
            });
        }
    }

    private void spotifyLoginFooter(final Panel dialog, final TextFieldWidget input) {
        final RoundedButtonWidget save = action(dialog, () -> PartyIcons.CHECK,
                () -> "保存 Client ID", FontManager.pf12bold,
                () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT),
                () -> submitSpotifyClientId(input));
        save.setBeforeRenderCallback(() -> {
            save.setBounds(footerTripleWidth(dialog), 30);
            save.setPosition(PAD + CARD_INSET, dialog.getHeight() - 46);
            save.setColor(save.isHovering()
                    ? mix(NCMScreen.getColor(NCMScreen.ColorType.ACCENT), 0xFFFFFF, .16)
                    : NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
        });

        final RoundedButtonWidget authorize = action(dialog, () -> PartyIcons.LINK,
                () -> spotifyLoginBusy ? "等待授权…" : "打开浏览器授权", FontManager.pf12bold,
                () -> 0xFFFFFF, () -> startSpotifyAuthorize());
        authorize.setBeforeRenderCallback(() -> {
            authorize.setBounds(footerTripleWidth(dialog), 30);
            authorize.setPosition(PAD + CARD_INSET + footerTripleWidth(dialog) + 8.0, dialog.getHeight() - 46);
            authorize.setColor(authorize.isHovering()
                    ? mix(NCMScreen.getColor(NCMScreen.ColorType.ACCENT), 0xFFFFFF, .16)
                    : NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
        });

        final RoundedButtonWidget signOut = action(dialog, () -> PartyIcons.LOGOUT, () -> "退出登录",
                FontManager.pf12bold, () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT),
                () -> {
                    if (!SpotifyMusicService.isLoggedIn()) {
                        statusText = "现在本来就是未登录状态";
                        statusTone = 0;
                        return;
                    }
                    // 走账号分派那一层：与 YouTube 相同，登出只清 Spotify 自己的凭据文件。
                    MusicServices.logout(MusicPlatform.SPOTIFY);
                    SpotifyOAuthFlow.cancel();
                    statusText = SpotifyMusicService.describeStatus();
                    statusTone = 0;
                });
        signOut.setBeforeRenderCallback(() -> {
            signOut.setBounds(footerTripleWidth(dialog), 30);
            signOut.setPosition(PAD + CARD_INSET + (footerTripleWidth(dialog) + 8.0) * 2, dialog.getHeight() - 46);
            signOut.setColor(signOut.isHovering()
                    ? NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER)
                    : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
        });
    }

    /** 保存 Client ID。纯本地校验（形状），不联网 —— 联网的失败留给授权那一步去说。 */
    private void submitSpotifyClientId(final TextFieldWidget input) {
        String clientId = input.getText() == null ? "" : input.getText().trim();
        if (clientId.isEmpty()) {
            statusText = "请先粘贴 Client ID";
            statusTone = 2;
            return;
        }
        if (SpotifyConfigStore.saveClientId(clientId)) {
            statusText = "已保存 Client ID，现在可以打开浏览器授权";
            statusTone = 1;
        } else {
            statusText = "Client ID 形状不对：应是一串约 32 位的字母数字（在开发者后台的应用页里）";
            statusTone = 2;
        }
    }

    /**
     * 起回调服务并拉起浏览器。全程无网络请求（授权页是 Spotify 的），快到可以直接在点击线程做。
     * 浏览器打不开时把 URL 塞进剪贴板 —— 手动粘贴到浏览器照样能完成授权。
     */
    private void startSpotifyAuthorize() {
        if (spotifyLoginBusy || successAt != 0) return;
        if (!SpotifyMusicService.isConfigured()) {
            statusText = "先粘贴并保存 Client ID，再打开授权";
            statusTone = 2;
            return;
        }
        try {
            final String url = SpotifyOAuthFlow.beginLogin();
            spotifyLoginBusy = true;
            if (com.muoniumplayer.core.utils.other.BrowserUtils.open(url)) {
                statusText = "浏览器已打开：登录 Spotify 并点同意授权，完成后自动回到游戏";
                statusTone = 3;
                return;
            }
            KeyboardUtils.setClipboardString(url);
            statusText = "浏览器打不开：授权链接已复制到剪贴板，手动粘贴到浏览器打开即可";
            statusTone = 2;
        } catch (Throwable throwable) {
            SpotifyOAuthFlow.cancel();
            spotifyLoginBusy = false;
            statusText = "起不了回调服务（端口 " + SpotifyOAuthFlow.callbackPort() + " 被占用？）："
                    + throwable.getMessage();
            statusTone = 2;
        }
    }

    /**
     * 活状态行：OAuth 进行中直接读流程阶段，其余时候显示最近一次操作的反馈。
     * DONE 不落缓存 —— 授权在页面开着的时候完成时，这里要立刻翻成「已登录」。
     */
    private String spotifyLiveStatus() {
        SpotifyOAuthFlow.Status flow = SpotifyOAuthFlow.currentStatus();
        if (flow == SpotifyOAuthFlow.Status.WAITING_BROWSER) {
            return "等待浏览器授权…完成后自动回到游戏（五分钟内有效）";
        }
        if (flow == SpotifyOAuthFlow.Status.EXCHANGING) {
            return "已收到授权回调，正在换取 token…";
        }
        if (flow == SpotifyOAuthFlow.Status.DONE) {
            if (spotifyLoginBusy) {
                spotifyLoginBusy = false;
                loginComplete();
                statusText = SpotifyMusicService.describeStatus();
                statusTone = 1;
            }
            return statusText;
        }
        if (spotifyLoginBusy && flow == SpotifyOAuthFlow.Status.FAILED) {
            spotifyLoginBusy = false;
            statusTone = 2;
            statusText = "授权失败：" + SpotifyOAuthFlow.statusMessage();
        }
        return statusText;
    }

    private int spotifyLiveColor() {
        SpotifyOAuthFlow.Status flow = SpotifyOAuthFlow.currentStatus();
        if (flow == SpotifyOAuthFlow.Status.WAITING_BROWSER
                || flow == SpotifyOAuthFlow.Status.EXCHANGING) {
            return NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
        }
        if (flow == SpotifyOAuthFlow.Status.FAILED) return BAD_COLOR;
        return statusTone == 1 ? OK_COLOR : statusTone == 2 ? BAD_COLOR
                : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
    }

    private String spotifyStatusGlyph() {
        SpotifyOAuthFlow.Status flow = SpotifyOAuthFlow.currentStatus();
        if (flow == SpotifyOAuthFlow.Status.WAITING_BROWSER
                || flow == SpotifyOAuthFlow.Status.EXCHANGING) {
            return PartyIcons.HOURGLASS;
        }
        if (flow == SpotifyOAuthFlow.Status.FAILED) return PartyIcons.WARNING;
        return statusTone == 1 ? PartyIcons.CHECK : statusTone == 2 ? PartyIcons.WARNING : PartyIcons.INFO;
    }


    private void youtubeProxyToggleRow(final Panel row) {
        final RoundedRectWidget surface = new RoundedRectWidget();
        row.addChild(surface);
        surface.setGlassRim(GlassLook.Surface.PLAYER);
        surface.setClickable(false);
        surface.setRadius(11);
        surface.setBeforeRenderCallback(() -> {
            surface.setBounds(Math.max(1, row.getWidth() - (PAD + CARD_INSET) * 2), 40);
            surface.setPosition(PAD + CARD_INSET, 4.0);
            surface.setColor(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
            surface.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        icon(surface, PartyIcons.LINK, ICON_M, () -> 20.0, () -> 24.0,
                () -> YouTubeProxySettings.isEnabled() ? MusicPlatform.YOUTUBE.getBrandColor()
                        : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        final LabelWidget title = label(surface, "启用 YouTube 代理", FontManager.pf12bold);
        title.setBeforeRenderCallback(() -> {
            title.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            title.setPosition(38, inkTop(title, 13.0));
        });
        final LabelWidget note = label(surface, "网易云、QQ、酷狗、Bilibili 与更新检查保持直连", FontManager.pf12);
        note.setBeforeRenderCallback(() -> {
            note.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            note.setMaxWidth(Math.max(1, surface.getWidth() - 38 - 96));
            note.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            note.setPosition(38, inkTop(note, 28.0));
        });

        toggle(surface, YouTubeProxySettings::isEnabled, () -> {
            if (!YouTubeProxySettings.isConfigured()) {
                statusText = "请先保存一个有效的 host:port 代理地址";
                statusTone = 2;
                return;
            }
            boolean enable = !YouTubeProxySettings.isEnabled();
            YouTubeProxySettings.setConfiguration(enable, YouTubeProxySettings.getEndpoint());
            statusText = YouTubeProxySettings.describe();
            statusTone = enable ? 1 : 0;
            showYouTubeProxySettings();
        }, () -> surface.getWidth() - 12, () -> 24.0, MusicPlatform.YOUTUBE::getBrandColor);
    }

    private TextFieldWidget youtubeProxyInputRow(final Panel row) {
        final RoundedRectWidget field = new RoundedRectWidget();
        row.addChild(field);
        field.setGlassRim(GlassLook.Surface.PLAYER);
        field.setClickable(false);
        field.setRadius(9);
        field.setBeforeRenderCallback(() -> {
            field.setBounds(Math.max(1, row.getWidth() - (PAD + CARD_INSET) * 2), 40);
            field.setPosition(PAD + CARD_INSET, 4.0);
            field.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
            field.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        final TextFieldWidget input = new TextFieldWidget(FontManager.pf12);
        row.addChild(input);
        input.setEnabled(true).setFocused(true);
        input.setPlaceholder("127.0.0.1:7890");
        input.drawUnderline(false);
        input.setText(YouTubeProxySettings.getEndpoint());
        input.setBeforeRenderCallback(() -> {
            input.setBounds(Math.max(1, field.getWidth() - 22), 24);
            input.setPosition(field.getRelativeX() + 11, field.getRelativeY() + 8);
            input.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            input.setDisabledTextColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        });
        stroke(field, 9.0, MusicPlatform.YOUTUBE::getBrandColor, () -> input.isFocused() ? .62 : 0.0);
        return input;
    }

    private void youtubeProxyFooter(final Panel dialog, final TextFieldWidget input) {
        final RoundedButtonWidget save = action(dialog, () -> PartyIcons.CHECK, () -> "保存并启用",
                FontManager.pf12bold, () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT),
                () -> {
                    String value = input.getText();
                    if (!YouTubeProxySettings.setConfiguration(!value.trim().isEmpty(), value)) {
                        statusText = "代理地址无效，请使用 host:port（支持 http:// 前缀）";
                        statusTone = 2;
                        return;
                    }
                    statusText = YouTubeProxySettings.describe();
                    statusTone = YouTubeProxySettings.isEnabled() ? 1 : 0;
                });
        save.setBeforeRenderCallback(() -> {
            save.setBounds(118, 30);
            save.setPosition(PAD + CARD_INSET, dialog.getHeight() - 46);
            save.setColor(save.isHovering()
                    ? mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER), MusicPlatform.YOUTUBE.getBrandColor(), .16)
                    : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
        });

        final RoundedButtonWidget clear = action(dialog, () -> PartyIcons.CLOSE, () -> "关闭并清空",
                FontManager.pf12bold, () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT),
                () -> {
                    YouTubeProxySettings.setConfiguration(false, "");
                    statusText = YouTubeProxySettings.describe();
                    statusTone = 0;
                    showYouTubeProxySettings();
                });
        clear.setBeforeRenderCallback(() -> {
            clear.setBounds(118, 30);
            clear.setPosition(save.getRelativeX() + 126, dialog.getHeight() - 46);
            clear.setColor(clear.isHovering()
                    ? NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER)
                    : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
        });

        tip(dialog, () -> PartyIcons.INFO,
                () -> "格式：host:port，例如 127.0.0.1:7890；暂不支持 SOCKS 与代理认证",
                () -> NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT),
                () -> dialog.getHeight() - 20);
    }

    /**
     * 页脚两格设置开关并排一行：左「灰色歌曲解灰」、右「跨平台自动换源」。
     *
     * <p>留在音乐来源这一层而不是挪进 HUD 配置：它们决定的就是「官方源没有流的时候怎么办」，
     * 和这个面板讨论的是同一件事。钉在页脚是因为它们是设置而不是列表项，滚动内容不该把它带走；
     * 原来上下各占一行（页脚整段 124 高），并排成两格之后页脚只需要 76 —— 省下的高度正是
     * 总览页从「必然滚动」回到「一屏放下」的那一笔。左格在前也是执行顺序：先解灰保住身份，
     * 解不开才换平台换身份。</p>
     */
    private void settingsRow(final Panel dialog) {
        footerToggle(dialog, 0, () -> PartyIcons.SWEEP, "灰色歌曲解灰", "官方没流时按曲名匹配",
                NeteaseUnblockSettings::isEnabled,
                () -> NeteaseUnblockSettings.setEnabled(!NeteaseUnblockSettings.isEnabled()));
        footerToggle(dialog, 1, () -> PartyIcons.SYNC, "跨平台自动换源", "解灰仍失败时换平台匹配",
                SwitchSourceSettings::isEnabled,
                () -> SwitchSourceSettings.setEnabled(!SwitchSourceSettings.isEnabled()));
    }

    /**
     * 页脚上的一格开关：图标 + 标题一行 + 短副标题一行 + 右端开关。
     *
     * <p>开关的轨道由 {@link NcmSheet#toggle} 自己补间；这一格补的是整格的 hover 底色与
     * 左侧图标的点亮 —— 鼠标扫过来时，图标先于开关半拍亮起，指向「这一整格是一件事」。</p>
     */
    private void footerToggle(final Panel dialog, final int index, final Supplier<String> glyph,
                              final String titleText, final String hint,
                              final BooleanSupplier state, final Runnable flip) {
        final RoundedRectWidget surface = new RoundedRectWidget();
        dialog.addChild(surface);
        surface.setGlassRim(GlassLook.Surface.PLAYER);
        surface.setShouldOverrideMouseCursor(true);
        surface.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            flip.run();
            return true;
        });
        surface.setRadius(11);
        final ExponentialFollow hover = new ExponentialFollow(0);
        surface.setBeforeRenderCallback(() -> {
            hover.update(surface.isHovering() ? 1.0 : 0.0, 70.0, SPlayerStyle.frameNanos());
            double width = Math.max(1, dialog.getWidth() - (PAD + CARD_INSET) * 2);
            surface.setBounds(width, 32);
            surface.setPosition(PAD + CARD_INSET, 1 + 35 * index);
            surface.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                    NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER), hover.value()));
            surface.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        icon(surface, glyph, ICON_M, () -> 17.0, () -> 16.0,
                () -> mix(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT),
                        NCMScreen.getColor(NCMScreen.ColorType.ACCENT),
                        state.getAsBoolean() ? .72 + .28 * hover.value() : hover.value() * .35));

        final LabelWidget title = label(surface, titleText, FontManager.pf16bold);
        title.setBeforeRenderCallback(() -> {
            title.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            title.setMaxWidth(Math.max(1, surface.getWidth() - 32 - 46));
            title.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            title.setPosition(32, inkTop(title, 10.0));
        });

        final LabelWidget hintLabel = label(surface, hint, FontManager.pf16);
        hintLabel.setBeforeRenderCallback(() -> {
            hintLabel.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            // 46 = 开关宽 34 + 到右缘 12。
            hintLabel.setMaxWidth(Math.max(1, surface.getWidth() - 32 - 46));
            hintLabel.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            hintLabel.setPosition(32, inkTop(hintLabel, 22.0));
        });

        toggle(surface, state, flip,
                () -> surface.getWidth() - 12, () -> 16.0,
                () -> NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
    }

    // ════════════════════════════ 二级页：GD 平台选择 ════════════════════════════

    private void showGdPlatforms() {
        page = PAGE_GD;
        statusText = buildGdSummary();
        statusTone = isGdActive() ? 1 : 0;
        beginPage();

        final List<GdStudioMusicService.Platform> platforms = GdStudioMusicService.getPlatforms();
        final Panel dialog = sheet(516,
                () -> 88 + 6 + Math.min(platforms.size() * PLATFORM_ROW, 280.0) + 44);
        subHeader(dialog, back(this::showOverview), () -> "GD音乐台 · 在线聚合",
                () -> "选一个平台作为独立内容源；再点当前平台即可关闭",
                MusicPlatform.GD::getBrandColor);
        tip(dialog, this::statusGlyph, () -> statusText, this::statusColor, () -> 60.0);

        final Panel body = body(dialog, () -> 88.0, () -> 44.0);
        final ScrollPanel feed = feed(body);
        // 开头让出几像素：卡片悬停生长是绕着自己中心做的，贴着上边会被硬裁切掉圆角。
        strip(feed, 6.0);
        for (int i = 0; i < platforms.size(); i++) {
            platformRow(strip(feed, PLATFORM_ROW), i, platforms.get(i));
        }

        tip(dialog, () -> PartyIcons.TIMER,
                () -> "额度剩余 " + GdStudioMusicService.remainingRequestBudget() + "/50 · 由 music-api.gdstudio.xyz 提供",
                () -> NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT),
                () -> dialog.getHeight() - 30);
    }

    private void platformRow(final Panel row, final int slot, final GdStudioMusicService.Platform platform) {
        final BooleanSupplier picked = () -> platform.key.equals(GdStudioSourceSettings.getPlatform());
        final Card[] self = new Card[1];
        final Card card = card(row, slot, () -> 0.0, () -> PLATFORM_CARD, () -> picked.getAsBoolean()
                ? mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                MusicPlatform.GD.getBrandColor(), .26)
                : mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER), self[0].hover));
        self[0] = card;
        card.setShouldOverrideMouseCursor(true);
        card.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            togglePlatform(platform);
            return true;
        });
        stroke(card, 12.0, MusicPlatform.GD::getBrandColor, () -> picked.getAsBoolean() ? .55 : 0.0);

        // 左侧状态盘：选中 / 冷却 / 可用各有自己的图标，不必去读右边那行小字才知道能不能用。
        final RoundedRectWidget dot = new RoundedRectWidget();
        card.addChild(dot);
        dot.setGlassRim(GlassLook.Surface.PLAYER);
        dot.setClickable(false);
        dot.setRadius(9);
        dot.setBeforeRenderCallback(() -> {
            dot.setBounds(26, 26);
            dot.setPosition(12, card.getHeight() * .5 - 13);
            dot.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                    rowTone(platform, picked), .30));
        });
        icon(dot, () -> rowGlyph(platform, picked), ICON_M, () -> 13.0, () -> 13.0,
                () -> rowTone(platform, picked));

        final LabelWidget name = label(card, platform.displayName, FontManager.pf12bold);
        name.setBeforeRenderCallback(() -> {
            name.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            name.setMaxWidth(Math.max(1, card.getWidth() - 48 - 96));
            name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            name.setPosition(48, inkTop(name, card.getHeight() * .5 - 8));
        });

        // 静态说明写的是上游支持什么；运行时说明写的是熔断冷却 —— 刚失败过的源要能就地解释自己。
        final LabelWidget desc = label(card, () -> {
            String runtime = GdStudioMusicService.statusLabel(platform.key);
            return platform.key + " · " + (runtime.isEmpty() ? platform.status.description : runtime);
        }, FontManager.pf12);
        desc.setBeforeRenderCallback(() -> {
            desc.setColor(GdStudioMusicService.statusLabel(platform.key).isEmpty()
                    ? platform.status.color : WARN_COLOR);
            desc.setMaxWidth(Math.max(1, card.getWidth() - 48 - 96));
            desc.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            desc.setPosition(48, inkTop(desc, card.getHeight() * .5 + 8));
        });

        pill(card, () -> picked.getAsBoolean() ? PartyIcons.CHECK : PartyIcons.PLAY,
                () -> picked.getAsBoolean() ? "使用中" : "选用",
                () -> picked.getAsBoolean() ? OK_COLOR
                        : mix(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT),
                        NCMScreen.getColor(NCMScreen.ColorType.ACCENT), self[0].hover),
                () -> card.getWidth() - 12, () -> card.getHeight() * .5);
    }

    private void togglePlatform(final GdStudioMusicService.Platform platform) {
        boolean enable = !platform.key.equals(GdStudioSourceSettings.getPlatform());
        if (!GdStudioSourceSettings.setPlatform(enable ? platform.key : "")) {
            statusTone = 2;
            statusText = "平台不可用，请选择其他平台";
            return;
        }

        returnPlatform = null;
        if (enable) {
            MusicServices.setCurrentPlatform(MusicPlatform.GD);
            statusText = "已切换到「" + platform.displayName + "」内容源";
            statusTone = 1;
        } else {
            if (MusicServices.getCurrentPlatform() == MusicPlatform.GD) {
                MusicServices.setCurrentPlatform(MusicPlatform.NETEASE);
            }
            statusText = "已关闭 GD音乐台 内容源";
            statusTone = 0;
        }
        resetToHomeForCurrentSource();
    }

    // ════════════════════════════ 三级页：自定义音源（LX Music 脚本） ════════════════════════════

    private void showLxSources() {
        page = PAGE_LX;
        lxRevision = LxSourceService.getRevision();
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(LxSourceService::init);
        beginPage();

        final List<LxSourceStore.Entry> scripts = LxSourceStore.list();
        final Panel dialog = sheet(524,
                () -> LX_HEADER_H + Math.min(lxContentHeight(scripts.size()), 300.0) + LX_FOOTER_H);
        subHeader(dialog, back(this::showOverview), () -> "自定义音源 · LX Music 脚本",
                () -> "启动时刷新内置脚本，首次默认启用第一个可用源",
                () -> LX_COLOR);
        tip(dialog, this::lxStatusGlyph, this::lxStatusText, this::lxStatusColor, () -> 60.0);

        final Panel body = body(dialog, () -> LX_HEADER_H, () -> LX_FOOTER_H);
        final ScrollPanel feed = feed(body);
        // 开头让出几像素：卡片悬停生长绕着自己中心做，贴着上边会被硬裁切掉圆角。
        strip(feed, 6.0);

        sectionLabel(strip(feed, LABEL_ROW),
                scripts.isEmpty() ? "已导入的脚本" : "已导入的脚本（" + scripts.size() + "）",
                () -> 5.0, () -> LX_COLOR);
        if (scripts.isEmpty()) {
            tip(strip(feed, 44.0), () -> PartyIcons.FOLDER_OPEN,
                    () -> LxSourceService.isBundledLoading()
                            ? "正在自动下载内置音源链接。也可以从下方手动导入其它脚本。"
                            : "还没有脚本。点下方「从网址导入」填一个下载链接、挑一个 .js 文件，或复制正文 / 链接后从剪贴板导入。",
                    () -> NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT), () -> 10.0);
        }
        for (int i = 0; i < scripts.size(); i++) {
            scriptRow(strip(feed, LX_ROW_H), i, scripts.get(i));
        }

        sectionLabel(strip(feed, LABEL_ROW_2), "运行状态", () -> 9.0,
                () -> NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
        runtimeCard(strip(feed, LX_RUNTIME_ROW), scripts.size());

        // 脚本权限跟着脚本走：这两颗开关决定的是「启用的那个脚本能多做什么」，挂在滚动区里
        // 紧挨着脚本列表（旧版塞在页脚，把脚本列表压得只剩两三行）。没有启用项时整组调暗——
        // 调暗走一条补间而不是瞬时色差：启用/停用脚本的那一下，权限组的墨色是滑过去的。
        // 补间按当前状态起步：LX 页重建（导入/删除触发的原地重建）时墨色不闪。
        final ExponentialFollow enabledInk = new ExponentialFollow(LxSourceService.isEnabled() ? 1.0 : 0.0);
        final IntSupplier permInk = () -> mix(
                mix(NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND),
                        NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT), .45),
                NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT), enabledInk.value());

        sectionLabel(strip(feed, LABEL_ROW_2), "脚本权限", () -> 9.0, () -> LX_COLOR);
        lxToggleRow(strip(feed, LX_PERM_ROW), () -> PartyIcons.ALBUM,
                "允许脚本提供搜索 / 歌词 / 封面",
                LxSourceService::isExtraActionsEnabled,
                () -> LxSourceService.setExtraActions(!LxSourceService.isExtraActionsEnabled()),
                permInk);
        lxToggleRow(strip(feed, LX_PERM_ROW), () -> PartyIcons.MAIL,
                "允许脚本弹出作者的更新提示",
                LxSourceService::isUpdateAlertAllowed, LxSourceService::flipUpdateAlert,
                permInk);
        // 补间驱动器：两行开关各自占用了自己的回调，借一块不画东西的板子统一推进墨色。
        final RoundedRectWidget inkDriver = new RoundedRectWidget();
        addChild(inkDriver);
        inkDriver.setClickable(false).setBeforeRenderCallback(() -> {
            inkDriver.setBounds(0, 0);
            inkDriver.setAlpha(0f);
            enabledInk.update(LxSourceService.isEnabled() ? 1.0 : 0.0, 90.0, SPlayerStyle.frameNanos());
        });
        // 安全说明是权限那一组的注脚：警告的本体就是上面两颗开关放出去的东西。
        tip(strip(feed, 24.0), () -> PartyIcons.WARNING,
                () -> "脚本在本机执行、能发任意网络请求（已断掉它访问 Java 类的路）：只导入你信得过的来源",
                () -> WARN_COLOR, () -> 2.0);

        lxFooter(dialog);

        // 网址导入弹窗挂在整层最上面：它不属于任何一页的滚动内容，每次重建页面都按开合状态
        // 重新搭一遍 —— hidden 的组件不渲染也不吃事件，关着的时候等于不存在。
        buildLxUrlDialog();
    }

    private double lxContentHeight(final int count) {
        return 6.0 + LABEL_ROW + (count == 0 ? 44.0 : LX_ROW_H * count)
                + LABEL_ROW_2 + LX_RUNTIME_ROW
                + LABEL_ROW_2 + LX_PERM_ROW * 2 + 24.0;
    }

    /** 列表里的一行脚本。点一下即启用；已启用的再点一下就关掉，与字体列表同一套手感。 */
    private void scriptRow(final Panel row, final int slot, final LxSourceStore.Entry entry) {
        final BooleanSupplier picked = () -> LxSourceService.isActive(entry.id);
        final Card[] self = new Card[1];
        // card(...) 的入场闸门是 slot*.07，slot 到 15 就再也不会打开；脚本数量不可控，必须夹住。
        final Card card = card(row, Math.min(slot, 9), () -> 0.0, () -> LX_CARD_H,
                () -> picked.getAsBoolean()
                        ? mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND), LX_COLOR, .30)
                        : mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                        NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER), self[0].hover));
        self[0] = card;
        card.setShouldOverrideMouseCursor(true);
        card.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            LxSourceService.toggle(entry.id);
            return true;
        });
        stroke(card, 12.0, () -> LX_COLOR, () -> picked.getAsBoolean() ? .58 : 0.0);

        final RoundedRectWidget disc = new RoundedRectWidget();
        card.addChild(disc);
        disc.setGlassRim(GlassLook.Surface.PLAYER);
        disc.setClickable(false);
        disc.setBeforeRenderCallback(() -> {
            disc.setRadius(11);
            disc.setBounds(LX_DISC, LX_DISC);
            disc.setPosition(12.0, card.getHeight() * .5 - LX_DISC * .5);
            disc.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND), LX_COLOR,
                    picked.getAsBoolean() ? .44 : .26));
        });
        icon(disc, PartyIcons.TEXT_FORMAT, ICON_M, () -> LX_DISC * .5, () -> LX_DISC * .5,
                () -> LX_COLOR);

        final LabelWidget title = label(card, () -> scriptTitle(entry), FontManager.pf14bold);
        title.setBeforeRenderCallback(() -> {
            title.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            title.setMaxWidth(Math.max(1, card.getWidth() - LX_TEXT_LEFT - LX_RESERVE));
            title.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            title.setPosition(LX_TEXT_LEFT, inkTop(title, card.getHeight() * .5 - 9));
        });

        final LabelWidget note = label(card, () -> scriptNote(entry), FontManager.pf12);
        note.setBeforeRenderCallback(() -> {
            note.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            note.setMaxWidth(Math.max(1, card.getWidth() - LX_TEXT_LEFT - LX_RESERVE));
            note.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            note.setPosition(LX_TEXT_LEFT, inkTop(note, card.getHeight() * .5 + 9));
        });

        // 胶囊整组控透明度：让它自己按状态改颜色的话，没在用的行上会留一枚透明的空胶囊。
        final Panel badge = veil(card, () -> picked.getAsBoolean() ? 1.0 : 0.0);
        pill(badge, () -> PartyIcons.CHECK, () -> "使用中", () -> LX_COLOR,
                () -> card.getWidth() - 46.0, () -> card.getHeight() * .5);

        deleteButton(card, entry);
    }

    /**
     * 删除按钮。
     *
     * <p>不做二次确认页：导入是一秒钟的事，删错了再导一次就好，而一个确认页会让「清理掉三个
     * 试过的脚本」变成六次点击。</p>
     */
    private void deleteButton(final Card card, final LxSourceStore.Entry entry) {
        final RoundedButtonWidget button = new RoundedButtonWidget("", FontManager.pf12bold);
        card.addChild(button);
        button.setGlassRim(GlassLook.Surface.PLAYER);
        button.setRadius(9);
        button.setShouldOverrideMouseCursor(true);
        button.setOnClickCallback((x, y, mouse) -> {
            if (mouse != 0) return false;
            LxSourceService.removeScript(entry.id);
            return true;
        });
        button.setBeforeRenderCallback(() -> {
            button.setBounds(26, 26);
            button.setPosition(card.getWidth() - 38.0, card.getHeight() * .5 - 13);
            button.setColor(button.isHovering() ? BAD_COLOR
                    : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
            button.setTextColor(0x00FFFFFF);
        });
        icon(button, PartyIcons.CLOSE, ICON_S, () -> 13.0, () -> 13.0,
                () -> button.isHovering() ? 0xFFFFFF
                        : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
    }
    /**
     * 运行状态卡：脚本声明了哪些源、有没有经过转译，以及 console 的最后几行。
     *
     * <p>把 console 摊在界面上而不是只写进日志文件：自定义源出问题时，用户手里唯一的线索就是
     * 脚本自己打的那几行，让他去翻 latest.log 等于让他放弃。</p>
     */
    private void runtimeCard(final Panel row, final int slot) {
        final Card card = plain(card(row, Math.min(slot + 1, 9), () -> 0.0, () -> LX_RUNTIME_CARD,
                () -> NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND)));

        icon(card, this::lxStatusGlyph, ICON_M, () -> 22.0, () -> 22.0, this::lxStatusColor);

        final LabelWidget headline = label(card, this::runtimeHeadline, FontManager.pf12bold);
        headline.setBeforeRenderCallback(() -> {
            headline.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            headline.setMaxWidth(Math.max(1, card.getWidth() - 52));
            headline.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            headline.setPosition(40, inkTop(headline, 22.0));
        });

        for (int i = 0; i < LX_LOG_LINES; i++) {
            final int index = i;
            final LabelWidget line = label(card, () -> logLine(index), FontManager.pf10bold);
            line.setBeforeRenderCallback(() -> {
                line.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                        NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT), .82));
                line.setMaxWidth(Math.max(1, card.getWidth() - 32));
                line.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
                line.setPosition(16, inkTop(line, 44.0 + index * 12.0));
            });
        }
    }

    // ──────────────────────────── 自定义源页脚 ────────────────────────────

    /**
     * LX 页页脚：只剩一行四颗导入/刷新按钮。
     *
     * <p>两行权限开关与安全警告搬进了滚动区（它们是脚本权限，语义上跟脚本走），页脚从 138
     * 收到 44，脚本列表 因此多出近一屏的呼吸位。</p>
     */
    private void lxFooter(final Panel dialog) {
        divider(dialog, () -> dialog.getHeight() - LX_FOOTER_H + 2);

        lxFooterButton(dialog, 0, () -> PartyIcons.FOLDER_OPEN, () -> "从文件导入",
                LxSourceService::browseForFile);
        // 一个按钮吃下「链接」和「正文」两种剪贴板内容：用户复制过来的要么是 raw 链接、
        // 要么是整段脚本，让程序看一眼比让他先选一次更省事。
        lxFooterButton(dialog, 1, () -> PartyIcons.LINK, () -> "从剪贴板导入",
                () -> LxSourceService.importFromText(KeyboardUtils.getClipboardString()));
        // 手输的网址走二级弹窗：网址导入终究是「偶尔用一次」的路径，弹窗恰好表达
        // 「要用的时候才出现」。
        lxFooterButton(dialog, 2, () -> PartyIcons.PUBLIC_ROOM, () -> "从网址导入",
                this::openLxUrlDialog);
        lxFooterButton(dialog, 3, () -> PartyIcons.SYNC, () -> "重新加载",
                LxSourceService::reloadActive);
    }

    /**
     * 滚动区里的一行权限开关：图标 + 一行字 + 右端的开关。
     *
     * <p>宿主是 {@code feed} 里的一条 {@code strip}（等宽行），所以文字的可用宽度按行宽算，
     * 不再需要读弹窗高度。</p>
     */
    private void lxToggleRow(final Panel row, final Supplier<String> glyph, final String text,
                             final BooleanSupplier state, final Runnable flip,
                             final IntSupplier ink) {
        final RoundedRectWidget surface = new RoundedRectWidget();
        row.addChild(surface);
        surface.setGlassRim(GlassLook.Surface.PLAYER);
        surface.setClickable(false);
        surface.setRadius(9);
        surface.setBeforeRenderCallback(() -> {
            surface.setBounds(Math.max(1, row.getWidth() - (PAD + CARD_INSET) * 2), 30);
            surface.setPosition(PAD + CARD_INSET, 2.0);
            surface.setColor(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
            surface.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        icon(surface, glyph, ICON_S, () -> 17.0, () -> 15.0, ink);

        final LabelWidget caption = label(surface, text, FontManager.pf12);
        caption.setBeforeRenderCallback(() -> {
            caption.setColor(ink.getAsInt());
            caption.setMaxWidth(Math.max(1, surface.getWidth() - 30 - 52));
            caption.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            caption.setPosition(30, inkTop(caption, 15.0));
        });

        toggle(surface, state, flip,
                () -> surface.getWidth() - 10, () -> 15.0,
                () -> LX_COLOR);
    }

    /**
     * 网址导入弹窗：页脚「从网址导入」点开的二级弹窗，一个输入框加两颗按钮。
     *
     * <p>「从剪贴板导入」只覆盖「先复制好了再点」的路径；很多用户是照着别处开着的一个链接，
     * 手动输进来更直接。给它开一个二级弹窗而不是在页脚塞一行常驻输入栏：网址导入是「偶尔用
     * 一次」的路径，页脚还要给两行开关与安全说明留位置，弹窗的「要用时才出现」恰好合适。</p>
     *
     * <p>组件挂在整层（{@code this}）而不是 lx 页的弹窗板上：页间切换会 {@code beginPage()}
     * 清空子组件，挂在那上面会被误清。每次页面重建都按 {@link #lxUrlDialogOpen} 重新搭一遍，
     * 输入内容经 {@link #lxUrlDraft} 回填；关着的时候整套 hidden，不渲染也不吃事件，等于不存在。</p>
     */
    private void buildLxUrlDialog() {
        final boolean open = lxUrlDialogOpen;

        // 遮罩要能点：点它关弹窗。sheet() 那层遮罩不吃点击是因为「点空白关整层」走根回调，
        // 而根回调在这里的意思还是关整层 —— 二级弹窗的点空白关闭必须自己消费掉，不然会漏下去。
        lxUrlMask = new RectWidget();
        addChild(lxUrlMask);
        lxUrlMask.setColor(0x000000);
        lxUrlMask.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            closeLxUrlDialog();
            return true;
        });
        lxUrlMask.setBeforeRenderCallback(() -> {
            lxUrlMask.setMargin(0);
            lxUrlMask.setBounds(Math.max(1, getWidth()), Math.max(1, getHeight()));
            lxUrlMask.setPosition(0, 0);
            lxUrlMask.setAlpha((float) (clamp01(lxUrlReveal) * .36 * presentation));
        });

        lxUrlCard = new RoundedRectWidget();
        addChild(lxUrlCard);
        lxUrlCard.setRadius(14);
        lxUrlCard.setGlassRim(GlassLook.Surface.PLAYER);
        // 卡片自己吃掉落在它身上的点击：不返回 true 的话，点卡片会透过它触发遮罩的关闭。
        lxUrlCard.setOnClickCallback((x, y, button) -> button == 0);
        lxUrlCard.setBeforeRenderCallback(() -> {
            double width = Math.max(1, Math.min(452, getWidth() - 40));
            lxUrlCard.setBounds(width, 164);
            lxUrlCard.setAlpha((float) (clamp01(lxUrlReveal) * presentation));
            lxUrlCard.setPosition(getWidth() * .5 - width * .5,
                    getHeight() * .5 - 82 + (1.0 - clamp01(lxUrlReveal)) * 10.0);
            lxUrlCard.setColor(NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND));
            lxUrlCard.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });
        stroke(lxUrlCard, 14.0, () -> NCMScreen.getColor(NCMScreen.ColorType.BORDER),
                () -> .55 * clamp01(lxUrlReveal));

        // 标题盘与标题：与 header() 同一套版式，只是没有返回键 —— 关闭走遮罩、ESC 和取消。
        final RoundedRectWidget plate = new RoundedRectWidget();
        lxUrlCard.addChild(plate);
        plate.setClickable(false).setRadius(11);
        plate.setGlassRim(GlassLook.Surface.PLAYER);
        plate.setBeforeRenderCallback(() -> {
            plate.setBounds(34, 34);
            plate.setPosition(PAD, 12);
            plate.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND), LX_COLOR, .28));
        });
        icon(plate, PartyIcons.LINK, ICON_M, () -> 17.0, () -> 17.0, () -> LX_COLOR);

        final LabelWidget title = label(lxUrlCard, "从网址导入", FontManager.pf18bold);
        title.setBeforeRenderCallback(() -> {
            title.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            title.setPosition(PAD + 45, inkTop(title, 26.0));
        });

        final LabelWidget caption = label(lxUrlCard, this::lxUrlDialogCaption, FontManager.pf12);
        caption.setBeforeRenderCallback(() -> {
            caption.setColor(lxUrlDialogBad ? BAD_COLOR
                    : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            caption.setMaxWidth(Math.max(1, lxUrlCard.getWidth() - (PAD + CARD_INSET) * 2));
            caption.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            caption.setPosition(PAD + CARD_INSET + 2, inkTop(caption, 56.0));
        });

        // 输入框：与账号页 Cookie 栏同一套手感（粘贴、选中、聚焦描边）。
        final RoundedRectWidget backing = new RoundedRectWidget();
        lxUrlCard.addChild(backing);
        backing.setClickable(false);
        backing.setRadius(9);
        backing.setBeforeRenderCallback(() -> {
            backing.setBounds(Math.max(1, lxUrlCard.getWidth() - (PAD + CARD_INSET) * 2), 36);
            backing.setPosition(PAD + CARD_INSET, 66);
            backing.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
            backing.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });
        stroke(backing, 9.0, () -> LX_COLOR,
                () -> lxUrlField != null && lxUrlField.isFocused() ? .7 : 0.0);

        lxUrlField = new TextFieldWidget(FontManager.pf12) {
            @Override
            public boolean onKeyTyped(char character, int keyCode) {
                // 聚焦的 TextField 会吞掉一切按键（PlaylistCreateSheet 有同样的拦截），
                // 所以回车提交与 ESC 关闭都得在这里拦，拦完就别再放给 super。
                if (keyCode == Keyboard.KEY_ESCAPE) {
                    closeLxUrlDialog();
                    return true;
                }
                if (isFocused() && (keyCode == Keyboard.KEY_RETURN
                        || keyCode == Keyboard.KEY_NUMPADENTER)) {
                    submitLxUrlDialog();
                    return true;
                }
                return super.onKeyTyped(character, keyCode);
            }
        };
        lxUrlCard.addChild(lxUrlField);
        lxUrlField.getTextField().setMaxStringLength(1024);
        lxUrlField.setEnabled(true);
        lxUrlField.setPlaceholder("输入或粘贴脚本的下载链接 https://…");
        lxUrlField.drawUnderline(false);
        // 草稿跟着每次编辑走，而不是在关闭时从框里捞：提交路径要把草稿清空，
        // 关闭时再读一遍会把刚提交的网址又存回去。
        lxUrlField.setTextChangedCallback(newText -> lxUrlDraft = newText == null ? "" : newText);
        lxUrlField.setBeforeRenderCallback(() -> {
            lxUrlField.setBounds(Math.max(1, backing.getWidth() - 20),
                    Math.max(1, backing.getHeight() - 10));
            lxUrlField.setPosition(backing.getRelativeX() + 10, backing.getRelativeY() + 5);
            lxUrlField.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            lxUrlField.setDisabledTextColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            // 模态弹窗里它是唯一的输入目标，索性钉住焦点：TextField#updateStyles 对「框外按下」
            // 一律失焦，而打开弹窗的那次点击恰好就是框外按下 —— 不钉的话焦点一帧就丢。
            lxUrlField.setFocused(true);
        });

        final RoundedButtonWidget cancel = action(lxUrlCard, () -> PartyIcons.CLOSE, () -> "取消",
                FontManager.pf12bold, () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT),
                this::closeLxUrlDialog);
        cancel.setBeforeRenderCallback(() -> {
            cancel.setBounds(88, 30);
            cancel.setPosition(PAD + CARD_INSET, lxUrlCard.getHeight() - 40);
            cancel.setColor(cancel.isHovering()
                    ? NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER)
                    : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
        });

        final RoundedButtonWidget confirm = action(lxUrlCard, () -> PartyIcons.CHECK, () -> "导入",
                FontManager.pf12bold, () -> 0xFFFFFF, this::submitLxUrlDialog);
        confirm.setBeforeRenderCallback(() -> {
            confirm.setBounds(120, 30);
            confirm.setPosition(lxUrlCard.getWidth() - PAD - CARD_INSET - 120,
                    lxUrlCard.getHeight() - 40);
            confirm.setColor(mix(LX_COLOR, 0xFFFFFF, confirm.isHovering() ? .16 : 0.0));
        });

        lxUrlMask.setHidden(!open);
        lxUrlCard.setHidden(!open);
        lxUrlField.setText(lxUrlDraft);
        if (open) lxUrlField.setFocused(true);
    }

    /** 弹窗内那行提示：没有要专门说的话就给默认说明。 */
    private String lxUrlDialogCaption() {
        return lxUrlDialogStatus.isEmpty()
                ? "粘贴脚本作者给出的 http(s) 下载链接，回车或点「导入」" : lxUrlDialogStatus;
    }

    /** 打开弹窗。组件由最近一次页面重建搭好，这里只负责点亮与归零。 */
    private void openLxUrlDialog() {
        lxUrlDialogOpen = true;
        lxUrlDialogStatus = "";
        lxUrlDialogBad = false;
        lxUrlReveal = 0.0;
        if (lxUrlCard != null) lxUrlCard.setHidden(false);
        if (lxUrlMask != null) lxUrlMask.setHidden(false);
        if (lxUrlField != null) {
            lxUrlField.setText(lxUrlDraft);
            lxUrlField.setFocused(true);
        }
    }

    /**
     * 关掉弹窗。组件 hidden 掉即可，页面与列表原地不动。
     *
     * <p>草稿不在这里捞：它由输入框的编辑回调实时维护（见 {@link #buildLxUrlDialog()}），
     * 提交路径已经把它清掉了，这里再读一遍会把刚提交的网址又存回去。</p>
     */
    private void closeLxUrlDialog() {
        lxUrlDialogOpen = false;
        lxUrlDialogStatus = "";
        lxUrlDialogBad = false;
        if (lxUrlCard != null) lxUrlCard.setHidden(true);
        if (lxUrlMask != null) lxUrlMask.setHidden(true);
    }

    /**
     * 提交网址。校验放在弹窗里当场直说，别等下载线程回头才报错；真正的下载仍交给
     * {@link LxSourceService#importFromUrl}，结果（正在下载 / 成功 / 失败）走页眉状态行 ——
     * 与剪贴板导入是同一条反馈链路。
     */
    private void submitLxUrlDialog() {
        final String url = lxUrlField.getText() == null ? "" : lxUrlField.getText().trim();
        if (url.isEmpty()) {
            lxUrlDialogStatus = "先填一个脚本的下载链接";
            lxUrlDialogBad = true;
            return;
        }
        if (!LxSourceService.looksLikeUrl(url)) {
            lxUrlDialogStatus = "这不像一个链接：要以 http:// 或 https:// 开头";
            lxUrlDialogBad = true;
            return;
        }
        if (LxSourceService.isBusy()) {
            lxUrlDialogStatus = "正在处理上一次导入，稍等一下再试";
            lxUrlDialogBad = true;
            return;
        }
        lxUrlDraft = "";
        closeLxUrlDialog();
        LxSourceService.importFromUrl(url);
    }

    private void lxFooterButton(final Panel dialog, final int index, final Supplier<String> glyph,
                                final Supplier<String> text, final Runnable onClick) {
        final RoundedButtonWidget button = action(dialog, glyph, text, FontManager.pf12bold,
                () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT), onClick);
        button.setBeforeRenderCallback(() -> {
            double span = Math.max(1, dialog.getWidth() - (PAD + CARD_INSET) * 2);
            double width = Math.max(1, (span - 24.0) / 4.0);
            button.setBounds(width, 30);
            // 页脚带高 44：按钮 30 在带内垂直居中，距底 12。旧的 -126 是两行开关还塞在页脚
            // 时代的坐标，页脚收到 44 之后这句没人跟着改，按钮飘进滚动区、压在「脚本权限」上。
            button.setPosition(PAD + CARD_INSET + (width + 8.0) * index,
                    dialog.getHeight() - LX_FOOTER_H + (LX_FOOTER_H - 30.0) * .5);
            // 与账号浮层页脚同一道闸：进场随页脚档落位，退场先收；没到场不接点击。
            button.setClickable(footerGate() > .5);
            button.setAlpha((float) footerGate());
            button.setColor(button.isHovering()
                    ? NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER)
                    : NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
        });
    }
    // ──────────────────────────── 自定义源文案 ────────────────────────────

    private String buildLxSummary() {
        int revision = LxSourceService.getRevision();
        if (summaryRevision != revision) {
            scriptCount = LxSourceStore.list().size();
            summaryRevision = revision;
        }
        int count = scriptCount;
        if (count == 0 && LxSourceService.isBundledLoading()) {
            return "正在自动下载内置音源链接…";
        }
        if (count == 0) return "未导入 · 支持 LX Music 的 .js 自定义源脚本";
        if (!LxSourceService.isEnabled()) return "已导入 " + count + " 个脚本 · 当前未启用";
        String status = LxSourceService.statusLabel();
        return "已启用 · " + (status.isEmpty() ? "正在加载" : status);
    }

    private String scriptTitle(final LxSourceStore.Entry entry) {
        String name = entry.info.getName();
        return name.isEmpty() ? "未命名脚本" : name;
    }

    private String scriptNote(final LxSourceStore.Entry entry) {
        String byline = entry.info.getByline();
        String description = entry.info.getDescription();
        if (byline.isEmpty()) return description.isEmpty() ? "头注释里没写版本与作者" : description;
        return description.isEmpty() ? byline : byline + " · " + description;
    }

    private String runtimeHeadline() {
        if (!LxSourceService.isEnabled()) return "未启用脚本，播放走内置解析链路";
        // 转译器（Closure，进游戏时按需下载）没就绪时脚本被暂缓：明说「准备中」，
        // 带下载进度。绝不能落进下面 runtime == null 的「等待加载」或 FAILED 的「加载失败」——
        // 那两种都读起来像坏了，而这是暂态。
        final String transpiler = com.muoniumplayer.core.ncm.lxsource.ClosureCompilerDownload.headlineSuffix();
        if (LxSourceService.isWaitingForTranspiler()) {
            return "正在准备脚本转译器" + (transpiler == null ? "…" : " · " + transpiler.replace("转译器", ""));
        }
        LxRuntime runtime = LxSourceService.getRuntime();
        if (runtime == null) return "已选中脚本，等待加载";
        final String base;
        switch (runtime.getState()) {
            case READY:
                base = "已就绪 · 可解析 " + String.join("/", runtime.getSources().keySet())
                        + (runtime.isTranspiled() ? " · 已转译为 ES5" : "");
                break;
            case LOADING:
                base = "正在转译并执行脚本…";
                break;
            case FAILED:
                base = "加载失败：" + runtime.getError();
                break;
            default:
                base = "已停止";
                break;
        }
        // 转译器没就绪时在这行补一句下载状态：用户能看出「新语法脚本暂时解析不了」
        // 是转译器还在路上，而不是脚本坏了。就绪时 suffix 为 null、一行照旧。
        return transpiler == null ? base : base + " · " + transpiler;
    }

    /** 取 console 尾巴的第 index 行（不足时给空串，让那一行自然消失）。 */
    private String logLine(final int index) {
        List<String> logs = LxSourceService.getLogs();
        int at = Math.max(0, logs.size() - LX_LOG_LINES) + index;
        return at >= 0 && at < logs.size() ? logs.get(at) : "";
    }

    /** 状态行优先显示上一次操作的结果，没有操作时显示运行时状态。 */
    private String lxStatusText() {
        String notice = LxSourceService.getNotice();
        if (!notice.isEmpty()) return notice;
        String status = LxSourceService.statusLabel();
        return status.isEmpty()
                ? "导入的脚本排在内置解析链路之前；它取不到链接时会自动回退"
                : status;
    }

    private int lxStatusColor() {
        if (LxSourceService.isNoticeBad()) return BAD_COLOR;
        if (LxSourceService.isBusy()) return WARN_COLOR;
        LxRuntime runtime = LxSourceService.getRuntime();
        if (runtime == null) return NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
        if (runtime.getState() == LxRuntime.State.FAILED) return BAD_COLOR;
        if (runtime.getState() == LxRuntime.State.LOADING) return WARN_COLOR;
        return runtime.getState() == LxRuntime.State.READY
                ? OK_COLOR : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
    }

    private String lxStatusGlyph() {
        if (LxSourceService.isNoticeBad()) return PartyIcons.WARNING;
        if (LxSourceService.isBusy()) return PartyIcons.HOURGLASS;
        LxRuntime runtime = LxSourceService.getRuntime();
        if (runtime == null) return PartyIcons.INFO;
        switch (runtime.getState()) {
            case READY:
                return PartyIcons.CHECK;
            case LOADING:
                return PartyIcons.HOURGLASS;
            case FAILED:
                return PartyIcons.WARNING;
            default:
                return PartyIcons.INFO;
        }
    }

    private void checkBadge(final Card card, final BooleanSupplier picked, final IntSupplier tint,
                            final java.util.function.DoubleSupplier centerX) {
        checkBadge(card, picked, tint, centerX, null);
    }

    /**
     * 同上，但徽标跟一条已有的选中进度补间，并且带<b>缩放弹入</b>。
     *
     * <p>进度走 .22f 补间的同时徽标从 0.6 倍长到 1 倍（过了中点才开始放大，读起来是
     * 「颜色先铺满、对勾再点头」的两段动作），消失时反着缩回去。传 {@code progress == null}
     * 走旧的布尔路径（GD/LX 入口格的选中态不铺色，徽标突然出现也不突兀）。</p>
     */
    private void checkBadge(final Card card, final BooleanSupplier picked, final IntSupplier tint,
                            final java.util.function.DoubleSupplier centerX,
                            final java.util.function.DoubleSupplier progress) {
        final Panel layer = veil(card, () -> progress == null
                ? (picked.getAsBoolean() ? 1.0 : 0.0)
                : Math.min(1.0, progress.getAsDouble() * 1.6));
        final RoundedRectWidget badge = new RoundedRectWidget();
        layer.addChild(badge);
        badge.setClickable(false);
        badge.setRadius(11);
        badge.setBeforeRenderCallback(() -> {
            double scale = progress == null ? 1.0
                    : .6 + .4 * Math.max(0.0, progress.getAsDouble() * 2.0 - 1.0);
            double size = 22.0 * scale;
            badge.setRadius(size * .5);
            badge.setBounds(size, size);
            // 徽标缩放绕自己的中心做：右缘仍钉在 centerX，中心点不随缩放漂移。
            badge.setPosition(centerX.getAsDouble() - size * .5,
                    layer.getHeight() * .5 - size * .5);
            badge.setColor(0xFFFFFF);
        });
        icon(badge, PartyIcons.CHECK, ICON_M, () -> badge.getWidth() * .5,
                () -> badge.getHeight() * .5, tint);
    }

    // ════════════════════════════ 文案与状态 ════════════════════════════

    /** 官方卡副标题：这个来源现在能不能用。比一句写死的能力描述有用得多。 */
    private int qishuiBackendStatusColor() {
        return switch (QishuiCompanionDownload.backendStatus()) {
            case RUNNING -> OK_COLOR;
            case FAILED, STOPPED, UNSUPPORTED -> BAD_COLOR;
            case CONNECTING, DOWNLOADING, VERIFYING, INSTALLING, STARTING -> WARN_COLOR;
        };
    }


    private String accountLine(final MusicPlatform platform) {
        if (platform == MusicPlatform.BODIAN) {
            return MusicServices.isLoggedIn(platform)
                    ? "已登录 · " + MusicServices.getAccountName(platform)
                    : "未登录 · 搜索、播放与推荐可用，登录后管理歌单";
        }
        if (platform == MusicPlatform.YOUTUBE) {
            return YouTubeSessionStore.isLoggedIn() ? "已登录 · 可访问私人歌单" : "无需登录 · 搜索并播放 YouTube 音频";
        }
        if (platform == MusicPlatform.BILIBILI) {
            if (MusicServices.isLoggedIn(platform)) {
                return "已登录 · " + MusicServices.getAccountName(platform);
            }
            // 匿名就能搜与播，这一点不能写成「未登录不可用」；扫码换来的则是字幕歌词和收藏夹。
            return "未登录 · 可搜索播放，扫码后解锁歌词与收藏夹";
        }
        if (platform == MusicPlatform.QISHUI) {
            // 平台不支持先把话说死：签名后端只有 Windows 包（签名器是 Windows 客户端里的
            // 原生模块），别的系统装不了也跑不了。搜索与试听仍可用——匿名 H5 接口不经过后端。
            if (!QishuiCompanionDownload.supportedPlatform()) {
                return "完整版仅支持 Windows · 本平台可搜索与试听";
            }
            if (!QishuiBackend.peekAvailable()) {
                return QishuiBackend.hasProbed()
                        ? "仅试听 · 播放时尝试启动后端"
                        : "首次播放时准备后端 · 可在下载管理提前安装";
            }
            // 完整版的 Cookie 实际由后端持有(签名代理必须带它转发)。登录工具导入的凭据
            // 只落在本机后端时,模组会话库是空的——这时绝不能显示「未登录」误导用户重登。
            if (MusicServices.isLoggedIn(platform)) {
                return "已登录 · " + MusicServices.getAccountName(platform);
            }
            if (QishuiBackend.peekHasCookie()) {
                return "已登录 · 凭据在本机签名后端";
            }
            return "未登录 · 可试听；导入 Cookie 后播放完整版";
        }
        if (platform == MusicPlatform.SPOTIFY) {
            if (MusicServices.isLoggedIn(platform)) {
                return "已登录 · " + MusicServices.getAccountName(platform);
            }
            // 与 B 站同理：不能把「未登录」写成不可用——搜索本来就不需要登录。
            return SpotifyMusicService.isConfigured()
                    ? "未登录 · 已配置，开浏览器授权后可浏览本人歌单"
                    : "未登录 · 元数据源，搜索无需登录，登录需自备 Client ID";
        }
        if (platform == MusicPlatform.APPLE) {
            // 与 Spotify 同理：目录搜索公开，登录只是账号能力；gamdl 是完整版的另一条腿，
            // 完整版能力由本机引擎承担，这里只说账号与能力边界。
            if (MusicServices.isLoggedIn(platform)) {
                return "已登录 · 本人歌单与逐词歌词已解锁";
            }
            return com.muoniumplayer.core.ncm.apple.AppleMusicService.isConfigured()
                    ? "cookies 已导入 · 待验证或已过期，重新导入即可"
                    : "未登录 · 搜索无需登录，cookies 换来本人歌单与逐词歌词";
        }
        if (MusicServices.isLoggedIn(platform)) {
            return "已登录 · " + MusicServices.getAccountName(platform);
        }
        return "未登录 · 可搜索与播放，会员曲目需登录";
    }

    private boolean isGdActive() {
        return MusicServices.getCurrentPlatform() == MusicPlatform.GD && GdStudioSourceSettings.isEnabled();
    }

    private String buildGdSummary() {
        String key = GdStudioSourceSettings.getPlatform();
        if (key.isEmpty()) return "未选用 · 选一个平台后作为独立内容源";
        String label = GdStudioMusicService.displayName(key) + "（" + key + "）";
        // 上游的额度是 5 分钟 50 次；把剩余额度摊开来写，节流就不会看着像一次随机失败。
        return MusicServices.getCurrentPlatform() == MusicPlatform.GD
                ? "当前平台：" + label + " · 额度剩余 " + GdStudioMusicService.remainingRequestBudget() + "/50"
                : "已选平台：" + label + " · 点击切回";
    }

    private int statusColor() {
        return statusTone == 1 ? OK_COLOR : statusTone == 2 ? BAD_COLOR
                : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
    }

    private String statusGlyph() {
        return statusTone == 1 ? PartyIcons.CHECK : statusTone == 2 ? PartyIcons.WARNING : PartyIcons.INFO;
    }

    private int rowTone(final GdStudioMusicService.Platform platform, final BooleanSupplier picked) {
        if (picked.getAsBoolean()) return MusicPlatform.GD.getBrandColor();
        return GdStudioMusicService.statusLabel(platform.key).isEmpty()
                ? NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT) : WARN_COLOR;
    }

    private String rowGlyph(final GdStudioMusicService.Platform platform, final BooleanSupplier picked) {
        if (picked.getAsBoolean()) return PartyIcons.CHECK;
        return GdStudioMusicService.statusLabel(platform.key).isEmpty()
                ? PartyIcons.RADIO : PartyIcons.HOURGLASS;
    }

    /**
     * 换来源等于换「当前面板或当前搜索结果能展示什么」。
     *
     * <p>若当前停留在搜索结果页，保留页面并自动用新来源重搜；否则回到新来源主页。
     * 左栏不整列强刷、不硬切淡出：不变的固定栏目保持静止，缺失项向上平滑补齐，新增项按分布式动效入场。</p>
     */
    private void resetToHomeForCurrentSource() {
        NCMScreen.getInstance().handleSourceChanged();
    }
}
