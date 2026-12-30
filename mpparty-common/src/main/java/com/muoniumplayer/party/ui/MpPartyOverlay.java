package com.muoniumplayer.party.ui;

import com.muoniumplayer.core.rendering.ui.motion.ExponentialFollow;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import static com.muoniumplayer.party.ui.PartyStyle.*;
import com.muoniumplayer.core.rendering.ui.control.UniformRows;
import com.muoniumplayer.core.screens.ncm.controls.SheetButton;
import com.muoniumplayer.core.rendering.ui.widgets.DialogWidgets;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.screens.ncm.NcmExpressivePalette;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.ListenTogetherSettings;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.Rect;
import com.muoniumplayer.core.rendering.ScissorClipManager;
import com.muoniumplayer.core.rendering.StencilClipManager;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import static com.muoniumplayer.core.rendering.ui.widgets.DialogText.inkTop;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedButtonWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.Location;
import static com.muoniumplayer.party.ui.PartyPresentation.has;
import com.muoniumplayer.party.MpInvite;
import com.muoniumplayer.party.MpMember;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.party.direct.MpDirect;
import com.muoniumplayer.party.ui.RoomNavigation.Tab;
import com.muoniumplayer.party.ui.RoomNavigation.Source;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.party.relay.MpRelay;
import com.muoniumplayer.party.relay.RelayAccess;
import com.muoniumplayer.party.relay.RelayProtocol;
import com.muoniumplayer.party.MpPresence;
import com.muoniumplayer.party.MpPublicRoom;
import com.muoniumplayer.party.MpRoom;
import com.muoniumplayer.party.MpRoomPlaylists;
import com.muoniumplayer.party.MpTrack;
import com.muoniumplayer.party.MpVote;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * 一起听（mpsync 服务端房间）的面板。
 *
 * 房间、歌单、成员、在线、发现与邀请共用固定的页眉和状态行。
 * 主色短线表示当前页签。内容切页先淡出再滑入，房间页在矮视口内独立滚动。
 *
 * <h2>线程</h2>
 * {@link MpPartyClient} 的状态由网络线程推进，随时可能变，所以<b>控件不能按状态重建</b>：
 * 所有会变的文字都是 {@code Supplier}，所有位置都在 {@code setBeforeRenderCallback} 里算。
 * 控件只在用户切子页时重建一次。
 *
 */
public final class MpPartyOverlay extends NCMPanel {

    private static final double DIALOG_WIDTH = 492;
    private static final double CONTENT_TOP = 87;
    private static final double CONTENT_BOTTOM = 30;
    private static final double CONTENT_HEIGHT = 248;
    private static final double PAD = 18;

    private static final int QUEUE_ROWS = 5;
    private static final int MEMBER_ROWS = 5;
    private static final int PRESENCE_ROWS = 6;
    private static final int PUBLIC_ROWS = 4;
    private static final int INVITE_ROWS = 4;
    /** 选单页那几行：弹窗比主页矮，四行已经够把「Mu本地 + 导入 + 账号」三段各露出一条。 */
    private static final int PLAYLIST_ROWS = 4;
    private static final double PLAYLIST_STRIDE = 46.0;

    private static final double QUEUE_STRIDE = 48.0;
    private static final double MEMBER_STRIDE = 52.0;
    private static final double PRESENCE_STRIDE = 46.0;
    private static final double PUBLIC_STRIDE = 48.0;
    private static final double INVITE_STRIDE = 60.0;

    private static final int OK_COLOR = 0x53C68C;
    private static final int WARN_COLOR = 0xD5A44A;
    private static final int VIP_COLOR = 0xE0B152;

    private static final long COPIED_HINT_MILLIS = 1400L;

    /** 图标布局的四档逻辑尺寸。 */
    private static final double ICON_S = 12.0;
    private static final double ICON_M = 16.0;
    private static final double ICON_L = 20.0;
    private static final double ICON_XL = 28.0;

    /** 图标与紧跟其后的文字之间的间距。 */
    private static final double ICON_GAP = 5.0;

    /** 能力标记里文字左右各留的边距（一颗标记的宽 = 字宽 + 两枚边距）。 */
    private static final double MARK_PAD = 7.0;

    private static final double ROW_INSET = 3.0;

    private enum Page { OVERVIEW, CREATE, JOIN, INVITE, LINK, PLAYLIST, DIRECT, RELAY, OPTIONS, CONFIRM }

    private Runnable submit;
    private boolean offeringPlaylist;
    private String overviewId;
    private boolean directCreate;
    private boolean directPending;
    private boolean directWasHosting;
    private boolean directWasJoined;
    private boolean compactRoom;
    private String directDraft = "";
    private String portDraft = "";
    private int connectionRequest;
    private boolean creatingRelay;
    private MpRoom settingsSnapshot;
    private boolean confirmFromOptions;
    private String settingsRoom;
    private Source settingsSource;

    private static Source source() {
        if (MpRelay.engaged()) return Source.RELAY;
        return MpDirect.isActive() || MpDirect.isHosting() ? Source.DIRECT : Source.SERVER;
    }

    private static List<Tab> tabs() {
        return RoomNavigation.tabs(source(), MpPartyClient.inRoom(), MpPartyClient.v2());
    }

    private static String invitation() {
        MpRoom room = MpPartyClient.room();
        var relay = MpRelay.instance();
        return RoomNavigation.invitation(source(), relay == null ? "" : relay.roomCode(),
                room == null ? "" : room.code, room != null && room.channel);
    }


    private boolean closing;
    private Page page = Page.OVERVIEW;
    private Tab tab = Tab.ROOM;
    /** 已经点了、但还在等旧页淡出的目标页签。 */
    private Tab pendingTab;

    /** 弹窗入场进度，同时驱动上抬位移与整体淡入。 */
    private double presentation;
    /** 弹窗高度的逐帧值。 */
    private double dialogHeight;
    /** 横幅（投票 / 封禁）占的高度，插值的 —— 升起来那一下本身就是提示。 */
    private double bannerInset;
    /** 内容区的显隐进度：切页签时先落到 0 再换页，全程只有一页可见，不会互相压住。 */
    private double paneFade = 1.0;
    private final ExponentialFollow paneMotion = new ExponentialFollow(1);
    private final SheetClock opening = SheetClock.cascade();
    private final ExponentialFollow banner = new ExponentialFollow(0);
    private final ExponentialFollow resize = new ExponentialFollow(0);
    private int paneDirection;

    /** 当前页的输入框（没有输入框的页为 null）。 */
    private TextFieldWidget field;
    private String hint = "";
    private int hintColor;

    /**
     * 随机排入的数量菜单：挂在哪一行（歌单名），null = 收着。
     *
     * <p>同一时间只开一份 —— 它是行内「随机」按钮的二级菜单，不是一套可以叠两层的弹窗；
     * 换行再点、点遮罩、翻页、ESC，四条路都只是把它收掉。两份浮层控件的引用握在
     * {@link #shuffleScrim} / {@link #shuffleMenu} 上，收起时显式摘除，不依赖页面重建。</p>
     */
    private String shuffleMenuFor;
    /** 菜单的入场进度，驱动淡入与那一小段上浮。 */
    private double shuffleMenuPresentation;
    /** 开着的那份浮层：scrim 在先、菜单在后（后加的画在上层）。 */
    private RectWidget shuffleScrim;
    private Panel shuffleMenu;

    private long copiedAt;

    /**
     * 这帧的滚轮已经被列表吃掉了。
     *
     * <p>{@code AbstractWidget.renderWidget} 在<b>每一层</b>末尾都会派发一次滚轮，同一个 notch
     * 会顺着 overlay → dialog → pane → list 连着到四次。这个标志在最外层 {@code onRender} 里清零
     * （也就是在任何派发之前），让列表只吃第一次。</p>
     */
    private boolean wheelConsumed;

    /** 进度条正在被拖：拖动过程不下发 seek，松手那一下才发（否则全房一直重新对齐）。 */
    private boolean barDragging;
    private double barOverride = -1.0;
    /**
     * 上一帧左键是否处于按下态。
     *
     * <p>初值以及切回房间页 / 重建总览时都设为 {@code true}：从「一起听」面板点击「服务器房间」
     * 切进来时，桌面端按下即切层，进房首帧左键往往还没松开；进度条几何又与「服务器房间」卡片
     * 中上部重合（含 6px 扩大命中与 12px 入场上滑），若只看电平会把上一层的点击误吃成起拖、
     * 松手直接触发全房 seek。要求必须先见到松开后的新按下沿（{@code down && !barPrevDown}）。</p>
     */
    private boolean barPrevDown = true;

    /** {@code MpTrack} → {@code Music} 的界面级缓存：封面位置要靠 Music 算，不能每帧新建一个。 */
    private final Map<String, Music> musicCache = new HashMap<String, Music>();
    /** 已经发过下载请求的封面，避免每帧重复发起。 */
    private final Set<String> coverAsked = new HashSet<String>();

    @Override
    public void onInit() {
        showOverview();
    }

    /**
     * 直接打开到直连房间页（从「一起听」二级菜单的「直连房间」卡片跳进来）。
     * 只想看房间就点左上角的「‹ 一起听」回去——入口在跳转后仍然在。
     */
    public void openDirect() {
        directCameFromMenu = true;
        showDirectPage();
    }

    /**
     * 直接打开到中继房间页（从「一起听」二级菜单的「中继房间」卡片跳进来）。
     * 与 {@link #openDirect()} 同一条来路约定：左上角「‹ 一起听」回二级菜单。
     */
    public void openRelay() {
        directCameFromMenu = true;
        creatingRelay = false;
        showRelayPage();
    }

    /** 直连页的返回键行为：true = 上一跳来自「一起听」二级菜单。 */
    private boolean directCameFromMenu;

    /** 从直连页回到「一起听」二级菜单（同 NCMScreen 里那两颗返回键的跳法）。 */
    private void returnToMenu() {
        dispose();
        NCMScreen.getInstance().openListenTogether();
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        wheelConsumed = false;
        opening.tick();
        presentation = opening.progress();
        // Change the control tree before traversal, including when a remote host disconnects.
        if (!closing && page == Page.DIRECT) {
            if (MpDirect.isJoined() && MpPartyClient.inRoom()) showOverview();
            else if ((directWasHosting && !MpDirect.isHosting()) || (directWasJoined && !MpDirect.isJoined())
                    || (directPending && !MpDirect.isPendingJoin())) {
                showDirectPage();
                if (!MpDirect.isActive()) relayError("连接已断开，请检查地址、端口和密码");
            }
        }
        if (!closing && page == Page.OVERVIEW) {
            MpRoom current = MpPartyClient.room();
            String id = current == null ? null : current.id;
            boolean moved = !java.util.Objects.equals(overviewId, id);
            if (moved) {
                overviewId = id;
                requestTab(Tab.ROOM);
            }
            if (offeringPlaylist != MpPartyClient.playlistSupported()) {
                tab = target();
                showOverview();
            }
        }
        if (!closing && (page == Page.OPTIONS || page == Page.CONFIRM || page == Page.INVITE
                || page == Page.LINK || page == Page.PLAYLIST) && !sameSettingsRoom()) {
            closeShuffleMenu();
            showOverview();
        }
        if (!closing && page == Page.RELAY && relayPhase != relayPhase()) {
            String error = relayInstance() == null ? "" : relayInstance().lastError();
            if (MpPartyClient.inRoom() && relayPhase() != RelayPhase.PENDING) showOverview();
            else {
                showRelayPage();
                if (relayPhase == RelayPhase.IDLE && !error.isBlank()) relayError(error);
            }
        }
        super.onRender(mouseX, mouseY);
    }

    public boolean shouldClose() {
        return opening.isGone();
    }

    @Override
    protected boolean isDismissing() {
        return closing;
    }

    public void dispose() {
        if (closing) return;
        closing = true;
        resetProgressBarDrag();
        opening.requestDismiss();
    }

    public void handleEscape() {
        if (closing) return;
        // 随机菜单开着时 ESC 只收菜单：它比页面浅一层，按一次只退一层。
        if (closeShuffleMenu()) return;
        if (page == Page.CONFIRM && confirmFromOptions && sameSettingsRoom()) {
            showOptions();
        } else if ((page == Page.RELAY || page == Page.DIRECT) && directCameFromMenu) {
            returnToMenu();
        } else if (page == Page.OVERVIEW) {
            dispose();
        } else {
            showOverview();
        }
    }

    @Override
    public boolean onKeyTypedReceived(char typedChar, int keyCode) {
        // ESC 交回给 NCMScreen 的模态栈路由，别把退出键吃掉。
        if (closing || keyCode == Keyboard.KEY_ESCAPE) return false;
        // 交给「当前有焦点」的那个输入框，而不是全局 field：
        // 直连页同时有两个输入框，inputField 构造时 field 总是被后建的那个覆盖——
        // 点了端口框后 field 仍指着加入框，端口框永远收不到按键（B3）。
        // 深度遍历整棵控件树，isFocused 的输入框（TextField 点击聚焦）才收按键。
        TextFieldWidget target = focusedField(this);
        if (target != null) {
            if (submit != null && (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER)) {
                submit.run();
                return true;
            }
            target.onKeyTyped(typedChar, keyCode);
            return true;
        }
        return false;
    }

    /** 深度优先找本页里有键盘焦点的输入框；没有返回 null。 */
    private TextFieldWidget focusedField(AbstractWidget<?> host) {
        for (AbstractWidget<?> child : host.getChildren()) {
            if (child instanceof TextFieldWidget) {
                TextFieldWidget tf = (TextFieldWidget) child;
                if (tf.isFocused()) return tf;
            }
            TextFieldWidget nested = focusedField(child);
            if (nested != null) return nested;
        }
        return null;
    }

    // ──────────────────────────── 总览（页签壳） ────────────────────────────

    private void showOverview() {
        page = Page.OVERVIEW;
        submit = null;
        MpRoom current = MpPartyClient.room();
        overviewId = current == null ? null : current.id;
        offeringPlaylist = MpPartyClient.playlistSupported();
        if (!tabs().contains(tab)) tab = Tab.ROOM;
        field = null;
        pendingTab = null;
        paneFade = 1.0;
        paneMotion.jump(1);
        paneDirection = 0;
        resetProgressBarDrag();
        // 从房间打开邀请面板时，返回键回到房间。
        directCameFromMenu = false;
        getChildren().clear();

        // 0 页签条 / 1 没装服务端 / 2 房间 / 3 歌单 / 4 成员 / 5 在线 / 6 发现 / 7 邀请
        final Panel[] parts = new Panel[8];
        final Panel[] roomBoxes = new Panel[2];

        final Panel dialog = createDialog(DIALOG_WIDTH, this::targetOverviewHeight, () -> {
            boolean present = MpPartyClient.serverPresent();
            compactRoom = getHeight() < 339;
            boolean inRoom = MpPartyClient.inRoom();
            // 面板开着就算「正在看在线态」：大厅统计、邀请角标、在线页、发现页全靠这一句续命。
            MpPartyClient.touchPresence();

            if (!present) requestTab(Tab.ROOM);
            if (!tabs().contains(target())) requestTab(Tab.ROOM);
            advanceTabFade();
            bannerInset = follow(banner, targetBannerInset(), 100);

            parts[0].setHidden(!present);
            parts[1].setHidden(present);
            parts[2].setHidden(!present || tab != Tab.ROOM);
            parts[3].setHidden(!present || tab != Tab.QUEUE);
            parts[4].setHidden(!present || tab != Tab.MEMBERS);
            parts[5].setHidden(!present || tab != Tab.ONLINE);
            parts[6].setHidden(!present || tab != Tab.DISCOVER);
            parts[7].setHidden(!present || tab != Tab.INVITES);
            roomBoxes[0].getParent().setHidden(inRoom);
            roomBoxes[1].getParent().setHidden(!inRoom);

            if (!inRoom || tab != Tab.ROOM) {
                resetProgressBarDrag();
            }
        });

        buildHeader(dialog);
        parts[0] = buildTabStrip(dialog);


        parts[1] = section(dialog);
        buildNoServer(parts[1]);

        parts[2] = pane(dialog);
        roomBoxes[0] = box(parts[2]);
        buildLobby(roomBoxes[0]);
        roomBoxes[1] = box(parts[2]);
        buildRoom(roomBoxes[1]);

        parts[3] = pane(dialog);
        buildQueuePane(parts[3]);
        parts[4] = pane(dialog);
        buildMembersPane(parts[4]);
        parts[5] = pane(dialog);
        buildOnlinePane(parts[5]);
        parts[6] = pane(dialog);
        buildDiscoverPane(parts[6]);
        parts[7] = pane(dialog);
        buildInvitesPane(parts[7]);


        addStatusLine(dialog);
    }

    /** 用户想去的那一页：指示器立刻跟它走，内容等淡出结束再换 —— 指示器领先一点，观感更利落。 */
    private Tab target() {
        return pendingTab != null ? pendingTab : tab;
    }

    private void requestTab(Tab next) {
        if (!tabs().contains(next)) next = Tab.ROOM;
        if (next == tab) {
            pendingTab = null;
        } else if (next != pendingTab) {
            paneDirection = Integer.compare(tabs().indexOf(next), tabs().indexOf(tab));
            pendingTab = next;
        }
    }

    private void advanceTabFade() {
        if (pendingTab != null) {
            paneFade = follow(paneMotion, 0, 15);
            if (paneFade < .06) {
                tab = pendingTab;
                pendingTab = null;
            }
        } else {
            paneFade = follow(paneMotion, 1, 32);
        }
    }

    private double targetOverviewHeight() {
        if (!MpPartyClient.serverPresent()) return 268.0;
        return CONTENT_TOP + CONTENT_HEIGHT + CONTENT_BOTTOM + bannerInset;
    }

    /** 横幅只出现在「房间」页：封禁通知优先于投票卡，两者不会同时有意义。 */
    private double targetBannerInset() {
        if (target() != Tab.ROOM || !MpPartyClient.serverPresent()) return 0.0;
        if (MpPartyClient.isBanned()) return 62.0;
        return MpPartyClient.inRoom() && MpPartyClient.openVote() != null ? 68.0 : 0.0;
    }

    // ──────────────────────────── 标题栏 ────────────────────────────

    private void buildHeader(Panel dialog) {
        btn(dialog, () -> PartyIcons.CHEVRON_LEFT, null, null, this::returnToMenu, STYLE_GHOST,
                b -> b.setBounds(9, 14, 27, 27)).setTooltip("返回一起听");
        LabelWidget title = label(dialog, () -> {
            MpRoom room = MpPartyClient.room();
            if (room == null) return source() == Source.DIRECT ? "直连房间" : "本服与局域网";
            if (source() == Source.RELAY) return "好友房间";
            if (source() == Source.DIRECT) return "直连房间";
            return has(room.name) ? room.name : room.kindLabel();
        }, FontManager.pf24bold);
        title.setBeforeRenderCallback(() -> {
            title.setMaxWidth(Math.max(1, dialog.getWidth() - 211));
            title.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            title.setColor(SPlayerStyle.onSurface());
            title.setPosition(41, inkTop(title, 19));
        });
        LabelWidget sub = label(dialog, () -> dialog.getWidth() < 369 && MpPartyClient.inRoom()
                ? MpPartyClient.members().size() + " 人在房间" : PartyPresentation.headerSubtitle(), FontManager.pf14);
        sub.setBeforeRenderCallback(() -> {
            sub.setMaxWidth(Math.max(1, dialog.getWidth() - 211));
            sub.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            sub.setColor(secondary());
            sub.setPosition(41, inkTop(sub, 36));
        });

        btn(dialog, () -> PartyIcons.PERSON_ADD, () -> source() == Source.RELAY ? "邀请好友" : "邀请玩家",
                () -> MpPartyClient.inRoom() && (source() != Source.DIRECT || MpDirect.isHosting()),
                this::inviteMembers, STYLE_ROW_PRIMARY,
                b -> b.setBounds(dialog.getWidth() - 160, 14, 80, 27));
        btn(dialog, () -> SPlayerIcons.SETTINGS, null, null, this::showOptions, STYLE_GHOST,
                b -> b.setBounds(dialog.getWidth()-74, 14, 28, 27)).setTooltip("一起听设置");
        btn(dialog, () -> PartyIcons.CLOSE, null, null, this::dispose, STYLE_GHOST,
                b -> b.setBounds(dialog.getWidth()-42, 14, 28, 27))
                .setTooltip(() -> MpPartyClient.inRoom() ? "关闭面板，保留房间" : "关闭面板");
    }

    private void inviteMembers() {
        switch (source()) {
            case RELAY -> {
                if (!RelayAccess.openUi("invite")) openRelay();
            }
            case DIRECT -> {
                directCameFromMenu = false;
                showDirectPage();
            }
            case SERVER -> showInvitePage();
        }
    }

    private Panel buildTabStrip(Panel dialog) {
        Panel strip = new Panel();
        dialog.addChild(strip);
        strip.setBeforeRenderCallback(() -> strip.setBounds(PAD, 51, Math.max(1, dialog.getWidth() - 2*PAD), 28));
        var slide = new ExponentialFollow((Math.max(0, tabs().indexOf(target())) + .5) / tabs().size());
        var bar = new RoundedRectWidget();
        strip.addChild(bar);
        bar.setClickable(false).setRadius(1.25).setBeforeRenderCallback(() -> {
            List<Tab> order = tabs();
            int index = Math.max(0, order.indexOf(target()));
            double step = strip.getWidth() / order.size();
            double position = follow(slide, (index + .5) / order.size(), 90);
            double width = Math.min(28, step * .55);
            bar.setBounds(position * strip.getWidth() - width * .5, 26, width, 2.5);
            bar.setColor(SPlayerStyle.primary());
            bar.setAlpha(order.size() == 1 ? 0 : 1);
        });
        for (Tab item : Tab.values()) {
            var hit = new Panel();
            strip.addChild(hit);
            hit.setShouldOverrideMouseCursor(true);
            hit.onPrimaryClick(() -> tabs().contains(item), () -> requestTab(item));
            hit.setBeforeRenderCallback(() -> {
                List<Tab> order = tabs();
                int index = order.indexOf(item);
                boolean visible = index >= 0 && order.size() > 1;
                double step = strip.getWidth() / order.size();
                hit.setClickable(visible);
                hit.setAlpha(visible ? 1 : 0);
                hit.setBounds(visible ? index * step : 0, 0, visible ? step : 0, 26);
            });
            var hover = new WidgetFeedback.Pulse();
            LabelWidget text = label(hit, () -> tabTitle(item, hit.getWidth()), FontManager.pf18bold);
            text.setBeforeRenderCallback(() -> {
                hover.update(hit.isClickable() && hit.isHovering());
                text.setColor(item == target() ? SPlayerStyle.primary()
                        : mix(secondary(), SPlayerStyle.onSurface(), hover.hover()));
                text.setPosition((hit.getWidth() - text.getFont().getStringWidthD(text.getLabel())) / 2,
                        inkTop(text, 12));
            });
        }
        divider(dialog, () -> 80);
        return strip;
    }

    private static String tabTitle(Tab item, double width) {
        int count = switch (item) {
            case QUEUE -> MpPartyClient.queue().size();
            case MEMBERS -> MpPartyClient.members().size();
            case INVITES -> MpPartyClient.pendingInvites().size();
            default -> 0;
        };
        String name = switch (item) {
            case ROOM -> MpPartyClient.inRoom() ? "正在听" : "大厅";
            case QUEUE -> "歌单";
            case MEMBERS -> "成员";
            case ONLINE -> "在线";
            case DISCOVER -> "发现";
            case INVITES -> "收件箱";
        };
        return count == 0 || width < 54 ? name : name + "  " + (count > 99 ? "99+" : count);
    }

    // ──────────────────────────── 服务端未安装 ────────────────────────────

    private void buildNoServer(final Panel host) {
        final RoundedRectWidget card = card(host, 82, 138);
        final RoundedRectWidget statusPlate = new RoundedRectWidget();
        card.addChild(statusPlate);
        statusPlate.setClickable(false).setRadius(7);
        statusPlate.setGlassRim(GlassLook.Surface.PLAYER);
        statusPlate.setBeforeRenderCallback(() -> {
            statusPlate.setBounds(86, 22);
            statusPlate.setPosition(card.getWidth() - 106, 18);
            statusPlate.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND), WARN_COLOR, .28));
            statusPlate.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, .52f));
        });
        LabelWidget statusText = label(statusPlate, "未连接", FontManager.pf12bold);
        statusText.setBeforeRenderCallback(() -> statusText
                .setColor(WARN_COLOR)
                .setPosition(statusPlate.getWidth() * .5 - statusText.getWidth() * .5,
                        inkTop(statusText, statusPlate.getHeight() * .5)));

        // 「云带斜线」比警告三角准确：不是出错了，而是这台服务器上根本没有这个服务。
        icon(card, PartyIcons.CLOUD_OFF, ICON_XL, () -> 38.0, () -> 40.0, () -> WARN_COLOR);

        LabelWidget title = label(card, "本服未开启一起听", FontManager.pf18bold);
        title.setBeforeRenderCallback(() -> title
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT))
                .setMaxWidth(Math.max(1, card.getWidth() - 180))
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH)
                .setPosition(66, inkTop(title, 30.0)));

        LabelWidget detail = label(card,
                "请服主安装 mpsync 服务端，或返回一起听使用好友房间和直连。",
                FontManager.pf16);
        detail.setBeforeRenderCallback(() -> {
            detail.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            detail.setMaxWidth(Math.max(1, card.getWidth() - 86));
            detail.setWidthLimitType(LabelWidget.WidthLimitType.SCROLL);
            detail.setPosition(66, 44);
        });

        LabelWidget note = label(card, "服务端装好后，房间也可以用聊天指令 /mp 操作。", FontManager.pf16);
        note.setBeforeRenderCallback(() -> note
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT))
                .setMaxWidth(Math.max(1, card.getWidth() - 40))
                .setPosition(20, 84));

        // 连接诊断按需展开：channel 是「服务器声明了这个通道」（Paper 不会声明），
        // hello 是「服务端回过话」。两个都为 false 才真的是没装。
        boolean[] expanded = {false};
        btn(card, () -> PartyIcons.INFO, () -> expanded[0] ? "收起" : "连接诊断", null,
                () -> expanded[0] = !expanded[0], STYLE_PLAIN, b -> b.setBounds(20, 101, 86, 26));
        LabelWidget probe = label(card, () -> expanded[0] ? MpPartyClient.diag() : "", FontManager.pf16);
        probe.setBeforeRenderCallback(() -> {
            probe.setColor(secondary());
            probe.setMaxWidth(Math.max(1, card.getWidth() - 135));
            probe.setPosition(115, inkTop(probe, 114));
        });
    }

    // ──────────────────────────── 房间页 · 横幅（投票 / 封禁） ────────────────────────────

    /**
     * 顶部横幅：封禁通知与投票卡共用同一个位置。
     *
     * <p>整块高度由 {@link #bannerInset} 插值撑开，出现 / 消失时底下的内容是滑下去 / 收回来的，
     * 不会「闪」一下。没有内容时高度为 0，卡片自己也会被 alpha 收掉。</p>
     */
    private void buildBanner(final Panel host) {
        final RoundedRectWidget card = new RoundedRectWidget();
        host.addChild(card);
        card.setClickable(false).setRadius(12).setBeforeRenderCallback(() -> {
            boolean banned = MpPartyClient.isBanned();
            card.setBounds(Math.max(1, host.getWidth() - PAD * 2), Math.max(1, bannerInset - 8));
            card.setPosition(PAD, 0);
            card.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                    banned ? ERROR_COLOR : NCMScreen.getColor(NCMScreen.ColorType.ACCENT), .14));
            card.setAlpha((float) clamp01(bannerInset / 44.0));
        });
        stroke(card, 12, () -> MpPartyClient.isBanned() ? ERROR_COLOR
                : NCMScreen.getColor(NCMScreen.ColorType.ACCENT), () -> .45);

        LabelWidget headline = label(card, () -> {
            if (MpPartyClient.isBanned()) return "你被禁止使用一起听";
            MpVote vote = MpPartyClient.openVote();
            return vote == null ? "" : vote.headline;
        }, FontManager.pf12bold);
        headline.setBeforeRenderCallback(() -> {
            headline.setColor(MpPartyClient.isBanned() ? ERROR_COLOR
                    : NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            headline.setMaxWidth(Math.max(1, card.getWidth() - 180));
            headline.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            headline.setPosition(18, 9);
        });

        LabelWidget sub = label(card, () -> {
            if (MpPartyClient.isBanned()) {
                String reason = MpPartyClient.banReason();
                String left = MpPartyClient.banRemaining();
                return (has(reason) ? reason : "未说明原因") + (has(left) ? "  ·  剩余 " + left : "");
            }
            MpVote vote = MpPartyClient.openVote();
            if (vote == null) return "";
            return vote.kindLabel() + "  ·  " + vote.tallyLabel() + "  ·  " + vote.remainingLabel();
        }, FontManager.pf10bold);
        sub.setBeforeRenderCallback(() -> {
            sub.setColor(MpPartyClient.isBanned() ? ERROR_COLOR
                    : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            sub.setMaxWidth(Math.max(1, card.getWidth() - 180));
            sub.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            sub.setPosition(18, 28);
        });

        // 倒计时条：宽度按 MpVote.progress() 收缩，收完就是投票结束。
        final RoundedRectWidget track = new RoundedRectWidget();
        card.addChild(track);
        track.setClickable(false).setRadius(2).setBeforeRenderCallback(() -> {
            boolean show = !MpPartyClient.isBanned() && MpPartyClient.openVote() != null;
            track.setBounds(Math.max(1, card.getWidth() - 36), 3);
            track.setPosition(18, 46);
            track.setColor(NCMScreen.getColor(NCMScreen.ColorType.BORDER));
            track.setAlpha(show ? .6f : 0f);
        });
        final RoundedRectWidget fill = new RoundedRectWidget();
        fill.setRadius(2);
        track.addChild(fill);
        fill.setClickable(false).setBeforeRenderCallback(() -> {
            MpVote vote = MpPartyClient.openVote();
            double percent = vote == null ? 0.0 : vote.progress();
            fill.setColor(NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
            fill.setBounds(Math.max(0.001, percent * track.getWidth()), 3);
            fill.setPosition(0, 0);
        });

        btn(card, () -> PartyIcons.CHECK, () -> "同意", MpPartyOverlay::voteOpen, () -> {
            MpVote vote = MpPartyClient.openVote();
            if (vote != null) MpPartyClient.castVote(vote.voteId, true);
        }, STYLE_ROW_PRIMARY, b -> {
            b.setBounds(60, 26);
            b.setPosition(Math.max(1, card.getWidth() - 18 - 60 - 8 - 60), 12);
        });

        btn(card, () -> PartyIcons.CLOSE, () -> "反对", MpPartyOverlay::voteOpen, () -> {
            MpVote vote = MpPartyClient.openVote();
            if (vote != null) MpPartyClient.castVote(vote.voteId, false);
        }, STYLE_ROW_DANGER, b -> {
            b.setBounds(60, 26);
            b.setPosition(Math.max(1, card.getWidth() - 18 - 60), 12);
        });
    }

    private static boolean voteOpen() {
        MpVote vote = MpPartyClient.openVote();
        return vote != null && !vote.closed && !MpPartyClient.isBanned();
    }

    // ──────────────────────────── 房间页 · 大厅态 ────────────────────────────

    private void buildLobby(Panel host) {
        buildBanner(host);
        var stage = new Panel();
        host.addChild(stage);
        stage.setBeforeRenderCallback(() -> stage.setBounds(PAD, bannerInset, host.getWidth()-2*PAD, 246));
        var art = new ListeningArtwork(stage, false);
        art.setBeforeRenderCallback(() -> art.setBounds(0, 5, stage.getWidth(), 77));
        var title = label(stage, () -> MpPartyClient.isBanned() ? "暂时无法加入房间" :
                source() == Source.DIRECT ? "正在等待房间就绪" : "和本服玩家一起听", FontManager.pf24bold);
        title.setBeforeRenderCallback(() -> title.setColor(SPlayerStyle.onSurface()).setPosition(
                (stage.getWidth()-title.getFont().getStringWidthD(title.getLabel()))/2, inkTop(title, 98)));
        var description = label(stage, () -> PartyPresentation.lobbyHint(
                MpPartyClient.isBanned(), MpPartyClient.v2(), MpPartyClient.channelEnabled()), FontManager.pf16);
        description.setBeforeRenderCallback(() -> {
            double width = stage.getWidth() - 12;
            description.setColor(secondary());
            description.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            description.setMaxWidth(width);
            description.setPosition((stage.getWidth() - Math.min(width,
                    description.getFont().getStringWidthD(description.getLabel()))) / 2, inkTop(description, 119));
        });
        BooleanSupplier server = () -> source() == Source.SERVER && !MpPartyClient.inRoom() && !MpPartyClient.isBanned();
        btn(stage, () -> PartyIcons.ADD, () -> "创建房间", server, this::showCreatePage, STYLE_PRIMARY,
                b -> b.setBounds(0, 141, (stage.getWidth()-10)/2, 34));
        btn(stage, () -> PartyIcons.KEY, () -> "输入本服邀请码", server, this::showJoinPage, STYLE_PLAIN,
                b -> b.setBounds(stage.getWidth()/2+5, 141, (stage.getWidth()-10)/2, 34));
        btn(stage, () -> PartyIcons.CHANNEL, () -> "进入频道",
                () -> server.getAsBoolean() && MpPartyClient.channelEnabled(), MpPartyClient::joinChannel,
                STYLE_GHOST, b -> b.setBounds(0, 190, (stage.getWidth()-10)/2, 30));
        btn(stage, () -> PartyIcons.MAIL_UNREAD, () -> "接受邀请",
                () -> server.getAsBoolean() && has(MpPartyClient.inviteCode()),
                () -> MpPartyClient.joinRoom(MpPartyClient.inviteCode()), STYLE_ROW_PRIMARY,
                b -> b.setBounds(stage.getWidth()/2+5, 190, (stage.getWidth()-10)/2, 30));
        btn(stage, () -> PartyIcons.LOGOUT, () -> "断开直连", () -> source() == Source.DIRECT,
                () -> { MpDirect.close(); returnToMenu(); }, STYLE_ROW_DANGER,
                b -> b.setBounds((stage.getWidth()-120)/2, 190, 120, 30));
        var info = label(stage, () -> {
            if (has(MpPartyClient.inviteCode())) return "来自 " + MpPartyClient.inviteFrom() + " 的房间邀请";
            if (!MpPartyClient.v2() || MpPartyClient.channelEnabled()) return "";
            return "公开房间  " + MpPartyClient.publicRooms().size() + "     ·     待处理邀请  " + MpPartyClient.pendingInvites().size();
        }, FontManager.pf14);
        info.setBeforeRenderCallback(() -> {
            info.setMaxWidth(stage.getWidth());
            info.setColor(secondary());
            info.setPosition(Math.max(0, (stage.getWidth()-info.getFont().getStringWidthD(info.getLabel()))/2),
                    inkTop(info, has(MpPartyClient.inviteCode()) ? 235 : 211));
        });
    }

    private void buildRoom(final Panel host) {
        buildBanner(host);
        buildHeroCard(host);
        buildTransportRow(host);
        buildRoomActions(host);
    }

    /** 唱片与曲目信息共用一个视区，外层留出完整的横向拖动区域。 */
    private void buildHeroCard(Panel host) {
        var card = new RoundedRectWidget();
        host.addChild(card);
        card.setClickable(false).setBeforeRenderCallback(() -> {
            card.setBounds(PAD, bannerInset + 4, Math.max(1, host.getWidth() - 2*PAD), compactRoom ? 86 : 128);
            card.setFillAlpha(0);
        });
        buildCover(card);

        var title = label(card, () -> {
            MpTrack song = MpPartyClient.currentTrack();
            if (song != null) return song.name;
            return MpPartyClient.waitingUrl() ? "正在准备播放…" : "还没有人在放歌";
        }, FontManager.pf28bold);
        var artist = label(card, () -> {
            MpTrack song = MpPartyClient.currentTrack();
            if (song == null) return canRequest() ? "点一首歌，大家就能一起听" : "等待房主点歌";
            return has(song.artist) ? song.artist : "未知歌手";
        }, FontManager.pf18);
        var state = label(card, () -> {
            if (MpPartyClient.selfPaused()) return "已暂停自己的收听";
            MpTrack song = MpPartyClient.currentTrack();
            if (song == null) return "";
            return (MpPartyClient.playing() ? "正在播放" : "全房暂停")
                    + (has(song.requesterName) ? "   ·   " + song.requesterName + " 点播" : "");
        }, FontManager.pf14);
        trackLine(card, title, 25, SPlayerStyle::onSurface);
        trackLine(card, artist, 47, MpPartyOverlay::secondary);
        trackLine(card, state, 70, SPlayerStyle::primary);
        buildProgressBar(card, host.getParent());
        var now = label(card, () -> mmss(displayPositionMs()), FontManager.pf14);
        now.setBeforeRenderCallback(() -> now.setColor(secondary()).setPosition(2, inkTop(now, card.getHeight()-9)));
        var total = label(card, () -> mmss(MpPartyClient.durationMs()), FontManager.pf14);
        total.setBeforeRenderCallback(() -> total.setColor(secondary())
                .setPosition(card.getWidth() - total.getWidth() - 2, inkTop(total, card.getHeight()-9)));
    }

    private void trackLine(RoundedRectWidget card, LabelWidget text, double center, IntSupplier tint) {
        text.setBeforeRenderCallback(() -> {
            text.setColor(tint.getAsInt());
            text.setMaxWidth(Math.max(1, card.getWidth() - (compactRoom ? 81 : 114)));
            text.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            text.setPosition(compactRoom ? 75 : 108, inkTop(text, compactRoom ? center * .72 - 3 : center));
        });
    }

    /** 在播封面：底下垫一块占位面，纹理没到之前不会是个洞。 */
    private void buildCover(final RoundedRectWidget card) {
        final RoundedRectWidget placeholder = new RoundedRectWidget();
        card.addChild(placeholder);
        placeholder.setClickable(false).setRadius(12).setBeforeRenderCallback(() -> {
            double side = compactRoom ? 54 : 86;
            placeholder.setBounds(side, side);
            placeholder.setPosition(3, 4);
            placeholder.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
        });

        var record = new ListeningArtwork(placeholder, true);
        record.setBeforeRenderCallback(() -> record.setBounds(2, 2, placeholder.getWidth()-4, placeholder.getHeight()-4));
        final RoundedImageWidget cover = new RoundedImageWidget(
                () -> coverLocation(MpPartyClient.currentTrack(), true), 0, 0, 86, 86);
        placeholder.addChild(cover);
        cover.setClickable(false).setLinearFilter(true).setRadius(12);
        cover.fadeIn().setBeforeRenderCallback(() -> {
            cover.setBounds(placeholder.getWidth(), placeholder.getHeight());
            cover.setPosition(0, 0);
        });
        stroke(placeholder, 12, () -> NCMScreen.getColor(NCMScreen.ColorType.BORDER), () -> .5);
    }

    /**
     * 房间进度条。拖动时只改本地显示值，松手那一帧才下发一条 {@code seek}：
     * 服务端会把它广播给全房，每帧都发等于让所有人的播放器一直重新对齐。
     */
    private void buildProgressBar(final RoundedRectWidget card, AbstractWidget<?> viewport) {
        final double[] hover = new double[1];
        final RoundedRectWidget track = new RoundedRectWidget() {

            @Override
            public void onRender(double mouseX, double mouseY) {
                super.onRender(mouseX, mouseY);

                double fraction = this.getWidth() <= 0 ? 0.0 : clamp01((mouseX - this.getX()) / this.getWidth());
                // 手动轮询按键不会经过 ScrollPanel 的点击裁剪。只有视口内的新按压能起拖。
                boolean visibleHit = this.testHovered(mouseX, mouseY, 6)
                        && isHovered(mouseX, mouseY, viewport.getX(), viewport.getY(), viewport.getWidth(), viewport.getHeight());
                double commit = stepProgressBar(Mouse.isButtonDown(0), visibleHit,
                        !closing && MpPartyClient.hasControl() && MpPartyClient.durationMs() > 0L, fraction);
                if (commit >= 0.0) {
                    MpPartyClient.seek((long) (commit * MpPartyClient.durationMs()));
                }
            }
        };
        card.addChild(track);
        track.setRadius(2).setShouldOverrideMouseCursor(true).setBeforeRenderCallback(() -> {
            boolean can = MpPartyClient.hasControl() && MpPartyClient.durationMs() > 0L;
            hover[0] = WidgetFeedback.approach((float) hover[0], can && (track.isHovering() || barDragging) ? 1 : 0);
            track.setColor(NCMScreen.getColor(NCMScreen.ColorType.BORDER));
            track.setBounds(Math.max(1, card.getWidth() - 4), 3);
            track.setPosition(2, card.getHeight()-26);
        });

        final RoundedRectWidget fill = new RoundedRectWidget();
        fill.setRadius(2);
        track.addChild(fill);
        fill.setClickable(false).setBeforeRenderCallback(() -> {
            int base = MpPartyClient.selfPaused() ? WARN_COLOR
                    : NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
            fill.setColor(base);
            fill.setBounds(Math.max(0.001, playedPercent() * track.getWidth()), 3);
            fill.setPosition(0, 0);
        });

        // 把手：能拖的时候才浮出来，拖着的时候略微变大 —— 不可拖时进度条就该像一条静态的线。
        final RoundedRectWidget knob = new RoundedRectWidget();
        track.addChild(knob);
        knob.setClickable(false).setBeforeRenderCallback(() -> {
            double size = 8.0 + hover[0] * 3.0;
            knob.setRadius(size * .5);
            knob.setBounds(size, size);
            knob.setPosition(playedPercent() * track.getWidth() - size * .5, 1.5 - size * .5);
            knob.setColor(NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
            knob.setAlpha((float) (hover[0] * .95));
        });
    }

    void resetProgressBarDrag() {
        barDragging = false;
        barOverride = -1.0;
        barPrevDown = true;
    }

    /**
     * 推进一帧房间进度条的拖动状态。
     *
     * @return 松手确认跳转时返回 {@code [0, 1]} 的目标进度比；其余帧返回 {@code -1.0}
     */
    double stepProgressBar(boolean down, boolean hovered, boolean controller, double pointerFraction) {
        boolean pressEdge = down && !barPrevDown;
        barPrevDown = down;
        if (!controller) {
            barDragging = false;
            barOverride = -1.0;
            return -1.0;
        }
        if (!barDragging && pressEdge && hovered) {
            barDragging = true;
        }
        if (barDragging) {
            barOverride = clamp01(pointerFraction);
            if (!down) {
                barDragging = false;
                double target = barOverride;
                barOverride = -1.0;
                return target;
            }
        }
        return -1.0;
    }

    boolean isBarDragging() {
        return barDragging;
    }

    private double playedPercent() {
        long duration = MpPartyClient.durationMs();
        if (barOverride >= 0.0) return clamp01(barOverride);
        if (duration <= 0L) return 0.0;
        return clamp01(displayPositionMs() / (double) duration);
    }

    private long displayPositionMs() {
        if (barOverride >= 0.0) return (long) (barOverride * MpPartyClient.durationMs());
        return MpPartyClient.positionMs();
    }

    /**
     * 上一曲 / 播放暂停 / 下一曲 / 循环模式 / 清空歌单。
     *
     * <p>频道里的普通成员按「下一曲」不是切歌，而是<b>发起切歌投票</b> —— 服务端只认投票结果，
     * 这里提前把语义摆出来，免得按下去以为没反应。</p>
     */
    private static boolean canRequest() {
        return MpPartyClient.inRoom() && (MpPartyClient.hasControl() || MpPartyClient.membersCanEnqueue());
    }

    private void buildTransportRow(Panel host) {
        // 控制者操作全房播放，其他人只暂停自己。角色变化时先换按钮，再接受该角色的点击。
        Panel controls = transportGroup(host, true);
        Panel visitor = transportGroup(host, false);
        btn(controls, MpPartyOverlay::repeatGlyph, null, MpPartyClient::hasControl, () -> {
            MpRoom room = MpPartyClient.room();
            if (room != null) MpPartyClient.setRepeat("off".equals(room.repeat) ? "one"
                    : "one".equals(room.repeat) ? "all" : "off");
        }, STYLE_GHOST, b -> b.setBounds(0, 5, 34, 32)).setTooltip(() -> {
            MpRoom room = MpPartyClient.room();
            return room == null ? "" : room.repeatLabel();
        });
        btn(controls, () -> PartyIcons.SKIP_PREVIOUS, null, MpPartyClient::hasControl, MpPartyClient::prev,
                STYLE_GHOST, b -> b.setBounds(controls.getWidth()/2 - 76, 4, 34, 34)).setTooltip("上一曲");
        btn(controls, () -> MpPartyClient.playing() ? PartyIcons.PAUSE : PartyIcons.PLAY, null,
                MpPartyClient::hasControl, () -> {
                    if (MpPartyClient.playing()) MpPartyClient.pause();
                    else MpPartyClient.resume();
                }, STYLE_PRIMARY, b -> b.setBounds(controls.getWidth()/2 - 21, 0, 42, 42))
                .setTooltip(() -> MpPartyClient.playing() ? "暂停全房播放" : "全房播放");
        btn(controls, () -> PartyIcons.SKIP_NEXT, null, MpPartyClient::hasControl, MpPartyClient::next,
                STYLE_GHOST, b -> b.setBounds(controls.getWidth()/2 + 42, 4, 34, 34)).setTooltip("下一曲");
        btn(controls, () -> PartyIcons.SYNC, null, MpPartyClient::inRoom, MpPartyClient::sync,
                STYLE_GHOST, b -> b.setBounds(controls.getWidth() - 34, 5, 34, 32)).setTooltip("同步到房间进度");

        btn(visitor, () -> MpPartyClient.selfPaused() ? PartyIcons.PLAY : PartyIcons.PAUSE,
                () -> MpPartyClient.selfPaused() ? "继续收听" : "只暂停自己",
                () -> MpPartyClient.inRoom() && !MpPartyClient.hasControl(), MpPartyClient::toggleSelfPause,
                STYLE_PRIMARY, b -> visitorButton(visitor, b, 0));
        btn(visitor, () -> PartyIcons.SYNC, () -> "同步进度", MpPartyClient::inRoom, MpPartyClient::sync,
                STYLE_PLAIN, b -> visitorButton(visitor, b, 1));
        btn(visitor, () -> PartyIcons.VOTE, () -> "投票切歌",
                () -> MpPartyClient.inChannel() && !MpPartyClient.hasControl(), MpPartyClient::startSkipVote,
                STYLE_GHOST, b -> visitorButton(visitor, b, 2));
    }

    private Panel transportGroup(Panel host, boolean control) {
        var group = new Panel();
        host.addChild(group);
        group.setBeforeRenderCallback(() -> {
            group.setBounds(PAD, bannerInset + (compactRoom ? 93 : 135), Math.max(1, host.getWidth() - PAD*2), 42);
            boolean show = control == MpPartyClient.hasControl();
            group.setAlpha(show ? 1 : 0);
            for (var child : group.getChildren()) child.setHidden(!show);
        });
        return group;
    }

    private static void visitorButton(Panel group, RoundedButtonWidget b, int index) {
        int count = MpPartyClient.inChannel() ? 3 : 2;
        double step = Math.min(123, group.getWidth() / count);
        b.setBounds((group.getWidth() - count * step) / 2 + index * step + 3, 4, Math.max(1, step - 6), 34);
    }

    private void buildRoomActions(Panel host) {
        divider(host, () -> bannerInset + (compactRoom ? 149 : 191));
        var queue = new Panel();
        host.addChild(queue);
        queue.setShouldOverrideMouseCursor(true);
        queue.onPrimaryClick(MpPartyClient::inRoom, () -> requestTab(Tab.QUEUE));
        queue.setBeforeRenderCallback(() -> queue.setBounds(PAD, bannerInset + (compactRoom ? 155 : 197),
                Math.max(1, host.getWidth() - 2*PAD - 96), 46));
        icon(queue, PartyIcons.QUEUE_MUSIC, 17, () -> 10, () -> 23, MpPartyOverlay::secondary);
        var next = label(queue, () -> {
            List<MpTrack> songs = MpPartyClient.queue();
            return songs.isEmpty() ? "歌单还是空的" : songs.get(0).name;
        }, FontManager.pf18bold);
        next.setBeforeRenderCallback(() -> {
            next.setMaxWidth(Math.max(1, queue.getWidth()-32));
            next.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            next.setColor(queue.isHovering() ? SPlayerStyle.primary() : SPlayerStyle.onSurface());
            next.setPosition(29, inkTop(next, 31));
        });
        var kicker = label(queue, () -> "接下来  ·  " + MpPartyClient.queue().size() + " 首", FontManager.pf14);
        kicker.setBeforeRenderCallback(() -> kicker.setColor(secondary()).setPosition(29, inkTop(kicker, 14)));
        btn(host, () -> PartyIcons.ADD, () -> "链接点歌", MpPartyOverlay::canRequest, this::showLinkPage,
                STYLE_ROW_PRIMARY, b -> b.setBounds(host.getWidth()-PAD-89, bannerInset + (compactRoom ? 162 : 204), 89, 32));
    }

    // ──────────────────────────── 页内通用件 ────────────────────────────

    /**
     * 每一页顶上的一行标题。
     *
     * <p>左边一句主语（多少首 / 多少人），右边一句右对齐的补充（上限、翻页提示、管理员命令）。
     * 两句都是<b>字号与字重</b>分级，不靠背景块划区域 —— 页里已经有一堆行卡片了，
     * 再套一层容器就成了灰块叠灰块。</p>
     */
    private void paneHeader(final Panel host, final Supplier<String> title, final Supplier<String> aside,
                            final IntSupplier asideColor, final double top) {
        LabelWidget head = label(host, title, FontManager.pf18bold);
        head.setBeforeRenderCallback(() -> {
            head.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            head.setMaxWidth(Math.max(1, host.getWidth() - PAD * 2 - 240));
            head.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            head.setPosition(PAD, top);
        });

        LabelWidget note = label(host, aside, FontManager.pf12bold);
        note.setBeforeRenderCallback(() -> {
            note.setColor(asideColor.getAsInt());
            note.setMaxWidth(300);
            note.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            note.setPosition(Math.max(1, host.getWidth() - PAD - note.getWidth()), top + 4);
        });
    }

    /**
     * 空列表时的提示：一枚大图标 + 一句话，<b>整组水平居中</b>。
     *
     * <p>原来是贴着左边的一行灰字，位置和列表行完全一样，看着像「第一行渲染坏了」。空状态是这
     * 页唯一的内容，它就该在正中间。列表本身在它上面，行是透明的，不会互相压住。</p>
     */
    private void emptyNote(final Panel host, final String glyph, final Supplier<String> text,
                           final BooleanSupplier show, final double top) {
        final double[] fade = new double[1];

        // 图标的 alpha 跟着下面那句话一起走：两件东西同时出现、同时消失才像一个空状态。
        icon(host, glyph, ICON_XL, () -> host.getWidth() * .5, () -> top + 14.0,
                MpPartyOverlay::secondary, () -> fade[0] * .55);

        LabelWidget note = label(host, text, FontManager.pf16);
        note.setBeforeRenderCallback(() -> {
            fade[0] = WidgetFeedback.approach((float) fade[0], show.getAsBoolean() ? 1 : 0);
            note.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            note.setMaxWidth(Math.max(1, host.getWidth() - PAD * 4));
            note.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            note.setPosition((host.getWidth() - note.getWidth()) * .5, top + 40.0);
            note.setAlpha((float) fade[0]);
        });
    }

    /** 一页底部的一句说明。前面一枚信息圆：一行灰字很容易被当成上面列表的一部分。 */
    private void paneTip(final Panel host, final Supplier<String> text, final IntSupplier color,
                         final DoubleSupplier top) {
        icon(host, PartyIcons.INFO, ICON_S, () -> PAD + ICON_S * .5,
                () -> top.getAsDouble() + 6.0, color);

        LabelWidget tip = label(host, text, FontManager.pf16);
        tip.setBeforeRenderCallback(() -> {
            tip.setColor(color.getAsInt());
            tip.setMaxWidth(Math.max(1, host.getWidth() - PAD * 2 - ICON_S - ICON_GAP));
            tip.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            tip.setPosition(PAD + ICON_S + ICON_GAP, inkTop(tip, top.getAsDouble() + 6.0));
        });
    }

    /** 顺序和循环模式沿用底栏图标。 */
    private static String repeatGlyph() {
        MpRoom room = MpPartyClient.room();
        String mode = room == null || room.repeat == null ? "off" : room.repeat;
        if ("one".equals(mode)) return PartyIcons.REPEAT_ONE;
        if ("all".equals(mode)) return PartyIcons.REPEAT;
        return SPlayerIcons.PLAY_ORDER;
    }

    /** 页眉里判断「要不要提示能滚」用的当前可见行数；列表还没建好时按最大值算。 */
    private static int shown(final ListView[] shelf) {
        return shelf[0] == null ? Integer.MAX_VALUE : shelf[0].rows();
    }

    private static int secondary() {
        return NcmExpressivePalette.live().muted() & 0xFFFFFF;
    }

    // ──────────────────────────── 歌单页 ────────────────────────────

    private void buildQueuePane(final Panel host) {
        // 列表是下面才建的，页眉那句「滚轮翻页」要按<b>这一帧真正画了几行</b>来判断，
        // 所以先留一个格子，建好之后填进去。
        final ListView[] shelf = new ListView[1];
        paneHeader(host, () -> {
            int size = MpPartyClient.queue().size();
            return size > 0 ? "待播 " + size + " 首" : "一起听歌单";
        }, () -> {
            StringBuilder sb = new StringBuilder();
            MpRoom room = MpPartyClient.room();
            if (room != null && room.perMemberCap > 0) {
                sb.append("每人同时最多 ").append(room.perMemberCap).append(" 首");
            }
            // 挂着几张歌单要说出来：一张 100 首的单子灌进来之后，队列里「谁的排队歌在前面」这件事
            // 全靠行副标题那一句「歌单 …」，而页眉给一个总数才看得出这批是分几次倒进来的。
            int lists = MpPartyClient.playlistLabelsInQueue().size();
            if (lists > 0) {
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append("含 ").append(lists).append(" 张歌单");
            }
            if (MpPartyClient.queue().size() > shown(shelf)) {
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append("滚轮翻页");
            }
            return sb.toString();
        }, MpPartyOverlay::secondary, 0);

        emptyNote(host, PartyIcons.QUEUE_MUSIC, () -> MpPartyClient.membersCanEnqueue()
                ? "歌单是空的。在播放器里点「下一首播放」，或者用下面的「链接点歌」。"
                : "歌单是空的。这个房间只有房主与管理员可以点歌。",
                () -> MpPartyClient.queue().isEmpty(), 40.0);

        final ListView list = listView(host, () -> 26.0, QUEUE_ROWS, QUEUE_STRIDE,
                () -> MpPartyClient.queue().size(), 40.0);
        shelf[0] = list;
        for (int index = 0; index <= QUEUE_ROWS; index++) {
            buildQueueRow(list, index);
        }

        // 底部那一排按钮是<b>按数量平分宽度</b>的，因为「播放歌单」这颗只在服务端支持时才出现：
        // 老服务端上是三颗、支持了是四颗，写死三份坐标的话，少一颗就留下一块谁都不属于的空位。
        final List<String> labels = new ArrayList<String>();
        final List<String> glyphs = new ArrayList<String>();
        final List<Runnable> actions = new ArrayList<Runnable>();
        final List<BooleanSupplier> enabled = new ArrayList<BooleanSupplier>();
        final List<Integer> styles = new ArrayList<Integer>();

        labels.add("链接点歌");
        glyphs.add(PartyIcons.LINK);
        actions.add(this::showLinkPage);
        enabled.add(MpPartyOverlay::canRequest);
        styles.add(STYLE_PRIMARY);

        if (MpPartyClient.playlistSupported()) {
            // 出现条件只看「这台服务端认不认这个 op、在不在房间、是不是频道」，<b>不看权限</b>：
            // 看得见但置灰，别人才知道功能是有的、只是这台服务器把它收给了管理组；
            // 直接藏掉的话，普通成员会以为这局房间坏了。
            labels.add("播放歌单");
            glyphs.add(PartyIcons.QUEUE_MUSIC);
            actions.add(this::showPlaylistPage);
            enabled.add(MpPartyClient::canPlaylist);
            styles.add(STYLE_GHOST);
        }

        labels.add("同步一次");
        glyphs.add(PartyIcons.SYNC);
        actions.add(MpPartyClient::sync);
        enabled.add(null);
        styles.add(STYLE_GHOST);

        labels.add("清空歌单");
        glyphs.add(PartyIcons.SWEEP);
        actions.add(() -> confirmAction(true));
        enabled.add(MpPartyClient::hasControl);
        styles.add(STYLE_GHOST);

        final int count = labels.size();
        for (int index = 0; index < count; index++) {
            final int slot = index;
            final String glyph = glyphs.get(slot);
            final String label = labels.get(slot);
            final Runnable action = actions.get(slot);
            final BooleanSupplier gate = enabled.get(slot);
            btn(host, () -> glyph, () -> label, gate, action, styles.get(slot).intValue(), b -> {
                double total = Math.max(1, host.getWidth() - PAD * 2);
                double w = (total - 8 * (count - 1)) / count;
                b.setBounds(w, 32);
                // 贴着页面底边，而不是写死的 272：弹窗被视口夹矮时这排按钮要跟着上来。
                b.setPosition(PAD + (w + 8) * slot, host.getHeight() - 34);
            });
        }
    }

    /**
     * 歌单里的一行：封面 + 歌名 + 副行 + 时长 + 三颗行内按钮。
     *
     * <p>封面是这一版的关键改动：{@code MpTrack.cover} 本来就在协议里，画出来之后这一列
     * 才有节奏，而不是五条等宽的灰字。</p>
     */
    private void buildQueueRow(final ListView list, final int slot) {
        final Row bg = row(list, slot, QUEUE_STRIDE, 44.0, () -> queueAt(list, slot) != null);

        final RoundedRectWidget art = new RoundedRectWidget();
        bg.addChild(art);
        art.setClickable(false).setRadius(7).setBeforeRenderCallback(() -> {
            art.setBounds(32, 32);
            art.setPosition(10, 6);
            art.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
        });

        // 以前是歌名首字（pf 字体里没有 U+266A，画出来是空盒子）；现在有 party-icons 了。
        icon(art, PartyIcons.NOTE, ICON_M, () -> 16.0, () -> 16.0,
                MpPartyOverlay::secondary).setAlpha(.45f);

        final RoundedImageWidget cover = new RoundedImageWidget(
                () -> coverLocation(queueAt(list, slot), false), 0, 0, 32, 32);
        art.addChild(cover);
        cover.setClickable(false).setLinearFilter(true).setRadius(7);
        cover.fadeIn().setBeforeRenderCallback(() -> {
            cover.setBounds(32, 32);
            cover.setPosition(0, 0);
        });

        LabelWidget title = label(bg, () -> PartyPresentation.queueTitle(
                queueAt(list, slot), list.base() + slot), FontManager.pf16bold);
        title.setBeforeRenderCallback(() -> {
            title.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            title.setMaxWidth(Math.max(1, bg.getWidth() - 230));
            title.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            title.setPosition(52, 9);
        });

        LabelWidget sub = label(bg, () -> PartyPresentation.queueSubtitle(queueAt(list, slot)), FontManager.pf12bold);
        sub.setBeforeRenderCallback(() -> {
            // 有标记时用强调色：这一行会在整列灰字里跳出来，用户一眼就能看到「这首已经准备好了」。
            MpTrack track = queueAt(list, slot);
            sub.setColor(track != null && track.planReady
                    ? NCMScreen.getColor(NCMScreen.ColorType.ACCENT) : secondary());
            sub.setMaxWidth(Math.max(1, bg.getWidth() - 230));
            sub.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            sub.setPosition(52, 26);
        });

        LabelWidget length = label(bg, () -> {
            MpTrack track = queueAt(list, slot);
            return track == null || track.durationMs <= 0L ? "" : mmss(track.durationMs);
        }, FontManager.pf12bold);
        length.setBeforeRenderCallback(() -> {
            length.setColor(secondary());
            // 按墨迹居中：时长是纯数字，只有大写高度，按行盒摆会比同一行按钮上的中文高好几像素。
            length.setPosition(Math.max(1, bg.getWidth() - 122 - length.getWidth()), inkTop(length, 22.0));
        });

        final Panel tools = rowTools(bg);

        // 行内三颗改成纯图标：插播 / 置顶 / 移除都是通用的播放器手势，图标比两个汉字好认，
        // 也把宽度还给了歌名（maxWidth 少扣 34）。语义在页脚那句提示里写着。
        btn(tools, () -> PartyIcons.PLAY_NEXT, null,
                () -> queueAt(list, slot) != null && MpPartyClient.hasControl(), () -> {
            MpTrack track = queueAt(list, slot);
            if (track != null) MpPartyClient.playEntry(track.entryId);
        }, STYLE_ROW, b -> {
            b.setBounds(28, 24);
            b.setPosition(bg.getWidth() - 106, 10);
        }).setTooltip("插播");

        btn(tools, () -> PartyIcons.TOP, null,
                () -> queueAt(list, slot) != null && MpPartyClient.hasControl(), () -> {
            MpTrack track = queueAt(list, slot);
            if (track != null) MpPartyClient.moveEntry(track.entryId, 0);
        }, STYLE_ROW, b -> {
            b.setBounds(28, 24);
            b.setPosition(bg.getWidth() - 72, 10);
        }).setTooltip("置顶");

        // 移除对「自己点的那一首」也开放：服务端仍会再校验一次权限。
        btn(tools, () -> PartyIcons.CLOSE, null, () -> {
            MpTrack track = queueAt(list, slot);
            if (track == null) return false;
            if (MpPartyClient.hasControl()) return true;
            MpMember me = MpPartyClient.self();
            return me != null && me.name != null && me.name.equals(track.requesterName);
        }, () -> {
            MpTrack track = queueAt(list, slot);
            if (track != null) MpPartyClient.removeEntry(track.entryId);
        }, STYLE_ROW_DANGER, b -> {
            b.setBounds(28, 24);
            b.setPosition(bg.getWidth() - 38, 10);
        }).setTooltip("移除");
    }

    /** 歌单第 {@code slot} 个槽位当前对应的曲目；这一槽空着时返回 null。 */
    private MpTrack queueAt(final ListView list, final int slot) {
        List<MpTrack> queue = MpPartyClient.queue();
        return list.window.item(queue, slot);
    }

    // ──────────────────────────── 成员页 ────────────────────────────

    private void buildMembersPane(final Panel host) {
        final ListView[] shelf = new ListView[1];
        paneHeader(host, () -> {
            MpRoom room = MpPartyClient.room();
            if (room == null) return "房间成员";
            return room.members.size() + " 人在房  ·  " + room.listeners + " 在听";
        }, () -> {
            MpRoom room = MpPartyClient.room();
            if (room == null) return "";
            StringBuilder sb = new StringBuilder();
            if (room.vipCount() > 0) sb.append(room.vipCount()).append(" 人可解析会员曲");
            if (room.members.size() > shown(shelf)) {
                if (sb.length() > 0) sb.append("  ·  ");
                sb.append("滚轮翻页");
            }
            return sb.toString();
        }, MpPartyOverlay::secondary, 0);

        final ListView list = listView(host, () -> 26.0, MEMBER_ROWS, MEMBER_STRIDE,
                () -> MpPartyClient.members().size(), 20.0);
        shelf[0] = list;
        for (int index = 0; index <= MEMBER_ROWS; index++) {
            buildMemberRow(list, index);
        }

        paneTip(host, () -> MpPartyClient.inChannel()
                ? "频道里踢人要投票：超过 80% 同意才生效，票数不够会进冷却。"
                : "转让房主后你会变成管理员；踢出只影响这个房间，不影响服务器。",
                MpPartyOverlay::secondary, () -> host.getHeight() - 14);
    }

    private void buildMemberRow(final ListView list, final int slot) {
        final Row bg = row(list, slot, MEMBER_STRIDE, 46.0, () -> memberAt(list, slot) != null);

        avatar(bg, () -> {
            MpMember member = memberAt(list, slot);
            return member == null ? "" : member.name;
        }, 10, 6, 34, () -> memberAt(list, slot));

        LabelWidget name = label(bg, () -> PartyPresentation.memberName(
                memberAt(list, slot), MpPartyClient.self()), FontManager.pf16bold);
        // 右列从右往左是一条按钮链：右缘留 10 → 踢出 → 6 → 转房主 → 6 → 撤管理。
        // 原来三颗宽度写死（76/62/62，链占 222），行宽不够时名字列被 max(1,…) 夹成 1px、
        // 昵称整体消失。现在链宽随行宽收缩（见 memberToolsWidth），名字列地板 72。
        name.setBeforeRenderCallback(() -> {
            MpMember member = memberAt(list, slot);
            name.setColor(member != null && member.controls()
                    ? NCMScreen.getColor(NCMScreen.ColorType.ACCENT)
                    : NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            // automix 标记就挂在名字这一行的右端，它这一帧真的画出来才给名字让位；
            // 老服务端没下发那一档时标记是空的，名字该用满原来的宽度。
            String mark = member == null ? "" : member.automixLabel();
            double reserve = has(mark)
                    ? FontManager.pf10bold.getStringWidthD(mark) + MARK_PAD * 2 + 6.0 : 0.0;
            // 名字列右界 = 工具链左缘（W−222，随行宽收缩见 MemberTools）再往左让出
            // 徽标余量 13 与「贡献/VIP chip 列」那一档。chip 列只在行宽充裕时保留：
            // 窄行（toolsLeft 已收到 318 以内）整列淡出，名字直接吃满到链左缘。
            double chipLane = bg.getWidth() >= 480 ? 58.0 : 0.0;
            name.setMaxWidth(Math.max(72, MemberTools.at(bg.getWidth()).left() - 54 - 13 - chipLane - reserve));
            name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            name.setPosition(54, inkTop(name, 16.0));
        });

        // MP / Mu 徽标紧跟名字：一眼看出对方用的是哪个播放器。与名字同一条墨迹中线（16）。
        LabelWidget badge = label(bg, () -> {
            MpMember member = memberAt(list, slot);
            return member == null || "??".equals(member.badge()) ? "" : member.badge();
        }, FontManager.pf10bold);
        badge.setBeforeRenderCallback(() -> {
            badge.setColor(secondary());
            badge.setPosition(54 + name.getWidth() + 7, inkTop(badge, 16.0));
        });

        // 身份 / 客户端 / 在听状态：三段各自配一枚图标，别再堆成一句「A · B · C」。
        // 第二行也要右边界：按钮（10..36）纵跨两行文字，maxX 钉在按钮区左缘（W−222）
        // 左边，窄行时超界的 chip 整格隐藏，不钻进右列按钮底下（原来这行完全没钳）。
        metaChips(bg, () -> 54.0, () -> 32.0, ICON_S, FontManager.pf10bold,
                () -> Math.max(54.0 + 120, bg.getWidth() - 230),
                meta(() -> {
                    MpMember member = memberAt(list, slot);
                    return member != null && member.controls() ? PartyIcons.HOST : PartyIcons.PERSON;
                }, () -> {
                    MpMember member = memberAt(list, slot);
                    return member == null ? "" : member.roleLabel();
                }, () -> {
                    MpMember member = memberAt(list, slot);
                    return member != null && member.controls()
                            ? NCMScreen.getColor(NCMScreen.ColorType.ACCENT) : secondary();
                }),
                meta(() -> {
                    MpMember member = memberAt(list, slot);
                    if (member == null) return PartyIcons.HOURGLASS;
                    if (!member.online) return PartyIcons.CLOUD_OFF;
                    if (member.selfPaused) return PartyIcons.PAUSE_CIRCLE;
                    return member.listening ? PartyIcons.HEADPHONES : PartyIcons.HOURGLASS;
                }, () -> {
                    MpMember member = memberAt(list, slot);
                    return member == null ? "" : member.stateLabel();
                }, () -> {
                    MpMember member = memberAt(list, slot);
                    return member == null ? secondary()
                            : member.selfPaused || !member.online ? WARN_COLOR
                            : member.listening ? OK_COLOR : secondary();
                }));

        chip(bg, () -> {
            MpMember member = memberAt(list, slot);
            return member != null && member.contributeVip ? "贡献" : "VIP";
        }, () -> {
            MpMember member = memberAt(list, slot);
            return member != null && member.vip && bg.getWidth() >= 480.0;
        }, b -> b.setPosition(Math.max(1, MemberTools.at(bg.getWidth()).left() - 58), 15));

        // automix 能力标记：这一台能不能替房间算下一首的交接点。挂在「贡献 / VIP」那颗左边
        // —— 那一列本来就是「这个人能给房间什么」的位置。行宽不够时 chip 列整体让位
        // （chip 的可用条件里已含宽度判定），标记跟着锚到链左缘左侧，不再压到头像上。
        // 没下发这一档时文案为空，整颗淡掉，什么都不画。
        automixMark(bg, () -> {
            MpMember member = memberAt(list, slot);
            return member == null ? "" : member.automixLabel();
        }, () -> automixTint(memberAt(list, slot)),
                b -> b.setPosition(Math.max(1, MemberTools.at(bg.getWidth()).left() - 64 - b.getWidth()), 15));

        final Panel tools = rowTools(bg);

        // 三颗按钮从右往左的次序与间距（6）不变，宽度随行宽收缩：宽行维持 76/62/62 的
        // 原节奏，窄行按 MemberTools 的链占位等比压缩（最窄 34/27/27，文字由
        // 窄按钮的截断兜底）。链内从左往右排：撤管理 → 转房主 → 踢出。
        btn(tools, () -> PartyIcons.GAVEL, () -> {
            MpMember member = memberAt(list, slot);
            return member != null && "admin".equals(member.role) ? "撤管理" : "设管理";
        }, () -> {
            MpMember member = memberAt(list, slot);
            return member != null && MpPartyClient.isOwner() && !MpPartyClient.inChannel()
                    && !isSelf(member) && !"owner".equals(member.role);
        }, () -> {
            MpMember member = memberAt(list, slot);
            if (member != null) MpPartyClient.setAdmin(member.name, !"admin".equals(member.role));
        }, STYLE_ROW, b -> {
            MemberTools layout = MemberTools.at(bg.getWidth());
            b.setBounds(layout.firstWidth(), 26);
            b.setPosition(layout.left(), 10);
        });

        btn(tools, () -> PartyIcons.HOST, () -> "转房主", () -> {
            MpMember member = memberAt(list, slot);
            return member != null && MpPartyClient.isOwner() && !MpPartyClient.inChannel()
                    && !isSelf(member);
        }, () -> {
            MpMember member = memberAt(list, slot);
            if (member != null) confirmMemberAction(member, true);
        }, STYLE_ROW, b -> {
            MemberTools layout = MemberTools.at(bg.getWidth());
            b.setBounds(layout.firstWidth(), 26);
            b.setPosition(layout.secondLeft(), 10);
        });

        // 频道里的普通成员踢人得走投票；自己的房间里房主 / 管理员直接踢。
        btn(tools, () -> MpPartyClient.inChannel() && !MpPartyClient.hasControl()
                        ? PartyIcons.VOTE : PartyIcons.CLOSE,
                () -> MpPartyClient.inChannel() && !MpPartyClient.hasControl() ? "发起踢出" : "踢出", () -> {
            MpMember member = memberAt(list, slot);
            if (member == null || isSelf(member)) return false;
            if (MpPartyClient.inChannel() && !MpPartyClient.hasControl()) return MpPartyClient.v2();
            return MpPartyClient.hasControl() && !"owner".equals(member.role);
        }, () -> {
            MpMember member = memberAt(list, slot);
            if (member == null) return;
            confirmMemberAction(member, false);
        }, STYLE_ROW_DANGER, b -> {
            MemberTools layout = MemberTools.at(bg.getWidth());
            b.setBounds(layout.lastWidth(), 26);
            b.setPosition(layout.lastLeft(), 10);
        });
    }

    private MpMember memberAt(final ListView list, final int slot) {
        List<MpMember> members = MpPartyClient.members();
        return list.window.item(members, slot);
    }

    private static boolean isSelf(MpMember member) {
        return PartyPresentation.isSelf(member, MpPartyClient.self());
    }
    // ──────────────────────────── 在线页 ────────────────────────────

    private void buildOnlinePane(final Panel host) {
        final ListView[] shelf = new ListView[1];
        paneHeader(host, () -> {
            int size = MpPartyClient.presence().size();
            return "服务器在线 " + Math.max(size, MpPartyClient.onlineCount()) + " 人";
        }, () -> {
            if (MpPartyClient.isServerAdmin()) return "/mp ban <玩家> <原因> <时长>";
            return MpPartyClient.presence().size() > shown(shelf) ? "滚轮翻页" : "";
        }, () -> MpPartyClient.isServerAdmin() ? WARN_COLOR : secondary(), 0);

        emptyNote(host, PartyIcons.HOURGLASS, () -> "还没收到在线名单，稍等一下…",
                () -> MpPartyClient.presence().isEmpty(), 40.0);

        final ListView list = listView(host, () -> 26.0, PRESENCE_ROWS, PRESENCE_STRIDE,
                () -> MpPartyClient.presence().size(), 4.0);
        shelf[0] = list;
        for (int index = 0; index <= PRESENCE_ROWS; index++) {
            buildPresenceRow(list, index);
        }
    }

    private void buildPresenceRow(final ListView list, final int slot) {
        final Row bg = row(list, slot, PRESENCE_STRIDE, 40.0, () -> presenceAt(list, slot) != null);

        avatar(bg, () -> {
            MpPresence who = presenceAt(list, slot);
            return who == null ? "" : who.name;
        }, 10, 6, 28);

        // 两行文字按墨迹中线排：名字 14、状态 chips 28，头像（10..38，中心 24）跨两行居中。
        // 原来名字 y=5 是行盒顶、chips 27 是另一套口径，三者各自为政，一行里三种视觉中线。
        LabelWidget name = label(bg, () -> {
            MpPresence who = presenceAt(list, slot);
            if (who == null) return "";
            String badge = has(who.modBadge) ? "   " + who.modBadge : "";
            return who.name + badge;
        }, FontManager.pf12bold);
        name.setBeforeRenderCallback(() -> {
            MpPresence who = presenceAt(list, slot);
            name.setColor(who != null && who.hasClient
                    ? NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT) : secondary());
            // 名字与贡献 chip（左缘 W−134）同排，清 52 —— chip 16 高、名字行墨迹带更矮，
            // 纵向本来就相接，横向再留一步呼吸位；窄行时名字先截断而不是顶进 chip。
            name.setMaxWidth(Math.max(1, bg.getWidth() - 186));
            name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            name.setPosition(46, inkTop(name, 14.0));
        });

        // 右列从右往左固定间距链：右缘留 10 → 邀请按钮 66（左缘 W−76）→ 10 → 贡献 chip
        // （左缘 W−134）。chips maxX 钉在 chip 左边留 10：极窄窗口下超界整格隐藏，不钻进右列。
        metaChips(bg, () -> 46.0, () -> 28.0, ICON_S, FontManager.pf10bold,
                () -> Math.max(146.0, bg.getWidth() - 144),
                meta(() -> {
                    MpPresence who = presenceAt(list, slot);
                    return who != null && who.localPlaying ? PartyIcons.NOTE : PartyIcons.HOURGLASS;
                }, () -> {
                    MpPresence who = presenceAt(list, slot);
                    return who == null ? "" : who.stateLabel();
                }, () -> {
                    MpPresence who = presenceAt(list, slot);
                    return who != null && who.localPlaying ? OK_COLOR : secondary();
                }),
                meta(PartyIcons.RADIO, () -> {
                    MpPresence who = presenceAt(list, slot);
                    return who == null || !who.hasClient ? "" : who.clientLabel();
                }));

        chip(bg, () -> {
            MpPresence who = presenceAt(list, slot);
            return who != null && who.contributeVip ? "贡献" : "VIP";
        }, () -> {
            MpPresence who = presenceAt(list, slot);
            return who != null && who.vip;
        }, b -> b.setPosition(Math.max(1, bg.getWidth() - 134), 12));

        final Panel tools = rowTools(bg);

        btn(tools, () -> PartyIcons.PERSON_ADD, () -> "邀请", () -> {
            MpPresence who = presenceAt(list, slot);
            return who != null && who.hasClient && MpPartyClient.inRoom() && !MpPartyClient.inChannel()
                    && who.uuid != null && !who.uuid.equals(MpPartyClient.selfUuid());
        }, () -> {
            MpPresence who = presenceAt(list, slot);
            if (who != null) MpPartyClient.invite(who.name);
        }, STYLE_ROW_PRIMARY, b -> {
            // 右列链最右一颗：右缘留 10，与贡献 chip 之间留 10——
            // 原来两件控件零间距相接，悬停时行再往左一伸就贴出行缘。
            b.setBounds(66, 26);
            b.setPosition(Math.max(1, bg.getWidth() - 10 - 66), 7);
        });
    }

    private MpPresence presenceAt(final ListView list, final int slot) {
        List<MpPresence> all = MpPartyClient.presence();
        return list.window.item(all, slot);
    }

    // ──────────────────────────── 发现页（频道 + 公开房间） ────────────────────────────

    private void buildDiscoverPane(final Panel host) {
        final ListView[] shelf = new ListView[1];
        final RoundedRectWidget channelCard = card(host, 0, 62);
        LabelWidget channelTitle = label(channelCard, () -> MpPartyClient.channelEnabled()
                ? "服务器频道 · " + MpPartyClient.channelName()
                : "服务器频道未开启", FontManager.pf14bold);
        channelTitle.setBeforeRenderCallback(() -> {
            channelTitle.setColor(MpPartyClient.channelEnabled()
                    ? NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT) : secondary());
            channelTitle.setMaxWidth(Math.max(1, channelCard.getWidth() - 140));
            channelTitle.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            channelTitle.setPosition(18, 12);
        });

        LabelWidget channelSub = label(channelCard, () -> MpPartyClient.channelEnabled()
                ? "全服共用的大房间，谁都能进；切歌由房内投票决定，每人最多同时点 "
                        + Math.max(1, MpPartyClient.channelMaxPerMember()) + " 首。"
                : "服主可以在服务端配置里打开频道，让全服共用一个大房间。", FontManager.pf10bold);
        channelSub.setBeforeRenderCallback(() -> {
            channelSub.setColor(secondary());
            channelSub.setMaxWidth(Math.max(1, channelCard.getWidth() - 140));
            channelSub.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            channelSub.setPosition(18, 34);
        });

        btn(channelCard, () -> MpPartyClient.inChannel() ? PartyIcons.CHECK : PartyIcons.CHANNEL,
                () -> MpPartyClient.inChannel() ? "已在频道" : "进入频道",
                () -> MpPartyClient.channelEnabled() && !MpPartyClient.inChannel()
                        && !MpPartyClient.isBanned(),
                MpPartyClient::joinChannel, STYLE_PRIMARY, b -> {
                    b.setBounds(84, 28);
                    b.setPosition(Math.max(1, channelCard.getWidth() - 18 - 84), 17);
                });

        paneHeader(host, () -> {
            if (!MpPartyClient.publicRoomsEnabled()) return "公开房间已被服主关闭";
            int size = MpPartyClient.publicRooms().size();
            return size > 0 ? "公开房间 " + size + " 个" : "公开房间";
        }, () -> MpPartyClient.publicRooms().size() > shown(shelf) ? "滚轮翻页" : "",
                MpPartyOverlay::secondary, 70);

        emptyNote(host, PartyIcons.PUBLIC_ROOM, () -> MpPartyClient.publicRoomsEnabled()
                ? "现在没有公开房间。自己建一个，然后在设置里公开房间。"
                : "这台服务器没有开放公开房间列表，只能用邀请码加入。",
                () -> MpPartyClient.publicRooms().isEmpty(), 106.0);

        final ListView list = listView(host, () -> 92.0, PUBLIC_ROWS, PUBLIC_STRIDE,
                () -> MpPartyClient.publicRooms().size(), 22.0);
        shelf[0] = list;
        for (int index = 0; index <= PUBLIC_ROWS; index++) {
            buildPublicRow(list, index);
        }

        paneTip(host, () -> "公开房间不用邀请码，点「加入」直接进；房间满了会显示「已满」。",
                MpPartyOverlay::secondary, () -> host.getHeight() - 16);
    }

    private void buildPublicRow(final ListView list, final int slot) {
        final Row bg = row(list, slot, PUBLIC_STRIDE, 42.0, () -> publicAt(list, slot) != null);

        // 行首一枚类型图标：频道是喇叭，普通公开房间是地球。一列全是字的列表最难扫。
        icon(bg, () -> {
            MpPublicRoom room = publicAt(list, slot);
            return room != null && room.channel ? PartyIcons.CHANNEL : PartyIcons.PUBLIC_ROOM;
        }, ICON_M, () -> 24.0, () -> 21.0, () -> {
            MpPublicRoom room = publicAt(list, slot);
            return room != null && room.channel
                    ? NCMScreen.getColor(NCMScreen.ColorType.ACCENT) : secondary();
        });

        LabelWidget name = label(bg, () -> {
            MpPublicRoom room = publicAt(list, slot);
            return room == null ? "" : room.name;
        }, FontManager.pf12bold);
        name.setBeforeRenderCallback(() -> {
            MpPublicRoom room = publicAt(list, slot);
            name.setColor(room != null && room.channel
                    ? NCMScreen.getColor(NCMScreen.ColorType.ACCENT)
                    : NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            name.setMaxWidth(Math.max(1, bg.getWidth() - 200));
            name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            name.setPosition(40, 8);
        });

        LabelWidget kind = label(bg, () -> {
            MpPublicRoom room = publicAt(list, slot);
            return room == null ? "" : room.kindLabel();
        }, FontManager.pf10bold);
        kind.setBeforeRenderCallback(() -> {
            kind.setColor(secondary());
            kind.setPosition(40 + name.getWidth() + 8, inkTop(kind, 14.0));
        });

        LabelWidget meta = label(bg, () -> {
            MpPublicRoom room = publicAt(list, slot);
            return room == null ? "" : room.metaLabel() + "  ·  " + room.nowLabel();
        }, FontManager.pf10bold);
        meta.setBeforeRenderCallback(() -> {
            meta.setColor(secondary());
            meta.setMaxWidth(Math.max(1, bg.getWidth() - 136));
            meta.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            meta.setPosition(40, 25);
        });

        final Panel tools = rowTools(bg);

        // 满员时按钮整颗淡掉（行内样式的规矩），所以另给一句右对齐的说明，
        // 否则那一行右边会空出一块，看着像没渲染完。
        LabelWidget full = label(bg, () -> {
            MpPublicRoom room = publicAt(list, slot);
            return room != null && room.full ? "已满" : "";
        }, FontManager.pf10bold);
        full.setBeforeRenderCallback(() -> {
            full.setColor(WARN_COLOR);
            full.setPosition(Math.max(1, bg.getWidth() - 80 + (66 - full.getWidth()) * .5),
                    inkTop(full, 21.0));
        });

        btn(tools, () -> PartyIcons.CHEVRON_RIGHT, () -> "加入", () -> {
            MpPublicRoom room = publicAt(list, slot);
            return room != null && !room.full && !MpPartyClient.isBanned();
        }, () -> {
            MpPublicRoom room = publicAt(list, slot);
            if (room == null) return;
            if (room.channel) MpPartyClient.joinChannel();
            else MpPartyClient.joinRoom(room.code);
        }, STYLE_ROW_PRIMARY, b -> {
            b.setBounds(66, 26);
            b.setPosition(bg.getWidth() - 80, 8);
        });
    }

    private MpPublicRoom publicAt(final ListView list, final int slot) {
        List<MpPublicRoom> all = MpPartyClient.publicRooms();
        return list.window.item(all, slot);
    }

    // ──────────────────────────── 邀请页 ────────────────────────────

    private void buildInvitesPane(final Panel host) {
        final ListView[] shelf = new ListView[1];
        paneHeader(host, () -> {
            int size = MpPartyClient.pendingInvites().size();
            return size > 0 ? "待处理邀请 " + size + " 条" : "待处理邀请";
        }, () -> MpPartyClient.pendingInvites().size() > shown(shelf) ? "滚轮翻页" : "",
                MpPartyOverlay::secondary, 0);

        emptyNote(host, PartyIcons.MAIL, () -> "没有待处理的邀请。别人邀请你的时候会出现在这里，不会刷聊天框。",
                () -> MpPartyClient.pendingInvites().isEmpty(), 40.0);

        final ListView list = listView(host, () -> 26.0, INVITE_ROWS, INVITE_STRIDE,
                () -> MpPartyClient.pendingInvites().size(), 40.0);
        shelf[0] = list;
        for (int index = 0; index <= INVITE_ROWS; index++) {
            buildInviteRow(list, index);
        }

        paneTip(host, () -> "接受会直接把你换进对方的房间；忽略只是从这份列表里去掉。",
                MpPartyOverlay::secondary, () -> host.getHeight() - 32);
    }

    private void buildInviteRow(final ListView list, final int slot) {
        final Row bg = row(list, slot, INVITE_STRIDE, 54.0, () -> inviteAt(list, slot) != null);

        avatar(bg, () -> {
            MpInvite invite = inviteAt(list, slot);
            return invite == null ? "" : invite.fromName;
        }, 12, 12, 30);

        LabelWidget headline = label(bg, () -> {
            MpInvite invite = inviteAt(list, slot);
            return invite == null ? "" : invite.headline();
        }, FontManager.pf12bold);
        headline.setBeforeRenderCallback(() -> {
            headline.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            headline.setMaxWidth(Math.max(1, bg.getWidth() - 200));
            headline.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            headline.setPosition(52, 12);
        });

        LabelWidget sub = label(bg, () -> PartyPresentation.inviteHint(inviteAt(list, slot)), FontManager.pf10bold);
        sub.setBeforeRenderCallback(() -> {
            sub.setColor(secondary());
            sub.setMaxWidth(Math.max(1, bg.getWidth() - 200));
            sub.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            sub.setPosition(52, 31);
        });

        final Panel tools = rowTools(bg);

        btn(tools, () -> PartyIcons.CHECK, () -> "接受",
                () -> inviteAt(list, slot) != null && !MpPartyClient.isBanned(), () -> {
            MpInvite invite = inviteAt(list, slot);
            if (invite != null) MpPartyClient.acceptInvite(invite.roomId);
        }, STYLE_ROW_PRIMARY, b -> {
            b.setBounds(62, 26);
            b.setPosition(bg.getWidth() - 142, 14);
        });

        btn(tools, () -> PartyIcons.CLOSE, () -> "忽略", () -> inviteAt(list, slot) != null, () -> {
            MpInvite invite = inviteAt(list, slot);
            if (invite != null) MpPartyClient.declineInvite(invite.roomId);
        }, STYLE_ROW_DANGER, b -> {
            b.setBounds(62, 26);
            b.setPosition(bg.getWidth() - 74, 14);
        });
    }

    private MpInvite inviteAt(final ListView list, final int slot) {
        List<MpInvite> all = MpPartyClient.pendingInvites();
        return list.window.item(all, slot);
    }

    // ──────────────────────────── 输入型子页 ────────────────────────────

    private void rememberRoom() {
        settingsSnapshot = MpPartyClient.room();
        settingsRoom = settingsSnapshot == null ? "" : settingsSnapshot.id;
        settingsSource = source();
    }

    private boolean sameSettingsRoom() {
        MpRoom now = MpPartyClient.room();
        if (now == null || !has(settingsRoom)) return settingsSource == source() && settingsSnapshot == now;
        return RoomNavigation.sameSession(settingsSource, settingsRoom, source(), now.id);
    }

    private void showOptions() {
        if (closing) return;
        rememberRoom();
        page = Page.OPTIONS;
        getChildren().clear();
        boolean seated = settingsSnapshot != null;
        boolean canPublish = seated && settingsSource == Source.SERVER && !MpPartyClient.inChannel()
                && MpPartyClient.isOwner() && MpPartyClient.publicRoomsEnabled();
        boolean localPause = seated && MpPartyClient.hasControl();
        double end = 169 + (localPause ? 49 : 0) + (canPublish ? 49 : 0);
        var dialog = createDialog(382, () -> end + (seated ? 66 : 14), null);
        addBackButton(dialog, this::showOverview);
        addDetailTitle(dialog, "一起听设置", "解析授权会保存到本机，可随时关闭");
        option(dialog, 65, PartyIcons.VIP, "贡献会员解析", "使用自己的会员权限帮助房间成员解析歌曲",
                ListenTogetherSettings::isPartyContributeVip, () -> {
                    ListenTogetherSettings.setPartyContributeVip(!ListenTogetherSettings.isPartyContributeVip());
                    MpPartyClient.reportProfile();
                });
        option(dialog, 114, PartyIcons.SEARCH, "贡献自定义源", "允许房间使用你的脚本解析歌曲，会消耗接口额度",
                ListenTogetherSettings::isPartyContributeLx, () -> {
                    ListenTogetherSettings.setPartyContributeLx(!ListenTogetherSettings.isPartyContributeLx());
                    MpPartyClient.reportProfile();
                });
        if (localPause) option(dialog, 163, PartyIcons.HEADPHONES, "只暂停自己", "其他成员的播放不受影响",
                MpPartyClient::selfPaused, () -> {
                    if (MpPartyClient.inRoom() && MpPartyClient.hasControl()) MpPartyClient.toggleSelfPause();
                });
        if (canPublish) option(dialog, localPause ? 212 : 163, PartyIcons.PUBLIC_ROOM, "公开房间",
                "其他玩家可从「发现」直接加入", () -> {
                    MpRoom room = MpPartyClient.room();
                    return room != null && room.open;
                }, () -> {
                    MpRoom room = MpPartyClient.room();
                    if (room != null && !room.channel && MpPartyClient.isOwner() && MpPartyClient.publicRoomsEnabled())
                        MpPartyClient.setPublic(!room.open);
                });
        if (!seated) return;
        divider(dialog, () -> end);
        btn(dialog, () -> PartyIcons.LOGOUT, this::exitLabel, this::sameSettingsRoom,
                () -> confirmAction(false), STYLE_DANGER,
                b -> b.setBounds(20, end + 14, dialog.getWidth() - 40, 33));
    }

    private void option(Panel parent, double y, String icon, String name, String description,
                        BooleanSupplier checked, Runnable change) {
        var row = new Panel();
        parent.addChild(row);
        row.setShouldOverrideMouseCursor(true);
        row.onPrimaryClick(this::sameSettingsRoom, change);
        row.setBeforeRenderCallback(() -> row.setBounds(20, y, parent.getWidth() - 40, 48));
        icon(row, icon, 16, () -> 9, () -> 24, SPlayerStyle::primary);
        var title = label(row, name, FontManager.pf18bold);
        title.setBeforeRenderCallback(() -> title.setColor(SPlayerStyle.onSurface()).setPosition(30, inkTop(title, 15)));
        var detail = label(row, description, FontManager.pf14);
        detail.setBeforeRenderCallback(() -> detail.setColor(secondary()).setMaxWidth(Math.max(1,row.getWidth()-77))
                .setPosition(30, inkTop(detail, 32)));
        var rail = new RoundedRectWidget();
        var knob = new RoundedRectWidget();
        row.addChild(rail, knob);
        var motion = new ExponentialFollow(checked.getAsBoolean() ? 1 : 0);
        rail.setClickable(false).setRadius(8).setBeforeRenderCallback(() -> {
            double on = follow(motion, checked.getAsBoolean() ? 1 : 0, 80);
            rail.setBounds(row.getWidth()-31, 16, 30, 16);
            rail.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.BORDER), SPlayerStyle.primary(), on));
        });
        knob.setClickable(false).setRadius(6).setBeforeRenderCallback(() -> {
            knob.setBounds(row.getWidth()-29 + 14 * motion.value(), 18, 12, 12);
            knob.setColor(0xffffff);
        });
    }

    private boolean endsRoom() {
        return switch (source()) {
            case RELAY -> MpRelay.instance().isHosting();
            case DIRECT -> MpDirect.isHosting();
            case SERVER -> MpPartyClient.isOwner() && !MpPartyClient.inChannel();
        };
    }

    private String exitLabel() {
        if (endsRoom()) return "解散房间";
        return MpPartyClient.inChannel() ? "离开频道" : "退出房间";
    }

    private void confirmMemberAction(MpMember member, boolean transfer) {
        boolean vote = !transfer && MpPartyClient.inChannel() && !MpPartyClient.hasControl();
        String action = transfer ? "转让房主" : vote ? "发起踢出投票" : "踢出成员";
        String detail = transfer ? "将房主权限交给 " + member.name + "，你将不再是房主。" :
                vote ? "请频道成员投票决定是否移除 " + member.name : "将 " + member.name + " 移出当前房间。";
        confirm(action, detail, () -> {
            MpRoom room = MpPartyClient.room();
            MpMember live = room == null ? null : room.member(member.uuid);
            if (live == null || !member.name.equals(live.name) || isSelf(live)) return false;
            if (transfer) return MpPartyClient.isOwner() && !room.channel;
            if (vote) return room.channel && !MpPartyClient.hasControl() && MpPartyClient.v2();
            return MpPartyClient.hasControl() && !"owner".equals(live.role);
        }, () -> {
            if (transfer) MpPartyClient.transferOwner(member.name);
            else if (vote) MpPartyClient.startKickVote(member.uuid);
            else MpPartyClient.kick(member.name);
            showOverview();
        });
    }

    private void confirmAction(boolean clear) {
        boolean disband = endsRoom();
        String detail = clear ? "将移除所有成员的待播歌曲。" :
                disband ? "所有成员都会退出，原邀请码将失效。" : "你将停止与房间成员同步播放。";
        confirm(clear ? "清空歌单" : exitLabel(), detail,
                () -> clear ? MpPartyClient.hasControl() : disband == endsRoom(), () -> {
            if (clear) {
                MpPartyClient.clearQueue();
                showOverview();
            } else if (settingsSource == Source.RELAY) {
                MpRelay.instance().close();
                returnToMenu();
            } else if (settingsSource == Source.DIRECT) {
                MpDirect.close();
                returnToMenu();
            } else {
                if (disband) MpPartyClient.disband();
                else MpPartyClient.leaveRoom();
                tab = Tab.ROOM;
                showOverview();
            }
        });
    }

    private void confirm(String title, String explanation, BooleanSupplier allowed, Runnable commit) {
        if (closing || !MpPartyClient.inRoom() || !allowed.getAsBoolean()) return;
        rememberRoom();
        confirmFromOptions = page == Page.OPTIONS;
        page = Page.CONFIRM;
        getChildren().clear();
        var dialog = createDialog(344, () -> 141, null);
        var name = label(dialog, title + "？", FontManager.pf24bold);
        name.setBeforeRenderCallback(() -> name.setColor(SPlayerStyle.onSurface()).setPosition(20, inkTop(name, 28)));
        var detail = label(dialog, explanation, FontManager.pf16);
        detail.setBeforeRenderCallback(() -> detail.setColor(secondary())
                .setMaxWidth(dialog.getWidth()-40).setPosition(20, inkTop(detail, 54)));
        btn(dialog, () -> "取消", null, this::handleEscape, STYLE_PLAIN,
                b -> b.setBounds(20, 87, (dialog.getWidth()-48)/2, 33));
        btn(dialog, () -> title, () -> sameSettingsRoom() && MpPartyClient.inRoom() && allowed.getAsBoolean(),
                commit, STYLE_DANGER, b -> b.setBounds(dialog.getWidth()/2 + 4, 87, (dialog.getWidth()-48)/2, 33));
    }

    private void showCreatePage() {
        inputPage(Page.CREATE, "创建房间", "给房间起个名字，留空就用默认名。建好之后你是房主。",
                "建好后可邀请玩家，也可以在设置中公开房间。",
                "例如：深夜电台", 32, PartyIcons.ADD, "创建房间", value -> {
                    MpPartyClient.createRoom(value);
                    showOverview();
                }, false);
    }

    private void showJoinPage() {
        inputPage(Page.JOIN, "加入本服房间", "使用本服玩家在「邀请玩家」中复制的邀请码",
                "跨服好友的 6 位邀请码请在一起听首页输入。",
                "邀请码", 64, PartyIcons.KEY, "加入房间", value -> {
                    if (value.isEmpty()) {
                        hint = "请先填写邀请码";
                        hintColor = ERROR_COLOR;
                        return;
                    }
                    MpPartyClient.joinRoom(value);
                    showOverview();
                }, true);
    }

    private void showInvitePage() {
        rememberRoom();
        page = Page.INVITE;
        getChildren().clear();
        hint = "";
        hintColor = secondary();
        boolean code = has(invitation());
        var dialog = createDialog(394, () -> code ? 256 : 215, null);
        addBackButton(dialog, this::showOverview);
        addDetailTitle(dialog, "邀请玩家", "填写本服玩家名，邀请会送到对方的收件箱");
        if (code) {
            var value = label(dialog, () -> "邀请码    " + invitation(), FontManager.pf18bold);
            value.setBeforeRenderCallback(() -> value.setColor(SPlayerStyle.onSurface())
                    .setMaxWidth(dialog.getWidth()-147).setPosition(20, inkTop(value, 84)));
            btn(dialog, () -> SPlayerIcons.COPY, () -> copyLabel("server", "复制邀请码"),
                    () -> sameSettingsRoom() && has(invitation()), () -> copyInvite("server", invitation()),
                    STYLE_ROW_PRIMARY, b -> b.setBounds(dialog.getWidth()-116, 70, 96, 28));
        }
        double top = code ? 115 : 74;
        var name = inputField(dialog, "玩家名", 32, 20, top, -1);
        name.setFocused(true);
        dialogHint(dialog, top+55);
        submit = () -> {
            if (!sameSettingsRoom()) { showOverview(); return; }
            if (text(name).isEmpty()) { relayError("请填写玩家名"); return; }
            MpPartyClient.invite(text(name));
            showOverview();
        };
        btn(dialog, () -> PartyIcons.PERSON_ADD, () -> "发送邀请", this::sameSettingsRoom, submit,
                STYLE_PRIMARY, b -> b.setBounds(20, top+86, dialog.getWidth()-40, 34));
    }

    /** 创建和加入各自保留草稿，同一时刻只展示一种输入。 */
    private void showDirectPage() {
        page = Page.DIRECT;
        field = null;
        hint = "";
        hintColor = secondary();
        getChildren().clear();
        boolean hosting = MpDirect.isHosting();
        boolean joined = MpDirect.isJoined();
        directPending = MpDirect.isPendingJoin();
        directWasHosting = hosting;
        directWasJoined = joined;
        if (joined && MpPartyClient.inRoom()) { showOverview(); return; }
        var dialog = createDialog(394, () -> hosting ? 244 : joined || directPending ? 164 : 264, null);
        addBackButton(dialog, this::handleEscape);
        if (hosting) {
            addDetailTitle(dialog, "邀请直连好友", "输入好友能访问的地址，端口和密码会自动补齐");
            var status = label(dialog, () -> "端口  " + MpDirect.port() + "     ·     " +
                    MpDirect.onlineMemberCount() + " 位好友在线", FontManager.pf16bold);
            status.setBeforeRenderCallback(() -> status.setColor(SPlayerStyle.onSurface()).setPosition(20, inkTop(status, 83)));
            var address = inputField(dialog, "局域网 IP 或映射地址", 160, 20, 102, -1);
            address.setText(DirectRoomSettingsBridge.lastHost());
            dialogHint(dialog, 155);
            submit = () -> {
                String host = text(address);
                if (host.isBlank()) { relayError("请先输入地址，或只复制端口和密码"); return; }
                if (!MpDirect.isHosting()) return;
                DirectRoomSettingsBridge.setLastHost(host);
                copyInvite("direct", MpDirect.inviteString(host));
            };
            btn(dialog, () -> SPlayerIcons.COPY, () -> copyLabel("direct", "复制邀请串"), MpDirect::isHosting,
                    submit, STYLE_PRIMARY, b -> b.setBounds(20, 189, (dialog.getWidth()-48)/2, 34));
            btn(dialog, () -> PartyIcons.KEY, () -> copyLabel("auth", "复制端口和密码"), MpDirect::isHosting,
                    () -> copyInvite("auth", MpDirect.inviteString("")), STYLE_PLAIN,
                    b -> b.setBounds(dialog.getWidth()/2+4, 189, (dialog.getWidth()-48)/2, 34));
            return;
        }
        if (joined || directPending) {
            addDetailTitle(dialog, joined ? "已连接到房主" : "正在连接直连房间", "连接完成后，自动进入房间");
            btn(dialog, () -> "断开连接", null, () -> {
                connectionRequest++;
                MpDirect.close();
                returnToMenu();
            }, STYLE_DANGER, b -> b.setBounds(20, 95, dialog.getWidth()-40, 34));
            return;
        }
        addDetailTitle(dialog, "直连房间", directCreate ? "用本机端口创建房间，再把邀请串发给好友" : "粘贴房主发来的完整邀请串");
        for (int i=0; i<2; i++) {
            boolean create = i == 1;
            btn(dialog, () -> create ? PartyIcons.ADD : PartyIcons.LINK, () -> create ? "创建房间" : "加入房间",
                    null, () -> {
                        if (create == directCreate || MpDirect.isPendingJoin()) return;
                        if (directCreate) portDraft = text(field);
                        else directDraft = text(field);
                        directCreate = create;
                        showDirectPage();
                    }, create == directCreate ? STYLE_ROW_PRIMARY : STYLE_GHOST, b -> {
                        double w = (dialog.getWidth()-48)/2;
                        b.setBounds(create ? 28+w : 20, 68, w, 30);
                    });
        }
        var input = inputField(dialog, directCreate ? "监听端口" : "地址:端口#密码", directCreate ? 5 : 160, 20, 115, -1);
        if (portDraft.isEmpty()) portDraft = String.valueOf(MpDirect.lastPortOr(
                com.muoniumplayer.party.direct.DirectRoomConfig.DEFAULT_PORT));
        input.setText(directCreate ? portDraft : directDraft);
        input.setFocused(true);
        hint = directCreate ? "同一局域网使用内网 IP，跨网可使用端口映射" : "邀请串包含地址、端口和密码";
        dialogHint(dialog, 172);
        submit = () -> {
            if (MpDirect.isPendingJoin() || closing || MpDirect.isActive() || MpDirect.isHosting()) return;
            String value = text(input);
            if (directCreate) {
                int port;
                try { port = Integer.parseInt(value); }
                catch (NumberFormatException e) { relayError("请输入数字端口"); return; }
                String error = MpDirect.hostRoom(port, null);
                if (error != null) { relayError(error); return; }
                directCameFromMenu = false;
                showDirectPage();
                return;
            }
            if (value.isEmpty()) { relayError("请先粘贴邀请串"); return; }
            directDraft = value;
            int request = ++connectionRequest;
            String error = MpDirect.joinRoom(value, result -> {
                if (closing || page != Page.DIRECT || request != connectionRequest) return;
                if (result != null) { showDirectPage(); relayError(result); }
                else showOverview();
            });
            if (error != null) relayError(error);
            else showDirectPage();
        };
        btn(dialog, () -> directCreate ? PartyIcons.ADD : PartyIcons.LINK,
                () -> directCreate ? "创建直连房间" : "加入直连房间", null, submit, STYLE_PRIMARY,
                b -> b.setBounds(20, 209, dialog.getWidth()-40, 34));
    }

    /** 直连设置的小桥：UI 层不直接 import muonium-common 的类，走这里解包。 */
    private static final class DirectRoomSettingsBridge {
        static String lastHost() {
            try {
                return com.muoniumplayer.core.ncm.music.DirectRoomSettings.lastHost();
            } catch (Throwable ignored) {
                return "";
            }
        }

        static void setLastHost(String host) {
            try {
                com.muoniumplayer.core.ncm.music.DirectRoomSettings.setLastHost(host);
            } catch (Throwable ignored) {
            }
        }
    }

    // ──────────────────────────── 中继房间页 ────────────────────────────

    private enum RelayPhase { IDLE, PENDING, HOST, MEMBER }
    private RelayPhase relayPhase;
    private RelayLayout relayLayout;
    private TextFieldWidget roomInput;
    private String draftInvite = "";
    private String copiedItem = "";

    private static RelayPhase relayPhase() {
        MpRelay r = relayInstance();
        if (r == null) return RelayPhase.IDLE;
        if (r.isPending()) return RelayPhase.PENDING;
        if (!r.isActive()) return RelayPhase.IDLE;
        return r.isHosting() ? RelayPhase.HOST : RelayPhase.MEMBER;
    }

    /** Called only from the explicit create button on the listen-together sheet. */
    public void createFriendRoom() {
        if (page != Page.RELAY || relayPhase() != RelayPhase.IDLE) return;
        String server = RelayAccess.defaultServer();
        if (server.isEmpty()) { relayError("未连接好友房间服务，请检查 IRC 配置"); return; }
        creatingRelay = true;
        startRelay(server, null);
    }

    private void showRelayPage() {
        page = Page.RELAY;
        field = roomInput = null;

        copiedItem = "";
        hint = "";
        hintColor = secondary();
        getChildren().clear();
        relayPhase = relayPhase();
        String managed = RelayAccess.defaultServer();
        final double height = switch (relayPhase) {
            case IDLE -> 244;
            case PENDING -> 198;
            case HOST, MEMBER -> 286;
        };
        relayLayout = new RelayLayout(height);
        Panel dialog = createDialog(394, () -> height, null);
        addBackButton(dialog, directCameFromMenu ? this::returnToMenu : this::showOverview);
        switch (relayPhase) {
            case IDLE -> {
                if (!creatingRelay) buildRelayJoin(dialog, managed);
                else {
                    addDetailTitle(dialog, "创建好友房间", "连接失败后可以在这里重试");
                    dialogHint(dialog, 113);
                    relayButton(dialog, PartyIcons.ADD, () -> "重新创建", 0, 1, 54, STYLE_PRIMARY, this::createFriendRoom);
                }
            }
            case PENDING -> {
                addDetailTitle(dialog, "正在连接好友房间", "连接成功后会自动进入房间");
                relayBanner(dialog, PartyIcons.HOURGLASS, () -> "正在等待房间就绪", () -> "暂时离开此页不会取消连接");
                relayButton(dialog, PartyIcons.CANCEL, () -> "取消连接", 0, 1, 54, STYLE_GHOST, () -> {
                    MpRelay r = relayInstance();
                    if (r != null && r.isPending()) r.close();
                    returnToMenu();
                });
            }
            case HOST, MEMBER -> buildRelayInvite(dialog, relayPhase == RelayPhase.HOST);
        }
    }

    private void relayButton(Panel dialog, String glyph, Supplier<String> title, int column,
                             int count, double bottom, int style, Runnable action) {
        btn(dialog, () -> glyph, title, null, action, style, b -> {
            double w = Math.max(1, (dialog.getWidth() - 40 - (count - 1) * 10) / count);
            b.setBounds(w, relayLayout.length(dialog.getHeight(), 34));
            b.setPosition(20 + column * (w + 10), relayLayout.buttonTop(dialog.getHeight(), bottom));
        });
    }

    private void relayBanner(Panel dialog, String glyph, Supplier<String> title, Supplier<String> detail) {
        RoundedRectWidget plate = new RoundedRectWidget();
        dialog.addChild(plate);
        plate.setGlassRim(GlassLook.Surface.PLAYER);
        plate.setClickable(false).setRadius(10).setBeforeRenderCallback(() -> {
            plate.setBounds(Math.max(1, dialog.getWidth() - 40), relayLayout.length(dialog.getHeight(), 64));
            plate.setPosition(20, relayLayout.top(dialog.getHeight()));
            plate.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                    NCMScreen.getColor(NCMScreen.ColorType.ACCENT), .12));
            plate.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1f));
        });
        icon(plate, glyph, ICON_L, () -> 27, () -> plate.getHeight() / 2,
                () -> NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
        relayLine(plate, title, 52, 22, true);
        relayLine(plate, detail, 52, 45, false);
    }

    private void relayLine(AbstractWidget<?> host, Supplier<String> text, double left, double center, boolean title) {
        LabelWidget line = label(host, text, title ? FontManager.pf18bold : FontManager.pf12);
        line.setBeforeRenderCallback(() -> {
            line.setColor(title ? NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT) : secondary());
            line.setMaxWidth(Math.max(1, host.getWidth() - left - 18));
            line.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            line.setPosition(left, inkTop(line, center * host.getHeight() / 64));
        });
    }

    private void buildRelayInvite(Panel dialog, boolean host) {
        MpRelay r = relayInstance();
        addDetailTitle(dialog, "好友房间", host ? "你是房主，离开后所有成员将断开" : "你已加入，可以和好友一起点歌");
        relayBanner(dialog, PartyIcons.HEADPHONES, () -> "邀请码   " + r.roomCode(),
                () -> Math.max(1, r.memberCount()) + " 人在听  ·  " + (MpPartyClient.currentTrack() == null
                        ? "等待点歌" : MpPartyClient.currentTrack().name));
        relayButton(dialog, SPlayerIcons.COPY, () -> copyLabel("code", "复制邀请码"), 0, 1, 146,
                STYLE_GHOST, () -> copyInvite("code", r.roomCode()));
        hint = "好友登录 IRC 后输入这 6 位邀请码即可加入";
        dialogHint(dialog, 201);
        relayButton(dialog, PartyIcons.RADIO, () -> "返回房间", 0, 2, 54, STYLE_PRIMARY, this::showOverview);
        relayButton(dialog, PartyIcons.PERSON_ADD, () -> "邀请好友", 1, 2, 54, STYLE_PLAIN, this::inviteMembers);
    }

    private String copyLabel(String item, String label) {
        return copiedItem.equals(item) && System.currentTimeMillis() - copiedAt < COPIED_HINT_MILLIS ? "已复制" : label;
    }

    private void copyInvite(String item, String value) {
        if (value.isBlank()) { relayError("房间还没准备好，请稍后再试"); return; }
        KeyboardUtils.setClipboardString(value);
        copiedAt = System.currentTimeMillis();
        copiedItem = item;
    }

    private void buildRelayJoin(Panel dialog, String managed) {
        if (!RelayAccess.loggedIn()) {
            addDetailTitle(dialog, "加入好友房间", "请先登录 IRC 账号");
            relayBanner(dialog, PartyIcons.KEY, () -> "需要登录", () -> "打开 IRC 完成登录后，再进入好友房间");
            return;
        }
        addDetailTitle(dialog, "加入好友房间", "输入好友分享的 6 位邀请码");
        double y = 70;
        // Keep one extra character so overlength pasted strings fail the predicate.
        roomInput = inputField(dialog, "6 位邀请码", 7, 20, y, -1);
        roomInput.getTextField().setPredicate(value -> {
            if (RelayInvite.partial(value)) return true;
            relayError("仅支持 6 位邀请码，不接受网址、IP 或链接");
            return false;
        });
        roomInput.setText(RelayInvite.code(draftInvite));
        roomInput.setFocused(true);
        String last = relaySettingsLastRoom();
        boolean recent = RelayProtocol.isRoomCode(last) && !managed.isEmpty() && managed.equals(RelayAccess.normalize(relaySettingsLastServer()));
        if (recent) {
            btn(dialog, () -> PartyIcons.TIMER, () -> "上次加入  " + last, null, () -> {
                roomInput.setText(last);
                roomInput.setFocused(true);
            }, STYLE_GHOST, b -> b.setBounds(20, relayLayout.y(dialog.getHeight(), y + 43),
                    Math.max(1, (dialog.getWidth() - 48) / 2), relayLayout.length(dialog.getHeight(), 28)));
        }
        btn(dialog, () -> PartyIcons.LINK, () -> "粘贴邀请码", null, () -> {
            String clip = KeyboardUtils.getClipboardString();
            if (!RelayInvite.valid(clip)) { relayError("剪贴板里没有有效的 6 位邀请码"); return; }
            roomInput.setText(RelayInvite.code(clip));
            roomInput.setFocused(true);
            hint = "请核对邀请码，再点击加入";
            hintColor = secondary();
        }, STYLE_GHOST, b -> b.setBounds(recent ? dialog.getWidth() / 2 + 4 : 20,
                relayLayout.y(dialog.getHeight(), y + 43), Math.max(1, recent ? (dialog.getWidth() - 48) / 2
                        : dialog.getWidth() - 40), relayLayout.length(dialog.getHeight(), 28)));
        hint = RelayAccess.loggedIn() ? "输入 6 位邀请码，按回车加入" : "请先登录 IRC 账号";
        dialogHint(dialog, y + 94);
        submit = () -> {
            String invite = RelayInvite.code(text(roomInput));
            if (invite.isEmpty()) { relayError("请输入 6 位邀请码，不含 I、O、0 和 1"); return; }
            startRelay(managed, invite);
        };
        relayButton(dialog, PartyIcons.KEY, () -> "加入房间", 0, 1, 54, STYLE_PRIMARY, submit);
    }

    private void relayError(String message) {
        hint = message;
        hintColor = ERROR_COLOR;
    }

    private void startRelay(String server, String invite) {
        if (MpRelay.engaged()) { showRelayPage(); return; }
        String issue = RelayAccess.roomIssue(invite == null);
        if (!issue.isEmpty()) {
            var screen = NCMScreen.getInstance();
            screen.openListenTogether();
            screen.listenTogetherOverlay.showAccess(invite == null, issue);
            return;
        }
        if (!RelayAccess.loggedIn()) { relayError("请先登录 IRC 账号，再使用好友房间"); return; }
        if (!server.equals(RelayAccess.defaultServer())) { relayError("IRC 服务已切换，请重新进入好友房间"); return; }
        draftInvite = text(roomInput);
        java.util.function.Consumer<String> done = error -> {
            if (error == null) {
                com.muoniumplayer.core.ncm.music.RelayRoomSettings.setLastServer(MpRelay.serverUrl());
                if (invite != null) com.muoniumplayer.core.ncm.music.RelayRoomSettings.setLastRoom(relay().roomCode());
            }
            if (closing || page != Page.RELAY) return;
            if (error != null) { showRelayPage(); relayError(error); }
            else showOverview();
        };
        String error = invite == null ? relay().hostRoom(server, selfName(), selfUuid(), null, relayConfigDir(), done)
                : relay().joinRoom(invite, selfName(), selfUuid(), null, relayConfigDir(), done);
        showRelayPage();
        if (error != null) relayError(error);
    }

    /** 中继门面（没装就是 null —— 老树里这个包不存在时页面照常画，只是按钮会报错）。 */
    private static com.muoniumplayer.party.relay.MpRelay relayInstance() {
        return com.muoniumplayer.party.relay.MpRelay.instance();
    }

    /** 本机在游戏里的身份：UUID 与名字都问 MC 通道那一侧（与直连握手同一来源）。 */
    private static java.util.UUID selfUuid() {
        try {
            return MpPartyClient.selfUuid();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String selfName() {
        try {
            com.muoniumplayer.party.direct.MpHostRouter router =
                    com.muoniumplayer.party.direct.MpHostRouter.instance();
            String name = router == null ? null : router.mcSelfName();
            if (name != null && !name.trim().isEmpty()) return name.trim();
        } catch (Throwable ignored) {
        }
        return "玩家";
    }

    /**
     * 首次进页面时装好门面（幂等）。顺手接上客户端桥：正常路径下
     * {@code MpPartyClient.bind} 已经接过一次，这里只是兜底 —— 桥是无状态转发，
     * 重复设置没有副作用。
     */
    private static com.muoniumplayer.party.relay.MpRelay relay() {
        com.muoniumplayer.party.relay.MpRelay relay = com.muoniumplayer.party.relay.MpRelay.install();
        if (relay != null) relay.setClientBridge(new com.muoniumplayer.party.relay.RelayClientBridge());
        return relay;
    }

    private static String relaySettingsLastServer() {
        try {
            return com.muoniumplayer.core.ncm.music.RelayRoomSettings.lastServer();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String relaySettingsLastRoom() {
        try {
            return com.muoniumplayer.core.ncm.music.RelayRoomSettings.lastRoom();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 引擎配置目录（{@code config/muonium}）；拿不到返回 null，引擎会用默认值。 */
    private static java.nio.file.Path relayConfigDir() {
        try {
            java.io.File dir = com.muoniumplayer.core.settings.ConfigPaths.RELAY_ROOM.getParentFile();
            return dir == null ? null : dir.toPath();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 链接点歌：整段分享文案 / 短链 / 纯歌曲 ID 都收。 */
    private void showLinkPage() {
        rememberRoom();
        page = Page.LINK;
        field = null;
        hint = "支持整段分享文案、song?id=… 链接、163cn.tv 短链，或只有歌曲 ID";
        hintColor = secondary();
        getChildren().clear();

        final Panel dialog = createDialog(394, () -> 246.0, null);
        addBackButton(dialog, this::showOverview);
        addDetailTitle(dialog, "链接点歌", "解析在你本机完成，只把歌名与播放链接发给服务端");

        final TextFieldWidget input = inputField(dialog, "https://music.163.com/song?id=… 或 1234567", 512);
        // 单输入框页直接把焦点给它：进页面就能粘贴/打字。
        input.setFocused(true);

        dialogHint(dialog);

        submit = () -> {
            if (!sameSettingsRoom() || !canRequest()) return;
            String value = text(input);
            if (value.isEmpty()) {
                hint = "请先粘贴链接或歌曲 ID";
                hintColor = ERROR_COLOR;
                return;
            }
            MpPartyClient.requestSongByLink(value);
            showOverview();
        };
        btn(dialog, () -> PartyIcons.PLAY_NEXT, () -> "加入歌单", MpPartyOverlay::canRequest, submit, STYLE_PRIMARY, b -> {
            double total = Math.max(1, dialog.getWidth() - 40);
            b.setBounds(MpPartyClient.hasControl() ? (total - 10) * .5 : total, 34);
            b.setPosition(20, dialog.getHeight() - 54);
        });

        btn(dialog, () -> PartyIcons.PLAY_CIRCLE, () -> "立即播放", () -> sameSettingsRoom() && MpPartyClient.hasControl(), () -> {
            String value = text(input);
            if (value.isEmpty()) {
                hint = "请先粘贴链接或歌曲 ID";
                hintColor = ERROR_COLOR;
                return;
            }
            MpPartyClient.playNowByLink(value);
            showOverview();
        }, STYLE_GHOST, b -> {
            double total = Math.max(1, dialog.getWidth() - 40);
            double w = (total - 10) * .5;
            b.setBounds(w, 34);
            b.setPosition(20 + w + 10, dialog.getHeight() - 54);
        });
    }

    /**
     * 选单页：把本机选得到的歌单列出来，一行一张，按下去就是「排进房间」。
     *
     * <p>这一页的话术全部围绕<b>优先级</b>，因为用户按下这颗按钮时唯一的意外就是「我灌的 100 首
     * 把别人的排队挤到哪去了」。所以副标题、页脚、按钮文字三处都在说同一件事：这批歌排在最后，
     * 谁点歌谁就先到它前面去；而它<b>不会</b>打断眼下正在播的那一首。</p>
     *
     * <p>列表是打开这一页时<b>取一次快照</b>的：账号歌单本来就是异步加载的内存快照，为了「刷新一下
     * 多出一行」而每帧去碰那些服务类既不划算也不安全（五棵树上各家的加载状态还不一样）。
     * 想要新的单子，回上一页再进来 —— 那正好也是用户在播放器侧栏里刚看过新单子的时机。</p>
     */
    private void showPlaylistPage() {
        rememberRoom();
        page = Page.PLAYLIST;
        field = null;
        getChildren().clear();

        final List<MpRoomPlaylists.Item> items = MpRoomPlaylists.collect();

        final Panel dialog = createDialog(560, () -> 330.0, null);
        addBackButton(dialog, this::showOverview);
        addDetailTitle(dialog, "播放歌单",
                "整张单子排在最后：插队与别人的点歌都在它前面，正在播的那一首不会被打断");

        emptyNote(dialog, PartyIcons.GROUP,
                () -> "这里一张歌单都没有。可以先在播放器里建一张本地歌单，或者粘贴一段歌单分享链接导入。",
                () -> items.isEmpty(), 96.0);

        final ListView list = listView(dialog, () -> 76.0, PLAYLIST_ROWS, PLAYLIST_STRIDE,
                () -> items.size(), 52.0);
        for (int index = 0; index <= PLAYLIST_ROWS; index++) {
            buildPlaylistRow(list, index, items);
        }

        paneTip(dialog, () -> MpPartyClient.hasControl()
                        ? "想插到别人前面，用曲行上的「下一首播放」；这里排进去的一律垫在最后。"
                        : "这批歌排在所有人的点歌之后。谁按一次「下一首播放」都会到它前面。",
                MpPartyOverlay::secondary, () -> dialog.getHeight() - 22.0);
    }

    /** 选单页的一行：分组图标 + 歌单名 + 「来源 · 曲目数」+ 一颗排入/撤回按钮。 */
    private void buildPlaylistRow(final ListView list, final int slot,
                                  final List<MpRoomPlaylists.Item> items) {
        final Row bg = row(list, slot, PLAYLIST_STRIDE, 42.0,
                () -> playlistAt(list, slot, items) != null);

        icon(bg, () -> {
            // 已经在队列里的那批换个图标：这时候按「排入房间」只会换来一串「跳过 N 首已在队列」，
            // 而用户真想做的多半是收回来。
            MpRoomPlaylists.Item item = playlistAt(list, slot, items);
            return item != null && pendingCount(item) > 0
                    ? PartyIcons.QUEUE_MUSIC : PartyIcons.GROUP;
        }, ICON_M, () -> 24.0, () -> 21.0, MpPartyOverlay::secondary);

        LabelWidget name = label(bg, () -> {
            MpRoomPlaylists.Item item = playlistAt(list, slot, items);
            return item == null ? "" : item.title;
        }, FontManager.pf12bold);
        name.setBeforeRenderCallback(() -> {
            name.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            name.setMaxWidth(Math.max(1, bg.getWidth() - 190));
            name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            name.setPosition(40, 8);
        });

        LabelWidget sub = label(bg, () -> {
            MpRoomPlaylists.Item item = playlistAt(list, slot, items);
            if (item == null) return "";
            StringBuilder sb = new StringBuilder(item.group);
            if (has(item.subtitle)) sb.append("  ·  ").append(item.subtitle);
            int pending = pendingCount(item);
            if (pending > 0) sb.append("  ·  已排 ").append(pending).append(" 首");
            return sb.toString();
        }, FontManager.pf10bold);
        sub.setBeforeRenderCallback(() -> {
            sub.setColor(secondary());
            sub.setMaxWidth(Math.max(1, bg.getWidth() - 190));
            sub.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            sub.setPosition(40, 25);
        });

        final Panel tools = rowTools(bg);

        // 随机排入走二级菜单而不是一排「随机 10/50/100」：一行三颗按钮就是一堵按钮墙，
        // 而这三个数字回答的是同一个问题「抽多少」。一颗触发按钮 + 一份浮层，行内布局
        // 与单颗按钮时一致。洗牌发生在本机内存里，服务端收到的仍是普通的一批
        // enqueue_batch，协议不感知「随机」。
        btn(tools, () -> PartyIcons.SHUFFLE, () -> "随机 ▾", MpPartyClient::canPlaylist, () -> {
            MpRoomPlaylists.Item item = playlistAt(list, slot, items);
            if (item == null) return;
            openShuffleMenu(item, bg);
        }, STYLE_ROW_PRIMARY, b -> {
            b.setBounds(78, 26);
            b.setPosition(bg.getWidth() - 92, 8);
        });

        btn(tools, () -> PartyIcons.PLAY_NEXT,
                () -> pendingCountOf(list, slot, items) > 0 ? "撤回" : "排入房间",
                MpPartyClient::canPlaylist, () -> {
            MpRoomPlaylists.Item item = playlistAt(list, slot, items);
            if (item == null) return;
            if (pendingCount(item) > 0) MpPartyClient.clearPlaylist(item.title);
            else MpPartyClient.requestPlaylist(item.playlist);
        }, STYLE_ROW_PRIMARY, b -> {
            b.setBounds(78, 26);
            b.setPosition(bg.getWidth() - 180, 8);
        });
    }

    private MpRoomPlaylists.Item playlistAt(final ListView list, final int slot,
                                            final List<MpRoomPlaylists.Item> items) {
        return list.window.item(items, slot);
    }

    // ──────────────────────────── 随机排入的二级菜单 ────────────────────────────

    /** 菜单可选的抽取数量。照着一颗行内按钮的量感定的：50 ≈ 单次上限的一半。 */
    private static final int[] SHUFFLE_COUNTS = {10, 25, 50, 100};
    /** 菜单里每一行的高度。 */
    private static final double SHUFFLE_ROW_H = 30.0;
    /** 数量行的起始 y（标题行占掉的上沿）。 */
    private static final double SHUFFLE_ROW_TOP = 24.0;

    /**
     * 打开「随机抽多少首」的二级菜单，锚定在触发行上方。
     *
     * <p>同一时间只有一份：先收掉旧的再开新的，换行连点表现是「菜单跳到新行」而不是叠两层。
     * 锚点是触发按钮这颗控件本体，菜单贴着它的上沿弹出；列表滚动、行 hover 变化时菜单
     * 跟着锚点走，不悬空。翻页重建控件树时浮层随之销毁，{@link #closeShuffleMenu} 摘除
     * 不存在的节点是无害的，状态在这里与 {@link #onRender} 两头兜底。</p>
     */
    private void openShuffleMenu(final MpRoomPlaylists.Item item, final Row anchor) {
        closeShuffleMenu();
        shuffleMenuFor = item.title;
        shuffleMenuPresentation = 0.0;

        // 遮罩：垫在菜单底下、盖住整张面板。点它收菜单，不碰页面本身。
        final RectWidget scrim = new RectWidget();
        addChild(scrim);
        shuffleScrim = scrim;
        scrim.setColor(0x000000).setClickable(true);
        scrim.setOnClickCallback((x, y, button) -> {
            if (button == 0) closeShuffleMenu();
            return button == 0;
        });
        scrim.setBeforeRenderCallback(() -> {
            scrim.setMargin(0);
            // 比整页弹窗的遮罩浅得多：这里只是「点外面收起来」的暗示，不是一层模态。
            scrim.setAlpha((float) (shuffleMenuPresentation * .18));
            scrim.setBounds(Math.max(1, getWidth()), Math.max(1, getHeight()));
            scrim.setPosition(0, 0);
        });

        final Panel menu = new Panel();
        addChild(menu);
        shuffleMenu = menu;
        menu.enableTooltipLayer(() -> !closing);
        menu.setOnClickCallback((x, y, button) -> true);   // 点菜单本体不冒泡到 scrim
        menu.setBeforeRenderCallback(() -> {
            shuffleMenuPresentation = WidgetFeedback.approach((float) shuffleMenuPresentation, 1);
            final double w = 152;
            final double h = SHUFFLE_ROW_TOP + SHUFFLE_COUNTS.length * SHUFFLE_ROW_H + 6;
            menu.setBounds(w, h);
            // 锚定：贴着触发按钮的上沿、右对齐（菜单从按钮「长」出来）。
            // getX()/getY() 沿父链累加到屏幕坐标，anchor 与 menu 都是本 overlay 的后代，
            // 差值就是菜单该落的相对位置。列表滚动时锚点自己会动，菜单一并跟着走。
            double x = anchor.getX() - this.getX() + anchor.getWidth() - w;
            double y = anchor.getY() - this.getY() - h - 4;
            if (y < 4) y = anchor.getY() - this.getY() + anchor.getHeight() + 4;
            menu.setPosition(x, y);
            menu.setAlpha((float) shuffleMenuPresentation);
        });

        final RoundedRectWidget bg = new RoundedRectWidget();
        menu.addChild(bg);
        bg.setClickable(false).setRadius(14).setBeforeRenderCallback(() -> {
            bg.setMargin(0);
            bg.setBounds(Math.max(1, menu.getWidth()), Math.max(1, menu.getHeight()));
            bg.setPosition(0, 0);
            bg.setColor(NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND));
            bg.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });
        bg.setGlassSheet(GlassLook.Surface.PLAYER);
        stroke(bg, 14, () -> NCMScreen.getColor(NCMScreen.ColorType.BORDER), () -> .8);

        // 标题行：「随机排入」说了这层菜单在问什么，数量行才是可选项。
        final LabelWidget head = label(menu, () -> shuffleMenuFor == null ? "随机排入"
                : "随机排入 · " + trimLabel(shuffleMenuFor), FontManager.pf10bold);
        head.setBeforeRenderCallback(() -> {
            head.setColor(secondary());
            head.setMaxWidth(Math.max(1, menu.getWidth() - 20));
            head.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            head.setPosition(10, 7);
        });

        for (int i = 0; i < SHUFFLE_COUNTS.length; i++) {
            final int count = SHUFFLE_COUNTS[i];
            final int row = i;
            btn(menu, () -> PartyIcons.SHUFFLE,
                    () -> "抽 " + count + " 首", null, () -> {
                closeShuffleMenu();
                MpPartyClient.requestPlaylistShuffled(item.playlist, count);
            }, STYLE_ROW, b -> {
                b.setBounds(Math.max(1, menu.getWidth() - 12), SHUFFLE_ROW_H - 4);
                b.setPosition(6, SHUFFLE_ROW_TOP + row * SHUFFLE_ROW_H);
            });
        }
    }

    /** 收掉随机菜单。返回 true 表示它原来开着（ESC 层次判断用）。 */
    private boolean closeShuffleMenu() {
        boolean wasOpen = shuffleMenuFor != null || shuffleScrim != null || shuffleMenu != null;
        shuffleMenuFor = null;
        shuffleMenuPresentation = 0.0;
        // 显式摘除，而不是等下一次页面重建：菜单开着时用户点一条数量、或者点遮罩，
        // 都发生在页面重建之前 —— 不摘的话这两份浮层会一直垫在界面上吃点击。
        if (shuffleScrim != null) {
            getChildren().remove(shuffleScrim);
            shuffleScrim = null;
        }
        if (shuffleMenu != null) {
            getChildren().remove(shuffleMenu);
            shuffleMenu = null;
        }
        return wasOpen;
    }

    /** 菜单标题里用的歌单名：太长截断，不留省略号算法在 lambda 里写两遍。 */
    private static String trimLabel(String s) {
        return s.length() <= 12 ? s : s.substring(0, 11) + "…";
    }

    /** 这一槽那张单子当前在队列里挂着多少首（槽位空着时 0）。 */
    private int pendingCountOf(final ListView list, final int slot,
                               final List<MpRoomPlaylists.Item> items) {
        MpRoomPlaylists.Item item = playlistAt(list, slot, items);
        return item == null ? 0 : pendingCount(item);
    }

    /**
     * 这张歌单在房间队列里还挂着多少首没播。
     *
     * <p>按<b>名字</b>比对，因为服务端认的就是名字（队列条目上的 {@code playlist}）。两张同名的
     * 单子会在界面上合并成「已排 N 首」，撤回时也会一起撤走 —— 这是拿名字当键的固有代价，换来的是
     * 服务端不必额外记「第几批」，而批次 id 在客户端本来就不存在。</p>
     */
    private int pendingCount(MpRoomPlaylists.Item item) {
        return item == null ? 0 : MpPartyClient.pendingOfPlaylist(item.title);
    }

    private void inputPage(final Page target, final String title, final String subtitle,
                           final String hintText, final String placeholder, final int maxLength,
                           final String confirmGlyph, final String confirmText,
                           final java.util.function.Consumer<String> action, final boolean required) {
        page = target;
        field = null;
        // 提示行与副标题不能是同一句话，否则同一段文字会在弹窗里出现两遍。
        hint = hintText;
        hintColor = secondary();
        getChildren().clear();

        final Panel dialog = createDialog(394, () -> 226.0, null);
        addBackButton(dialog, this::showOverview);
        addDetailTitle(dialog, title, subtitle);

        final TextFieldWidget input = inputField(dialog, placeholder, maxLength);
        // 单输入框页直接把焦点给它：进页面就能打字（多框的直连页走点击聚焦）。
        input.setFocused(true);

        dialogHint(dialog);

        submit = () -> {
            String value = text(input);
            if (required && value.isEmpty()) {
                hint = "这里不能留空";
                hintColor = ERROR_COLOR;
                return;
            }
            action.accept(value);
        };
        btn(dialog, () -> confirmGlyph, () -> confirmText, null, submit, STYLE_PRIMARY, b -> {
            b.setBounds(Math.max(1, dialog.getWidth() - 40), 34);
            b.setPosition(20, dialog.getHeight() - 54);
        });
    }

    /**
     * 弹窗里那行提示。平时一枚信息图标，报错时换成警示图标。
     *
     * <p>「这里不能留空」这类反馈原来只是把字变红：低对比度主题下几乎看不出变化，色觉障碍的用户
     * 更是完全收不到。换图标是不依赖配色的那一半信息。</p>
     */
    private void dialogHint(final Panel dialog) {
        dialogHint(dialog, 139.0);
    }

    /** 定位版提示行：直连页有两个输入区，提示行要落在各自下面。 */
    private void dialogHint(final Panel dialog, final double y) {
        DoubleSupplier center = () -> page == Page.RELAY ? relayLayout.y(dialog.getHeight(), y) : y;
        icon(dialog, () -> !has(hint) ? "" : hintColor == ERROR_COLOR ? PartyIcons.WARNING : PartyIcons.INFO,
                ICON_S, () -> 20 + ICON_S * .5, center, () -> hintColor);

        LabelWidget hintLabel = label(dialog, () -> hint, FontManager.pf16);
        hintLabel.setBeforeRenderCallback(() -> {
            hintLabel.setColor(hintColor);
            hintLabel.setMaxWidth(Math.max(1, dialog.getWidth() - 40 - ICON_S - ICON_GAP));
            hintLabel.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            hintLabel.setPosition(20 + ICON_S + ICON_GAP, inkTop(hintLabel, center.getAsDouble()));
        });
    }

    private TextFieldWidget inputField(final Panel dialog, String placeholder, int maxLength) {
        return inputField(dialog, placeholder, maxLength, 20, 88, -1);
    }

    /**
     * 定位版输入框：surface 落在 {@code (x, y)}；{@code width} 给 -1 就占满整行。
     *
     * <p>要挪输入框<b>只能挪 surface</b>——文本框自己的回调是按 surface 的相对坐标定位的，
     * 直接改文本框坐标会跟回调打架（surface 留在原地，文本框飞走，背景板还占着整行）。</p>
     *
     * <p>构造时<b>不抢焦点</b>：一页可能有多个输入框（直连页的端口 + 邀请串），默认聚焦
     * 只会让最后建的框吃掉键盘路由、其余框的文字以 disabled 色渲染得几乎看不见。
     * 焦点交给点击（TextField.mouseClicked 原生支持），未聚焦的文字用七成亮度的主色——
     * 看得清，又与聚焦态有区别。</p>
     */
    private TextFieldWidget inputField(final Panel dialog, String placeholder, int maxLength,
                                       final double x, final double y, final double width) {
        final RoundedRectWidget surface = new RoundedRectWidget();
        dialog.addChild(surface);
        surface.setClickable(false).setRadius(9).setBeforeRenderCallback(() -> {
            boolean friend = page == Page.RELAY;
            surface.setBounds(Math.max(1, width < 0 ? dialog.getWidth() - 40 : width),
                    friend ? relayLayout.length(dialog.getHeight(), 36) : 36);
            surface.setPosition(x, friend ? relayLayout.y(dialog.getHeight(), y) : y);
            surface.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
        });


        final TextFieldWidget input = new TextFieldWidget(FontManager.pf16);
        dialog.addChild(input);
        input.getTextField().setMaxStringLength(maxLength);
        input.setEnabled(true);
        stroke(surface, 9, () -> NCMScreen.getColor(NCMScreen.ColorType.ACCENT), () -> input.isFocused() ? .60 : 0);
        input.setPlaceholder(placeholder);
        input.drawUnderline(false);
        input.setBeforeRenderCallback(() -> {
            input.setBounds(Math.max(1, surface.getWidth() - 16), Math.max(1, surface.getHeight() - 8));
            input.setPosition(surface.getRelativeX() + 8, surface.getRelativeY() + 4);
            // 聚焦全亮；未聚焦七成亮度——文字必须始终可读（「选中才看得见」就是这么来的）。
            boolean focused = input.isFocused();
            input.setColor(focused ? NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT)
                    : mix(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT), secondary(), .3));
            input.setDisabledTextColor(secondary());
        });
        field = input;
        return input;
    }

    private static String text(TextFieldWidget input) {
        String value = input == null ? null : input.getText();
        return value == null ? "" : value.trim();
    }
    // ──────────────────────────── 弹窗骨架 ────────────────────────────

    /** 进退场共用一条时钟，切子页时只重启内容动效。 */
    private Panel createDialog(final double preferredWidth, final DoubleSupplier preferredHeight,
                               final Runnable perFrame) {
        submit = null;
        SheetClock pageIn = new SheetClock();

        final RectWidget mask = new RectWidget();
        addChild(mask);
        mask.setColor(0).setClickable(false);
        mask.setBeforeRenderCallback(() -> {
            mask.setMargin(0);
            mask.setAlpha((float) (presentation * .40));
        });
        setOnClickCallback((x, y, button) -> {
            if (button == 0) dispose();
            return button == 0;
        });

        Panel shell = DialogWidgets.dialog(this);
        shell.enableTooltipLayer(() -> !closing && shuffleMenu == null && pendingTab == null);
        shell.setBeforeRenderCallback(() -> {
            double width = DialogWidgets.fit(preferredWidth, getWidth());
            double target = DialogWidgets.fit(preferredHeight.getAsDouble(), getHeight());
            if (dialogHeight <= 0) resize.jump(target);
            dialogHeight = Math.min(Math.max(1, getHeight() - 24), follow(resize, target, 120));
            DialogWidgets.center(shell, width, dialogHeight, presentation, 14);
        });
        RoundedRectWidget background = DialogWidgets.background(shell, 13, SPlayerStyle::bright);
        stroke(background, 13, () -> NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT), () -> .10);
        // 定高表单在矮窗口中整页滚动，避免贴底按钮覆盖输入框。房间与歌单有各自的滚动区。
        boolean form = page != Page.OVERVIEW && page != Page.PLAYLIST && page != Page.RELAY;
        Panel dialog = new Panel();
        if (form) {
            ScrollPanel viewport = new ScrollPanel();
            shell.addChild(viewport);
            viewport.setSpacing(0).setScrollStrength(32).setAlignment(ScrollPanel.Alignment.VERTICAL);
            viewport.setIndicatorInsideViewport();
            viewport.setBeforeRenderCallback(() -> viewport.setBounds(0, 0, shell.getWidth(), shell.getHeight()));
            viewport.addChild(dialog);
        } else {
            shell.addChild(dialog);
        }
        dialog.setBeforeRenderCallback(() -> {
            pageIn.tick();
            double progress = pageIn.progress();
            dialog.setBounds(shell.getWidth(), form ? preferredHeight.getAsDouble() : shell.getHeight());
            if (!form) dialog.setPosition(0, 6 * (1 - progress));
            dialog.setAlpha((float) progress);
            if (perFrame != null) perFrame.run();
        });
        return dialog;
    }

    /** 一条发丝分隔线。左右都留白，横贯整块会显得廉价。 */
    private void divider(final Panel dialog, final DoubleSupplier y) {
        final RectWidget line = new RectWidget();
        dialog.addChild(line);
        line.setClickable(false).setBeforeRenderCallback(() -> {
            line.setBounds(Math.max(1, dialog.getWidth() - PAD * 2), 1);
            line.setPosition(PAD, y.getAsDouble());
            line.setColor(NCMScreen.getColor(NCMScreen.ColorType.BORDER));
            line.setAlpha(.55f);
        });
    }

    private void addDetailTitle(final Panel dialog, String titleText, String subtitleText) {
        LabelWidget title = label(dialog, titleText, FontManager.pf20bold);
        title.setBeforeRenderCallback(() -> title
                .setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT))
                .setMaxWidth(Math.max(1, dialog.getWidth()-80))
                .setPosition(60, inkTop(title, compactRelay(dialog) ? 21 : 22)));

        LabelWidget subtitle = label(dialog, subtitleText, FontManager.pf16);
        subtitle.setBeforeRenderCallback(() -> {
            subtitle.setAlpha(compactRelay(dialog) ? 0f : 1f);
            subtitle.setColor(secondary());
            subtitle.setMaxWidth(Math.max(1, dialog.getWidth() - 80));
            subtitle.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            subtitle.setPosition(60, inkTop(subtitle, 42));
        });
    }

    private boolean compactRelay(Panel dialog) {
        return page == Page.RELAY && relayLayout.compact(dialog.getHeight());
    }

    private void addBackButton(final Panel dialog, final Runnable action) {
        btn(dialog, () -> PartyIcons.CHEVRON_LEFT, null, null, action, STYLE_PLAIN, b -> {
            b.setBounds(30, 26);
            b.setPosition(20, compactRelay(dialog) ? 8 : 16);
        });
    }

    /**
     * 底部状态行：一枚说明状态的图标 + 一句话。
     *
     * <p>原来是一颗纯色小圆点：颜色只能区分「好 / 不好」，而且没有房间、被封禁、在等取流链接
     * 三种情况下那句话本来就可能是空的，于是屏幕左下角只剩一个孤零零的点。图标本身带语义，
     * 空文案时也讲得清。</p>
     */
    private void addStatusLine(final Panel dialog) {
        icon(dialog, () -> {
            if (MpPartyClient.isBanned()) return PartyIcons.BLOCK;
            if (MpPartyClient.waitingUrl()) return PartyIcons.HOURGLASS;
            if (MpPartyClient.lastMessageIsError()) return PartyIcons.WARNING;
            if (MpPartyClient.inRoom()) return PartyIcons.INFO;
            if (MpPartyClient.serverPresent()) return PartyIcons.CLOUD_DONE;
            return PartyIcons.CLOUD_OFF;
        }, ICON_S, () -> PAD + ICON_S * .5, () -> dialog.getHeight() - 18.0,
                MpPartyOverlay::statusColor);

        LabelWidget status = label(dialog, () -> {
            String message = MpPartyClient.lastMessage();
            if (has(message)) return message;
            if (MpPartyClient.isBanned()) return "封禁期间无法创建或加入房间";
            if (MpPartyClient.waitingUrl()) return "服务端在等有人补一条可用的取流链接…";
            if (MpPartyClient.selfPaused()) return "你的收听已暂停";
            if (MpPartyClient.inRoom()) {
                if (MpPartyClient.hasControl()) return "播放和切歌会同步给所有成员";
                return canRequest() ? "在播放器选歌即可加入房间歌单" : "当前仅房主和管理员可以点歌";
            }
            if (MpPartyClient.serverPresent()) return "已连接到一起听服务端";
            return "等待服务器响应";
        }, FontManager.pf14);
        status.setBeforeRenderCallback(() -> {
            status.setColor(statusColor());
            status.setMaxWidth(Math.max(1, dialog.getWidth() - PAD * 2 - ICON_S - ICON_GAP));
            status.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            status.setPosition(PAD + ICON_S + ICON_GAP, inkTop(status, dialog.getHeight() - 18.0));
        });
    }

    private static int statusColor() {
        if (MpPartyClient.lastMessageIsError() || MpPartyClient.isBanned()) return ERROR_COLOR;
        if (MpPartyClient.waitingUrl()) return WARN_COLOR;
        return secondary();
    }

    /** 铺满整个弹窗的一段内容：本身不画东西，只是用来整段切显隐（坐标仍是弹窗坐标）。 */
    private Panel section(final Panel dialog) {
        final Panel panel = new Panel();
        dialog.addChild(panel);
        panel.setBeforeRenderCallback(() -> {
            panel.setBounds(Math.max(1, dialog.getWidth()), Math.max(1, dialog.getHeight()));
            panel.setPosition(0, 0);
        });
        return panel;
    }

    /**
     * 一个页签的内容区。
     *
     * <p>原点落在页签条下面，各页就不用记 {@link #CONTENT_TOP} 这个偏移。整层的 alpha 是
     * {@link #paneFade}，切页签时先淡出到 0 才换页 —— 同一时刻只有一页可见，不会两页叠着糊成一团。
     * 顺带带 8px 的落位位移，让「换页」这件事有方向感。</p>
     */
    private Panel pane(final Panel dialog) {
        // 裁剪是兜底而不是布局手段：列表已经会按高度收行数了，但房间页那几张卡片是定高的，
        // 视口再矮也只能被切。宁可切掉，也不能让它盖在底部分隔线和状态行上面。
        final Panel panel = new Panel() {
            @Override
            protected boolean shouldClickChildren(double mouseX, double mouseY) {
                return testHovered(mouseX, mouseY);
            }

            @Override
            protected void beforeRenderChildren(double mouseX, double mouseY) {
                ScissorClipManager.begin(getX(), getY(), getWidth(), getHeight());
            }

            @Override
            protected void afterRenderChildren(double mouseX, double mouseY) {
                ScissorClipManager.end();
            }
        };
        dialog.addChild(panel);
        panel.setBeforeRenderCallback(() -> {
            panel.setBounds(Math.max(1, dialog.getWidth()),
                    Math.max(1, dialog.getHeight() - CONTENT_TOP - CONTENT_BOTTOM));
            double offset = (pendingTab == null ? 1 : -1) * paneDirection * (1 - paneFade);
            panel.setPosition(12 * offset, CONTENT_TOP + (1 - paneFade) * 3);
            panel.setAlpha((float) clamp01(paneFade));
        });
        return panel;
    }

    /** 大厅和房间分别保留滚动位置，矮窗口也能滚到退出和邀请操作。 */
    private Panel box(final Panel host) {
        ScrollPanel viewport = new ScrollPanel();
        host.addChild(viewport);
        viewport.setSpacing(0).setScrollStrength(32).setAlignment(ScrollPanel.Alignment.VERTICAL);
        viewport.setIndicatorInsideViewport();
        viewport.setBeforeRenderCallback(() -> viewport.setBounds(0, 0, host.getWidth(), host.getHeight()));
        Panel pageBody = new Panel();
        viewport.addChild(pageBody);
        pageBody.setBeforeRenderCallback(() -> pageBody.setBounds(host.getWidth(), CONTENT_HEIGHT + bannerInset - (compactRoom && MpPartyClient.inRoom() ? 42 : 0)));
        return pageBody;
    }

    // ──────────────────────────── 卡片与描边 ────────────────────────────

    private RoundedRectWidget card(final Panel host, final double top, final double height) {
        return cardAt(host, () -> top, height);
    }

    private RoundedRectWidget cardAt(final Panel host, final DoubleSupplier top, final double height) {
        final RoundedRectWidget widget = DialogWidgets.card(host, new RoundedRectWidget(), 10);
        widget.setClickable(false);
        widget.setBeforeRenderCallback(() -> DialogWidgets.placeCard(widget, PAD, top.getAsDouble(), height, 0,
                NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND), .85f));
        return widget;
    }

    /**
     * 给一个组件套一圈描边。
     *
     * <p>描边是<b>宿主的子组件</b>，所以宿主淡出时它一起淡出，位置也永远跟着宿主，不用再算一遍坐标。</p>
     */
    private void stroke(final AbstractWidget<?> host, final double radius, final IntSupplier color,
                       final DoubleSupplier alpha) {
        DialogWidgets.stroke(host, radius, color, alpha);
    }

    // ──────────────────────────── 列表 ────────────────────────────

    /**
     * 一块列表。
     *
     * <p>{@code maxRows} 是槽位上限，真正画几行由这一帧的可用高度决定：GUI 缩放大、窗口矮的时候
     * 弹窗会被夹到视口高度以内，而列表原来仍按 {@code maxRows × stride} 画满 —— 于是最后几行压在
     * 分隔线和状态行上面，就是「成员溢出画布、文字和下方文字重叠」。现在行数跟着高度收，
     * 收到只剩一行也仍然能滚，列表内容不会丢。</p>
     *
     * <p>{@code bottomReserve} 是这一页页脚（按钮排 / 说明行）要占掉的高度，列表不许伸进去。</p>
     */
    private ListView listView(final Panel host, final DoubleSupplier top, final int maxRows,
                              final double stride, final IntSupplier size,
                              final double bottomReserve) {
        final ListView list = new ListView(size, maxRows, () -> {
            double room = host.getHeight() - top.getAsDouble() - bottomReserve;
            return (int) Math.floor(room / stride);
        });
        host.addChild(list);
        list.setBeforeRenderCallback(() -> {
            list.setBounds(Math.max(1, host.getWidth() - PAD * 2), list.rows() * stride);
            list.setPosition(PAD, top.getAsDouble());
        });

        // 右侧的滚动指示条：滚完 1.5 秒自己淡掉，不常驻占地方。
        final RoundedRectWidget bar = new RoundedRectWidget();
        host.addChild(bar);
        bar.setClickable(false).setRadius(1.5).setBeforeRenderCallback(() -> {
            int shown = list.rows();
            int total = Math.max(1, size.getAsInt());
            double visible = Math.min(1.0, shown / (double) total);
            double travel = Math.max(1, list.getHeight() * (1.0 - visible));
            double maxScroll = Math.max(1, total - shown);
            bar.setBounds(3, Math.max(8, list.getHeight() * visible));
            bar.setPosition(list.getRelativeX() + list.getWidth() + 6,
                    list.getRelativeY() + travel * clamp01(list.actual / maxScroll));
            bar.setColor(NCMScreen.getColor(NCMScreen.ColorType.BORDER));
            // 能滚的时候常留一点底色：原来滚完 1.5 秒整条淡到全透明，
            // 于是「这块还能往下」这件事在静止时完全没有提示。
            bar.setAlpha(total > shown ? (float) (.28 + .5 * list.recency()) : 0f);
        });
        return list;
    }

    /**
     * 列表里的一行底板。
     *
     * <p>行是<b>固定槽位</b>：槽 {@code slot} 只负责画「当前第 base()+slot 条数据」，滚动时靠
     * {@code frac()} 做像素级位移，所以既没有每帧新建组件，也没有整行整行地跳。</p>
     */
    private Row row(final ListView list, final int slot, final double stride, final double height,
                    final BooleanSupplier hasData) {
        // 槽位总是按 maxRows 分配的；面板矮下来时可见行数变少，多出来的槽位在这里整条让位。
        final BooleanSupplier present = () -> slot <= list.rows() && hasData.getAsBoolean();
        final Row bg = new Row();
        list.addChild(bg);
        // 不可点：它铺满整行，可点的话会把行自己的悬停判定顶掉。
        bg.setClickable(false);
        bg.setRadius(8);
        bg.setBeforeRenderCallback(() -> {
            // 级联入场：切到这一页时行一条一条落下来，而不是整块一起闪出来。
            double gate = clamp01((paneFade - slot * .05) / .5);
            bg.reveal = WidgetFeedback.approach((float) bg.reveal, (float) (present.getAsBoolean() ? gate : 0.0));
            bg.setBounds(Math.max(1, list.getWidth() - ROW_INSET * 2), height);
            bg.setPosition(ROW_INSET, slot * stride - list.frac() * stride);
            bg.setColor(NCMScreen.getColor(NCMScreen.ColorType.ACCENT));
            bg.setAlpha((float) bg.reveal);
            bg.setFillAlpha((float) (.105 * bg.hover));
        });
        return bg;
    }

    /**
     * 行内按钮层。
     *
     * <p>{@code getAlpha()} 是逐层相乘的，所以这一层的 alpha 一改，整排行内按钮跟着变淡变实：
     * 平时半透明、鼠标进了这一行才实起来。五行 × 三颗按钮全都实心的话，整块列表就糊成按钮墙了。</p>
     */
    private Panel rowTools(final Row bg) {
        final Panel tools = new Panel();
        bg.addChild(tools);
        tools.setClickable(false);
        tools.setBeforeRenderCallback(() -> {
            tools.setBounds(Math.max(1, bg.getWidth()), Math.max(1, bg.getHeight()));
            tools.setPosition(0, 0);
            tools.setAlpha((float) (.48 + .52 * bg.hover));
        });
        return tools;
    }

    // ──────────────────────────── 小件 ────────────────────────────

    /** 一颗小徽标（会员 / 贡献）。不该出现时整颗淡掉，位置由调用方给。 */
    private void chip(final AbstractWidget<?> host, final Supplier<String> text,
                      final BooleanSupplier show, final Placement placement) {
        final double[] fade = new double[1];
        final RoundedRectWidget bg = new RoundedRectWidget();
        host.addChild(bg);
        bg.setClickable(false).setRadius(5).setBeforeRenderCallback(() -> {
            fade[0] = WidgetFeedback.approach((float) fade[0], show.getAsBoolean() ? 1 : 0);
            // 从 38 加宽到 48：里面多了一枚 12 的图标。
            bg.setBounds(48, 16);
            placement.apply(bg);
            bg.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND), VIP_COLOR, .28));
            bg.setAlpha((float) fade[0]);
        });


        // 图标 + 文字整组居中：桂冠奖章一眼就是「会员」，两个汉字得读。
        final double[] place = new double[2];
        final Panel arrange = new Panel();
        bg.addChild(arrange);
        arrange.setClickable(false).setBeforeRenderCallback(() -> {
            arrange.setBounds(1, 1);
            arrange.setPosition(0, 0);
            double textWidth = FontManager.pf10bold.getStringWidthD(text.get());
            double left = (bg.getWidth() - (ICON_S + 3.0 + textWidth)) * .5;
            place[0] = left + ICON_S * .5;
            place[1] = left + ICON_S + 3.0;
        });

        icon(bg, PartyIcons.VIP, ICON_S, () -> place[0], () -> 8.0, () -> VIP_COLOR);

        LabelWidget caption = label(bg, text, FontManager.pf10bold);
        caption.setBeforeRenderCallback(() -> {
            caption.setColor(VIP_COLOR);
            caption.setPosition(place[1], inkTop(caption, 8.0));
        });
    }

    /**
     * 一枚 automix 能力标记：跟 {@link #chip} 同一档字号、同一套描边口径，只是没有图标。
     *
     * <p>文案一律来自服务端下发的成员档案。这里<b>不许</b>顺手去问本机或 {@code RoomAutomix}
     * 「他到底能不能算」：这条回调每帧、每个行槽都要跑一遍，而那件事的背面是模型装没装、
     * 解码器起不起 —— 在渲染帧里现算能力是这套界面出过的真事故，不是假想的讲究。</p>
     */
    private void automixMark(final AbstractWidget<?> host, final Supplier<String> text,
                             final IntSupplier color, final Placement placement) {
        final double[] fade = new double[1];
        final RoundedRectWidget bg = new RoundedRectWidget();
        host.addChild(bg);
        bg.setClickable(false).setRadius(5).setBeforeRenderCallback(() -> {
            String label = text.get();
            fade[0] = WidgetFeedback.approach((float) fade[0], has(label) ? 1 : 0);
            // 宽度跟着字数走：「模型」两个字不该占掉「信号处理」那么一格，行里横向本来就紧。
            bg.setBounds(Math.max(1, FontManager.pf10bold.getStringWidthD(label) + MARK_PAD * 2), 16);
            placement.apply(bg);
            bg.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND),
                    color.getAsInt(), .16));
            bg.setAlpha((float) fade[0]);
        });


        LabelWidget caption = label(bg, text, FontManager.pf10bold);
        caption.setBeforeRenderCallback(() -> {
            caption.setColor(color.getAsInt());
            caption.setPosition((bg.getWidth() - caption.getWidth()) * .5, inkTop(caption, 8.0));
        });
    }

    /**
     * automix 档位的配色。
     *
     * <p>「不支持」用次要色而不是警告色：那是个事实，不是谁做错了什么，标红了房主就会去踢人。
     * 能算的两档留在成功色那一族里，模型档实、信号处理档淡，扫一行就分得出谁高谁低。</p>
     */
    private static int automixTint(MpMember member) {
        if (member == null || !member.automixCapable) return secondary();
        return "model".equals(member.automixEngine)
                ? OK_COLOR : mix(OK_COLOR, secondary(), .45);
    }

    /**
     * 头像：按名字散列取一个底色 + 首字。
     *
     * <p>这套协议里没有皮肤头像可用，但成员 / 在线 / 邀请三页都需要「这一行是一个人」的视觉锚点。
     * 一片纯灰名字列表最难扫，有色块就好扫多了。</p>
     */
    private void avatar(final AbstractWidget<?> host, final Supplier<String> name,
                        final double x, final double y, final double size) {
        avatar(host, name, x, y, size, null);
    }

    private void avatar(final AbstractWidget<?> host, final Supplier<String> name,
                        final double x, final double y, final double size, Supplier<MpMember> member) {
        final boolean[] loaded = {false};
        final RoundedRectWidget disc = new RoundedRectWidget() {
            @Override public void onRender(double mouseX, double mouseY) {
                super.onRender(mouseX, mouseY);
                loaded[0] = false;
                if (member == null || getAlpha() <= 0 || source() != Source.RELAY) return;
                var who = member.get();
                var relay = MpRelay.instance();
                if (who == null || relay == null) return;
                var canvas = com.muoniumplayer.render.skija.SkijaGfx.canvas();
                if (canvas == null || !(relay.memberAvatar(who.uuid) instanceof io.github.humbleui.skija.Image image)
                        || image.isClosed()) return;
                float left = (float) getX(), top = (float) getY(), side = (float) size;
                float crop = Math.min(image.getWidth(), image.getHeight());
                if (crop <= 0) return;
                var source = io.github.humbleui.types.Rect.makeXYWH((image.getWidth()-crop)*.5f,
                        (image.getHeight()-crop)*.5f, crop, crop);
                canvas.save();
                try {
                    canvas.clipRRect(io.github.humbleui.types.RRect.makeXYWH(left, top, side, side, side*.5f), true);
                    canvas.drawImageRect(image, source, io.github.humbleui.types.Rect.makeXYWH(left, top, side, side),
                            io.github.humbleui.skija.SamplingMode.LINEAR,
                            com.muoniumplayer.render.skija.SkijaGfx.fill(SPlayerStyle.a(0xFFFFFF, 1, getAlpha())), true);
                    loaded[0] = true;
                } finally {
                    canvas.restore();
                }
            }
        };
        host.addChild(disc);
        disc.setClickable(false).setBeforeRenderCallback(() -> {
            String who = name.get();
            disc.setRadius(size * .5);
            disc.setBounds(size, size);
            disc.setPosition(x, y);
            disc.setColor(mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                    NCMScreen.getColor(NCMScreen.ColorType.ACCENT),
                    has(who) ? .12 + .05 * Math.floorMod(who.hashCode(), 4) : 0));
            disc.setAlpha(has(who) ? .92f : 0f);
        });

        LabelWidget initial = label(disc, () -> loaded[0] ? "" : initial(name.get()),
                size >= 32 ? FontManager.pf14bold : FontManager.pf12bold);
        initial.setBeforeRenderCallback(() -> {
            initial.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            initial.setPosition((size - initial.getWidth()) * .5, (size - initial.getHeight()) * .5);
        });
    }

    // ──────────────────────────── 图标与文字对齐 ────────────────────────────

    /**
     * 一枚图标，墨迹中心落在宿主坐标系的 {@code (cx, cy)} 上。
     *
     * <p>回调里每帧重算位置而不是构造时定好：这一整块面板的坐标全是按父组件当帧宽度算出来的。</p>
     */
    private LabelWidget icon(final AbstractWidget<?> host, final Supplier<String> glyph,
                            final double box, final DoubleSupplier cx, final DoubleSupplier cy,
                            final IntSupplier color) {
        return ListeningGlyph.add(host, glyph, box, cx, cy, color);
    }

    /** {@link #icon(AbstractWidget, Supplier, double, DoubleSupplier, DoubleSupplier, IntSupplier)} 的定值版本。 */
    private LabelWidget icon(final AbstractWidget<?> host, final String glyph, final double box,
                             final DoubleSupplier cx, final DoubleSupplier cy, final IntSupplier color) {
        return icon(host, () -> glyph, box, cx, cy, color);
    }

    /**
     * 每帧跟着算不透明度的图标。
     *
     * <p>另开一档而不是让基础版也管 alpha：占位音符那类图标是构造时 {@code setAlpha} 定死的，
     * 基础版每帧再写一次就把它们冲掉了。</p>
     */
    private LabelWidget icon(final AbstractWidget<?> host, final String glyph, final double box,
                             final DoubleSupplier cx, final DoubleSupplier cy, final IntSupplier color,
                             final DoubleSupplier alpha) {
        final LabelWidget mark = icon(host, () -> glyph, box, cx, cy, color);
        final RoundedRectWidget alphaDriver = new RoundedRectWidget();
        host.addChild(alphaDriver);
        // 借一个不画东西的组件在图标之后跑一次，把 alpha 写进去：图标自己的回调已经占用了。
        alphaDriver.setClickable(false).setBeforeRenderCallback(() -> {
            alphaDriver.setBounds(0, 0);
            alphaDriver.setAlpha(0f);
            mark.setAlpha((float) clamp01(alpha.getAsDouble()));
        });
        return mark;
    }

    /** 一条「图标 + 文字」信息：{@link #metaChips} 的一格。 */
    private static final class Chip {
        private final Supplier<String> glyph;
        private final Supplier<String> text;
        private final IntSupplier color;

        private Chip(Supplier<String> glyph, Supplier<String> text, IntSupplier color) {
            this.glyph = glyph;
            this.text = text;
            this.color = color;
        }
    }

    private static Chip meta(final String glyph, final Supplier<String> text) {
        return new Chip(() -> glyph, text, MpPartyOverlay::secondary);
    }

    private static Chip meta(final String glyph, final Supplier<String> text, final IntSupplier color) {
        return new Chip(() -> glyph, text, color);
    }

    private static Chip meta(final Supplier<String> glyph, final Supplier<String> text, final IntSupplier color) {
        return new Chip(glyph, text, color);
    }

    /**
     * 一行「图标 + 数值」的信息条，代替「A  ·  B  ·  C」那种要逐字读的长句。
     *
     * <p>文字为空的格子整格让位（后面的往左收），所以「没有邀请码的频道」「没有会员的房间」不会
     * 留下空洞。排版每帧重算：数值随时会变，宽度也跟着变。</p>
     */
    private void metaChips(final AbstractWidget<?> host, final DoubleSupplier x, final DoubleSupplier y,
                           final double box, final CFontRenderer font, final Chip... chips) {
        metaChips(host, x, y, box, font, () -> Double.MAX_VALUE, chips);
    }

    /**
     * 带右边界的信息条：{@code maxX} 之后的 chip 整个隐藏（不换行——这行只有一层高）。
     * 房间页的 chips 行与右上角两颗按钮同高，窄窗口下不钳制就会钻进按钮底下。
     */
    private void metaChips(final AbstractWidget<?> host, final DoubleSupplier x, final DoubleSupplier y,
                           final double box, final CFontRenderer font,
                           final DoubleSupplier maxX, final Chip... chips) {
        final boolean[][] visible = new boolean[chips.length][1];
        final double[][] slot = new double[chips.length][2];

        // 排版组件不画东西，只把每格的左上角写进 slot[]。它必须<b>先</b>建：子组件按插入顺序
        // 渲染，建在后面就意味着图标与文字每帧都在用上一帧的坐标（第一帧还全挤在原点）。
        final Panel layout = new Panel();
        host.addChild(layout);
        layout.setClickable(false).setBeforeRenderCallback(() -> {
            layout.setBounds(1, 1);
            layout.setPosition(0, 0);
            double pen = x.getAsDouble();
            double line = y.getAsDouble();
            double limit = maxX.getAsDouble();
            for (int index = 0; index < chips.length; index++) {
                String value = chips[index].text.get();
                slot[index][0] = pen;
                slot[index][1] = line;
                boolean show = has(value) && (pen + box + ICON_GAP + font.getStringWidthD(value) <= limit);
                visible[index][0] = show;
                if (!show) continue;
                pen += box + ICON_GAP + font.getStringWidthD(value) + 14.0;
            }
        });

        for (int index = 0; index < chips.length; index++) {
            final int self = index;
            final Chip spec = chips[index];
            // 位置由下面的排版回调统一写进 slot[]，这里只负责颜色与显隐。
            icon(host, () -> visible[self][0] ? spec.glyph.get() : "", box,
                    () -> slot[self][0] + box * .5, () -> slot[self][1], spec.color).setAlpha(.85f);
            final LabelWidget text = label(host, spec.text, font);
            text.setBeforeRenderCallback(() -> {
                boolean show = visible[self][0];
                text.setAlpha(show ? 1f : 0f);
                if (!show) return;
                text.setColor(spec.color.getAsInt());
                text.setPosition(slot[self][0] + box + ICON_GAP, inkTop(text, slot[self][1]));
            });
        }
    }

    private LabelWidget label(final AbstractWidget<?> host, String text, CFontRenderer font) {
        LabelWidget widget = new LabelWidget(text, font);
        host.addChild(widget);
        widget.setClickable(false);
        return widget;
    }

    private LabelWidget label(final AbstractWidget<?> host, Supplier<String> text, CFontRenderer font) {
        LabelWidget widget = new LabelWidget(text, font);
        host.addChild(widget);
        widget.setClickable(false);
        return widget;
    }

    /**
     * 一个按钮。{@code enabled} 为 null 表示永远可按。
     *
     * <p>不可用时用 alpha + {@code setClickable(false)}，而不是 {@code setHidden}：被隐藏的组件
     * 不再执行自己的回调，也就再没有机会把自己显示回来。行内按钮与幽灵按钮不可用时直接透明
     * （那一格本来就可能是空的），页面级按钮只变暗。</p>
     */
    private RoundedButtonWidget btn(final AbstractWidget<?> host, final Supplier<String> text,
                                    final BooleanSupplier enabled, final Runnable action,
                                    final int style, final Layout layout) {
        return btn(host, null, text, enabled, action, style, layout);
    }

    /** 页面与行内操作共用 SPlayer 按钮。主键到达时仍由控件复核权限。 */
    private RoundedButtonWidget btn(AbstractWidget<?> host, Supplier<String> glyph,
                                    Supplier<String> text, BooleanSupplier enabled, Runnable action,
                                    int style, Layout layout) {
        boolean row = style == STYLE_ROW || style == STYLE_ROW_DANGER || style == STYLE_ROW_PRIMARY;
        SheetButton button = new SheetButton(host, text == null ? () -> "" : text, row ? FontManager.pf14bold : FontManager.pf16bold,
                9, enabled, action);
        button.useTonalStyle(glyph, row ? 13 : text == null ? 18 : 15);
        button.tone(tone(style));
        button.setBeforeRenderCallback(() -> {
            layout.apply(button);
            boolean usable = enabled == null || enabled.getAsBoolean();
            button.setClickable(usable);
            button.setAlpha(usable ? 1f : row || style == STYLE_GHOST ? 0f : .48f);
        });
        return button;
    }

    // ──────────────────────────── 封面 ────────────────────────────

    /**
     * 取一首歌的封面纹理位置，顺手把没下载过的那张排进下载队列。
     *
     * <p>{@code MpTrack.cover} 一直在协议里，只是上一版没画。纹理还没到时返回的位置是空的，
     * {@link RoundedImageWidget} 自己会跳过绘制，底下的占位面露出来，不会是个洞。</p>
     */
    private Location coverLocation(final MpTrack track, final boolean big) {
        if (track == null) return null;
        Music music = musicOf(track);
        Location location = big ? music.getCoverLocation() : music.getSmallCoverLocation();
        if (location == null) return null;
        if (TextureManager.getInstance().getTexture(location) != null) return location;

        String key = track.key() + (big ? "@big" : "@small");
        if (coverAsked.add(key)) {
            String url = music.getCoverUrl(big ? 160 : 64);
            if (has(url)) {
                Textures.downloadTextureAndLoadAsync(url, location);
            } else {
                // 封面地址还没到（例如刚点的歌），下一帧再问一次。
                coverAsked.remove(key);
            }
        }
        return location;
    }

    private Music musicOf(final MpTrack track) {
        String key = track.key();
        Music music = musicCache.get(key);
        if (music == null) {
            // 房间换过几十首之后就没必要留着旧的了，整批丢掉比逐个淘汰简单可靠。
            if (musicCache.size() > 64) {
                musicCache.clear();
                coverAsked.clear();
            }
            music = track.toMusic();
            musicCache.put(key, music);
        }
        return music;
    }

    // ──────────────────────────── 纯工具 ────────────────────────────

    private static String mmss(long millis) {
        if (millis <= 0L) return "00:00";
        long total = millis / 1000L;
        long minutes = total / 60L;
        long seconds = total % 60L;
        return (minutes < 10 ? "0" : "") + minutes + ":" + (seconds < 10 ? "0" : "") + seconds;
    }

    /** 取一段文字的首个字（码点安全）。头像与封面占位共用：没有图就用字，别留空盒子。 */
    private static String initial(String value) {
        if (!has(value)) return "";
        String trimmed = value.trim();
        return new String(Character.toChars(trimmed.codePointAt(0))).toUpperCase(java.util.Locale.ROOT);
    }

    private static double clamp01(double value) {
        return value < 0.0 ? 0.0 : Math.min(value, 1.0);
    }

    /**
     * 在两个 {@code 0xRRGGBB} 之间线性插值。
     *
     * <p>只混 RGB：{@code AbstractWidget.setColor(int)} 走 {@code new Color(int)}，高位 alpha
     * 会被丢掉（透明度由组件自己的 alpha 决定），传半透明色没有意义。</p>
     */
    private static int mix(int from, int to, double amount) {
        double t = clamp01(amount);
        int r = channel((from >> 16) & 0xFF, (to >> 16) & 0xFF, t);
        int g = channel((from >> 8) & 0xFF, (to >> 8) & 0xFF, t);
        int b = channel(from & 0xFF, to & 0xFF, t);
        return (r << 16) | (g << 8) | b;
    }

    private static int channel(int from, int to, double t) {
        return Math.max(0, Math.min(255, (int) Math.round(from + (to - from) * t)));
    }

    // ──────────────────────────── 自定义绘制件 ────────────────────────────

    private interface Layout {
        void apply(RoundedButtonWidget button);
    }

    private interface Placement {
        void apply(RoundedRectWidget widget);
    }

    /**
     * 行底板。
     *
     * <p>自己算一次悬停：框架的 {@code hovering} 在<b>任意可点子组件</b>被悬停时会被清掉，
     * 而每一行里都有两三颗按钮，直接用它的话鼠标一挪到按钮上整行的悬停态就塌了。</p>
     */
    private final class Row extends RoundedRectWidget {

        private double hover;
        private double reveal;

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean inside = getAlpha() > .5f && testHovered(mouseX, mouseY);
            hover = WidgetFeedback.approach((float) hover, inside ? 1 : 0);
            super.onRender(mouseX, mouseY);
        }
    }

    /**
     * 一块能滚的列表。
     *
     * <p>滚动位置是 {@code double}：{@link #base()} 决定槽位绑哪条数据，{@link #frac()} 决定这一帧
     * 整列往上挪多少像素。于是滚轮一格是「平滑滑过去」而不是「整行跳一下」，而组件数量始终是
     * {@code rows + 1} 个槽位，翻页不分配任何东西。</p>
     *
     * <p>滚轮挂在容器上而不是每一行上，这样整块区域（含行内按钮）都能滚。</p>
     */
    private final class ListView extends Panel {

        private final IntSupplier size;
        private final int maxRows;
        private final UniformRows window = new UniformRows();
        private final IntSupplier fit;

        private double target;
        private double actual;
        private long lastScrollAt;

        private ListView(IntSupplier size, int maxRows, IntSupplier fit) {
            this.size = size;
            this.maxRows = maxRows;
            this.fit = fit;
        }

        private final ExponentialFollow scroll = new ExponentialFollow(0);

        private int rows() {
            int want = fit.getAsInt();
            if (want < 1) return 1;
            return Math.min(want, maxRows);
        }

        private double clampScroll(double value) {
            return UniformRows.clampOffset(value, size.getAsInt(), rows());
        }

        /** 最近一次滚动的新鲜度：用来让滚动条自己淡掉。 */
        private double recency() {
            long idle = System.currentTimeMillis() - lastScrollAt;
            return clamp01((1500.0 - idle) / 500.0);
        }

        private int base() {
            return window.first();
        }

        private double frac() {
            return window.fraction();
        }

        @Override
        public boolean canBeScrolled() {
            return size.getAsInt() > rows();
        }

        @Override
        public boolean onDWheel(double mouseX, double mouseY, int dWheel) {
            if (dWheel == 0 || wheelConsumed) return true;
            wheelConsumed = true;
            lastScrollAt = System.currentTimeMillis();
            target = clampScroll(target + (dWheel > 0 ? -1 : 1));
            return true;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            int total = size.getAsInt(), visible = rows();
            target = UniformRows.clampOffset(target, total, visible);
            // 数据缩短后当帧回到有效区间，避免末页的旧槽位继续响应。
            actual = UniformRows.clampOffset(follow(scroll, target, 38), total, visible);
            if (actual != scroll.value()) scroll.jump(actual);
            window.update(total, actual, visible, 1, 0, 1);
            super.onRender(mouseX, mouseY);
        }

        @Override
        protected void beforeRenderChildren(double mouseX, double mouseY) {
            // 模板抄 ScrollPanel：模板裁剪负责常规遮挡，投影裁剪是硬边界，
            // 圆角封面会开新的模板层级，但越不过这块矩形。
            ScissorClipManager.begin(getX(), getY(), getWidth(), getHeight());
            StencilClipManager.beginClip(() -> Rect.draw(getX(), getY(), getWidth(), getHeight(), -1));
        }

        @Override
        protected void afterRenderChildren(double mouseX, double mouseY) {
            try {
                StencilClipManager.endClip();
            } finally {
                ScissorClipManager.end();
            }
        }

        @Override
        protected boolean shouldClickChildren(double mouseX, double mouseY) {
            // 只有鼠标真的在列表里才把点击派下去：被裁掉的那半行不该还能点。
            return testHovered(mouseX, mouseY);
        }
    }
}