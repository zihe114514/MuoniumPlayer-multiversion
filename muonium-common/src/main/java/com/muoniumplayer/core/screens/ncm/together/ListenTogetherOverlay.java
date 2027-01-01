package com.muoniumplayer.core.screens.ncm.together;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.ListenTogetherService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.NcmSheet;
import com.muoniumplayer.core.screens.ncm.controls.SheetButton;
import com.muoniumplayer.core.screens.ncm.panels.PanelLoadingWidget;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.party.ui.PartyIcons;
import com.muoniumplayer.party.ui.ListeningGlyph;
import com.muoniumplayer.party.ui.ListeningArtwork;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.screens.ncm.NcmExpressivePalette;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.widgets.DialogWidgets;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.party.direct.MpDirect;
import com.muoniumplayer.party.relay.MpRelay;
import com.muoniumplayer.party.relay.RelayAccess;

import java.util.function.Supplier;

/**
 * 「一起听」二级弹窗：建房 / 加入 / 房间态三合一，网易云与酷狗两种官方房间共用这一块面板。
 *
 * <p>房间状态由 {@link ListenTogetherService} 的后台线程推进，随时可能变化，因此这里
 * <b>不按状态重建控件树</b>：总览页预建入口、连接中和房间视图，每帧只切 {@code setHidden}。
 * 仅在用户主动切换总览、官方入口和加入页时重新装配。</p>
 *
 * <p>弹窗骨架与翻页动效交给 {@link NcmSheet}：遮罩、玻璃底板、错峰入场、翻页方向与
 * 高度补间都从基类拿，这里只写「有哪些内容」。</p>
 *
 * <p><b>为什么这一页只认门面、不直接叫某个源的服务。</b>两家的房间服务方法是照着彼此写的
 * （状态机与角色枚举同名同集合），而面板只想问「能进吗、在哪个阶段、成员有谁」。若在三十多个
 * 调用点上各判一次音源，最容易出的事故不是崩溃，而是<b>把网易云的房号拿去发酷狗的心跳</b>——
 * 两边都不报错，只是静默失灵。归属由门面的 {@code ownedByKuGou()} 定：谁正开着房间就还是谁的，
 * 没房间时才看当前音源。两家能力的差集（酷狗查不到他人会员状态、网易云没有房间聊天）
 * 也集中写在那一层，界面上因此不会出现「看着像做了、其实没有」的开关。</p>
 */
public final class ListenTogetherOverlay extends NcmSheet {

    private final ListenRoomView room = new ListenRoomView();
    private static final int ERROR_COLOR = 0xF1767D;

    private enum Page { OVERVIEW, OFFICIAL, JOIN, ACCESS }
    private Page page = Page.OVERVIEW;
    private Panel home, connecting, officialRoom;
    private String roomError = "";
    private boolean builtWithRoom;
    private boolean builtWithRelay;
    private boolean builtForKugou;

    private TextFieldWidget inviteField;
    private String joinHint = "支持整条分享链接、房间号#邀请人ID，或只有房间号";
    private boolean joinError;
    private Runnable submit;

    @Override
    protected LabelWidget icon(AbstractWidget<?> host, Supplier<String> glyph, double size,
                               DoubleSupplier x, DoubleSupplier y, IntSupplier tint) {
        return ListeningGlyph.add(host, glyph, size, x, y, tint);
    }

    @Override
    protected Panel sheet(double width, DoubleSupplier height, IntSupplier surface) {
        Panel dialog = super.sheet(width, height, surface);
        dialog.enableTooltipLayer(() -> !closing);
        return dialog;
    }

    public void onInit() {
        showOverview();
    }

    public void handleEscape() {
        if (closing) return;
        if (page == Page.OVERVIEW && room.cancelLeave()) return;
        if (page == Page.JOIN) {
            back(this::showOfficialPage).run();
        } else if (!hasGameUi()) {
            dispose();
        } else if (page != Page.OVERVIEW) {
            // NcmSheet#back(Runnable) 把这次翻页标成反向，让 pageDelta 朝负向滑回总览页。
            back(this::showOverview).run();
        } else {
            dispose();
        }
    }

    @Override
    public boolean onKeyTypedReceived(char typedChar, int keyCode) {
        // ESC 必须留给 NCMScreen 的模态链路（回总览 / 关弹窗），不能被输入框吃掉。
        if (closing || keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_ESCAPE) return false;
        if (page == Page.JOIN && inviteField != null && inviteField.isFocused()) {
            if (submit != null && (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER)) {
                submit.run();
                return true;
            }
            inviteField.onKeyTyped(typedChar, keyCode);
            return true;
        }
        return false;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (!closing && page == Page.OVERVIEW && home != null) {
            if (hasGameUi() && (builtWithRoom != (MpRelay.engaged() || otherRoom())
                    || builtWithRelay != (RelayAccess.available() || RelayAccess.hasUi())
                    || builtForKugou != ListenTogetherService.ownedByKuGou())) showOverview();
            if (!hasGameUi() && !ListenTogetherService.isEngaged()) {
                showOfficialPage();
                return;
            }
            boolean busy = ListenTogetherService.getPhase() == ListenTogetherService.Phase.CONNECTING;
            boolean active = ListenTogetherService.isActive();
            connecting.setHidden(!busy);
            officialRoom.setHidden(!active);
            home.setHidden(busy || active);
            room.update(active);
        }
        super.onRender(mouseX, mouseY);
    }

    private void showOverview() {
        if (!hasGameUi() && !ListenTogetherService.isEngaged()) {
            showOfficialPage();
            return;
        }
        beginPage();
        page = Page.OVERVIEW;
        submit = null;
        roomError = "";
        inviteField = null;
        builtWithRoom = hasGameUi() && (MpRelay.engaged() || otherRoom());
        builtWithRelay = hasGameUi() && (RelayAccess.available() || RelayAccess.hasUi());
        builtForKugou = ListenTogetherService.ownedByKuGou();
        boolean feature = builtWithRoom || builtWithRelay;
        Panel dialog = sheet(394, () -> {
            if (ListenTogetherService.isActive()) return 452;
            if (ListenTogetherService.getPhase() == ListenTogetherService.Phase.CONNECTING) return 198;
            double base = builtWithRoom ? 253 : feature ? 318 : 268;
            return base + (statusVisible() ? 22 : 0);
        }, SPlayerStyle::bright);
        Panel header = veil(dialog, this::headerGate);
        LabelWidget title = label(header, () -> ListenTogetherService.isActive()
                ? ListenTogetherService.backendLabel() + "一起听" : "一起听", FontManager.pf24bold);
        title.setBeforeRenderCallback(() -> title.setColor(SPlayerStyle.onSurface())
                .setPosition(20, inkTop(title, 23)));
        SheetButton close = actionButton(header, PartyIcons.CLOSE, "", this::dispose);
        close.setTooltip("关闭");
        close.setBeforeRenderCallback(() -> close.setBounds(dialog.getWidth() - 41, 10, 26, 26));
        connecting = section(dialog);
        buildConnecting(connecting);
        officialRoom = section(dialog);
        var content = feed(body(officialRoom, () -> 48, () -> 68));
        room.build(strip(content, 312), officialRoom);
        home = section(dialog);
        if (hasGameUi()) buildHome(home);
        addStatusLine(dialog);
    }

    private boolean otherRoom() {
        return MpPartyClient.inRoom() || MpDirect.isActive() || MpDirect.isPendingJoin() || MpDirect.isHosting();
    }

    private String summary() {
        if (MpRelay.engaged()) {
            MpRelay r = MpRelay.instance();
            if (r.isPending()) return "正在连接好友房间…";
            return "好友房间  " + r.roomCode() + "    " + MpPartyClient.members().size() + " 人";
        }
        if (MpDirect.isPendingJoin()) return "正在连接直连房间…";
        if (otherRoom()) return (MpDirect.isActive() ? "直连房间" : "本服房间")
                + "    " + MpPartyClient.members().size() + " 人";
        return "好友房间";
    }

    private static int accent() { return NCMScreen.getColor(NCMScreen.ColorType.ACCENT); }

    private void buildHome(Panel host) {
        boolean relayAvailable = (RelayAccess.available() || RelayAccess.hasUi());
        boolean inSession = MpRelay.engaged() || otherRoom();
        String hostIssue = RelayAccess.roomIssue(true);
        String joinIssue = RelayAccess.roomIssue(false);
        var list = feed(body(host, () -> 45, () -> statusVisible() ? 27 : 5));
        DoubleSupplier artworkHeight = () -> Math.max(0, Math.min(82, list.getHeight()
                - (inSession ? 110 : relayAvailable ? 186 : 136)));
        var stage = strip(list, () -> artworkHeight.getAsDouble()
                + (inSession ? 110 : relayAvailable ? list.getHeight() < 180 ? 143 : 186 : 136));
        ListeningArtwork art = new ListeningArtwork(stage, false);
        art.setBeforeRenderCallback(() -> {
            double reveal = cardGate(0);
            art.setAlpha((float) reveal);
            art.setBounds(0, 5 * (1 - reveal), stage.getWidth(), artworkHeight.getAsDouble());
        });
        Panel controls = new Panel();
        stage.addChild(controls);
        controls.setBeforeRenderCallback(() -> {
            double reveal = cardGate(1);
            double compact = list.getHeight() < 180 && relayAvailable && !inSession ? 21 : 0;
            controls.setBounds(10, artworkHeight.getAsDouble() + 6 * (1 - reveal) - compact, stage.getWidth() - 20, 103);
            controls.setAlpha((float) reveal);
        });
        centered(controls, () -> list.getHeight() < 180 && relayAvailable && !inSession ? "" :
                inSession ? summary() : relayAvailable ? "和好友一起听" : "选择连接方式", 16, true);
        centered(controls, () -> {
            if (!inSession && relayAvailable && !hostIssue.isEmpty()) {
                if (hostIssue.equals("upgrade") && joinIssue.isEmpty()) return "可用邀请码加入 · 创建房间需要赞助权益";
                return guidance(hostIssue, true);
            }
            if (!inSession) return relayAvailable ? "分享 6 位邀请码，不同服务器也能同步听歌" : "选择本服、直连或音乐平台，和朋友同步播放";
            if (MpRelay.engaged() && MpRelay.instance().isPending()) return "正在建立连接，可在连接页取消";
            if (MpDirect.isPendingJoin()) return "等待房主响应";
            var track = MpPartyClient.currentTrack();
            return track == null ? "进入房间，一起点第一首歌" : "正在听  " + track.name;
        }, 39, false);

        if (inSession) {
            boolean relay = MpRelay.engaged();
            homeButton(controls, 63, 0, relay ? 2 : 1, true, () -> "返回房间", this::openCurrent, PartyIcons.RADIO);
            if (relay) homeButton(controls, 63, 1, 2, false,
                    () -> MpRelay.instance().isPending() ? "查看连接" : "邀请好友", () -> {
                        if (MpRelay.engaged() && MpRelay.instance().isPending()) openRelayRoom();
                        else openInvitations();
                    }, PartyIcons.PERSON_ADD);
            return;
        }
        if (relayAvailable) {
            homeButton(controls, 63, 0, 2, true, () -> hostIssue.equals("login") ? "登录后建房" : "创建好友房间", () -> {
                if (MpRelay.engaged() || otherRoom()) { openCurrent(); return; }
                if (checkAccess(true)) return;
                if (!RelayAccess.loggedIn()) { roomError = "请先登录 IRC 账号，再创建好友房间"; return; }
                openRelayRoom();
                NCMScreen.getInstance().mpPartyOverlay.createFriendRoom();
            }, PartyIcons.ADD);
            homeButton(controls, 63, 1, 2, false, () -> "输入邀请码", () -> { if (!checkAccess(false)) openRelayRoom(); }, PartyIcons.KEY);
        }
        DoubleSupplier y = () -> artworkHeight.getAsDouble() + (relayAvailable ? list.getHeight() < 180 ? 87 : 119 : 69);
        divider(stage, () -> y.getAsDouble() - 4);
        shortcut(stage, y, 0, SPlayerIcons.GAMEPAD, "本服与局域网", () -> {
            if (MpRelay.engaged() || otherRoom()) openCurrent();
            else openServerRoom();
        });
        shortcut(stage, y, 1, PartyIcons.LINK, "直连房间", () -> {
            if (MpRelay.engaged() || otherRoom()) openCurrent();
            else openDirectRoom();
        });
        shortcut(stage, y, 2, PartyIcons.NOTE, "音乐平台", () -> {
            if (MpRelay.engaged() || otherRoom()) { openCurrent(); return; }
            showOfficialPage();
        });
    }

    private void centered(Panel host, Supplier<String> value, double y, boolean heading) {
        LabelWidget text = label(host, value, heading ? FontManager.pf28bold : FontManager.pf16);
        text.setBeforeRenderCallback(() -> {
            double width = Math.max(1, host.getWidth() - 24);
            text.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            text.setMaxWidth(width);
            text.setColor(heading ? SPlayerStyle.onSurface() : NcmExpressivePalette.live().muted());
            double ink = Math.min(width, text.getFont().getStringWidthD(text.getLabel()));
            text.setPosition((host.getWidth() - ink) * .5, inkTop(text, y));
        });
    }

    private SheetButton actionButton(Panel host, String glyph, String title, Runnable click) {
        var button = new SheetButton(host, () -> title, FontManager.pf16bold, 12, click);
        button.useTonalStyle(() -> glyph, 14);
        button.tone(SheetButton.Tone.GHOST);
        return button;
    }

    private void shortcut(Panel host, DoubleSupplier top, int column, String glyph, String title, Runnable click) {
        var hit = new SheetButton(host, () -> "", FontManager.pf16, 9, click);
        hit.useTonalStyle(null, 0);
        hit.tone(SheetButton.Tone.GHOST);
        hit.setBeforeRenderCallback(() -> {
            double width = (host.getWidth() - 32) / 3;
            double reveal = cardGate(2 + column);
            hit.setBounds(16 + width * column, top.getAsDouble() + 5 + 4 * (1-reveal), width, 52);
            hit.setAlpha((float) reveal);
        });
        icon(hit, glyph, 17, () -> hit.getWidth() * .5, () -> 16, ListenTogetherOverlay::accent);
        LabelWidget caption = label(hit, title, FontManager.pf16bold);
        caption.setBeforeRenderCallback(() -> {
            caption.setColor(SPlayerStyle.onSurface());
            caption.setPosition((hit.getWidth() - caption.getFont().getStringWidthD(title)) * .5, inkTop(caption, 37));
        });
    }

    private void openInvitations() {
        if (!RelayAccess.openUi("invite")) openRelayRoom();
    }

    private static String guidance(String issue, boolean host) {
        String operation = host ? "创建好友房间" : "加入好友房间";
        return switch (issue) {
            case "login" -> "请先登录 IRC 账号，再" + operation;
            case "upgrade" -> operation + "需要赞助权益";
            case "expired" -> "赞助已到期，请续期或切换 IRC 账号";
            case "restricted" -> "账号受限，请在 IRC 账号与帮助中查看原因";
            case "maintenance" -> "服务正在维护，请稍后重试";
            case "closed" -> "服务器未向当前账号开放" + operation + "权限";
            default -> "";
        };
    }

    private boolean checkAccess(boolean host) {
        String issue = RelayAccess.roomIssue(host);
        if (issue.isEmpty()) return false;
        showAccess(host, issue);
        return true;
    }

    public void showAccess(boolean host, String issue) {
        beginPage();
        page = Page.ACCESS;
        inviteField = null;
        var dialog = sheet(410, () -> 288, SPlayerStyle::bright);
        subHeader(dialog, back(this::showOverview), () -> host ? "创建好友房间" : "加入好友房间",
                () -> guidance(issue, host), ListenTogetherOverlay::accent);
        var list = feed(body(dialog, () -> 62, () -> 12));
        boolean upgrade = issue.equals("upgrade") || issue.equals("expired");
        boolean login = issue.equals("login");
        if (RelayAccess.hasUi()) route(strip(list, 56), 0, upgrade ? PartyIcons.VIP : PartyIcons.PERSON,
                upgrade ? "查看赞助权益" : login ? "登录 IRC" : "账号与帮助",
                () -> upgrade ? "比较开房权限、房间人数和账号有效期" : login ? "使用聊天账号，音乐平台登录不能代替 IRC" : "查看账号限制与申诉入口",
                () -> RelayAccess.openUi(upgrade ? "benefits" : login ? "login" : "account"));
        if (host && RelayAccess.roomIssue(false).isEmpty()) route(strip(list, 56), 1, PartyIcons.KEY,
                "用邀请码加入", () -> "当前账号可以加入其他人创建的好友房间", this::openRelayRoom);
        route(strip(list, 56), 2, PartyIcons.LINK, "其他一起听方式",
                () -> "返回选择本服、局域网、直连或音乐平台", back(this::showOverview));
    }

    private void line(AbstractWidget<?> host, Supplier<String> text, double x, double y, double right, boolean title) {
        line(host, text, x, y, () -> right, title);
    }

    private void line(AbstractWidget<?> host, Supplier<String> text, double x, double y, DoubleSupplier right, boolean title) {
        LabelWidget value = label(host, text, title ? FontManager.pf18bold : FontManager.pf16);
        value.setBeforeRenderCallback(() -> {
            value.setColor(title ? NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT) : NcmExpressivePalette.live().muted());
            value.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            double inset = right.getAsDouble();
            value.setMaxWidth(Math.max(1, host.getWidth() - x - inset));
            value.setPosition(x, inkTop(value, y));
        });
    }

    private void route(Panel host, int slot, String glyph, String title, Supplier<String> detail, Runnable open) {
        var tile = card(host, slot, () -> 1, () -> 52, ListenTogetherOverlay::accent);
        tile.outlined = false;
        tile.setRadius(9);
        tile.setBeforeRenderCallback(() -> {
            double reveal = cardGate(slot);
            DialogWidgets.placeCard(tile, 16, 1 + (1 - reveal) * 6, 52, pageSlide() * (1 - reveal),
                    accent(), (float) (.10 * tile.hover));
            tile.setAlpha((float) reveal);
        });
        tile.setClickable(true).setShouldOverrideMouseCursor(true);
        tile.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            roomError = "";
            open.run();
            return true;
        });
        icon(tile, glyph, ICON_L, () -> 23, () -> 26,
                () -> mix(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT), accent(), .2 + .8 * tile.hover));
        line(tile, () -> title, 46, 17, 38, true);
        line(tile, detail, 46, 36, 38, false);
        icon(tile, PartyIcons.CHEVRON_RIGHT, ICON_M, () -> tile.getWidth() - 22 + 3 * tile.hover, () -> 26,
                () -> NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
    }

    private void openCurrent() {
        if (MpRelay.engaged() && MpRelay.instance().isPending()) openRelayRoom();
        else if (!MpPartyClient.inRoom() && (MpDirect.isPendingJoin() || MpDirect.isHosting() || MpDirect.isActive())) openDirectRoom();
        else openServerRoom();
    }

    private void homeButton(Panel host, double y, int column, int count, boolean primary,
                            Supplier<String> text, Runnable action, String glyph) {
        SheetButton button = new SheetButton(host, text, FontManager.pf16bold, 17, () -> {
            roomError = "";
            action.run();
        });
        button.useTonalStyle(() -> glyph, 16);
        button.tone(primary ? SheetButton.Tone.PRIMARY : SheetButton.Tone.NORMAL);
        if (PartyIcons.SWEEP.equals(glyph)) button.tone(SheetButton.Tone.DESTRUCTIVE);
        button.setBeforeRenderCallback(() -> button.place(y, column, count, 34));
    }

    /** 一段内容的容器：本身不画任何东西，只是用来整段切显隐。 */
    private Panel section(final Panel dialog) {
        Panel panel = new Panel();
        dialog.addChild(panel);
        panel.setBeforeRenderCallback(() -> {
            panel.setBounds(Math.max(1, dialog.getWidth()), Math.max(1, dialog.getHeight()));
            panel.setPosition(0, 0);
        });
        return panel;
    }

    private boolean statusVisible() {
        return !roomError.isEmpty() || ListenTogetherService.isActive() || ListenTogetherService.isStatusError();
    }

    private void addStatusLine(final Panel dialog) {
        LabelWidget status = label(dialog, () -> !roomError.isEmpty() ? roomError :
                statusVisible() ? ListenTogetherService.getStatusText() : "", FontManager.pf14);
        status.setBeforeRenderCallback(() -> {
            status.setColor(!roomError.isEmpty() || ListenTogetherService.isStatusError() ?
                    NcmExpressivePalette.live().error() : NcmExpressivePalette.live().muted());
            status.setMaxWidth(Math.max(1, dialog.getWidth() - 40));
            status.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            status.setPosition(20, inkTop(status, dialog.getHeight() - 14));
        });
    }

    private void openServerRoom() {
        // 与来源面板跳账号面板同一套做法：先收掉自己，再开下一层，避免两层模态叠在一起。
        dispose();
        NCMScreen.getInstance().openMpParty();
    }

    private String unavailableActionLabel() {
        return needsSourceSwitch() ? "切换音乐来源" : "登录" + ListenTogetherService.backendLabel() + "账号";
    }

    /**
     * 这一侧不可用，到底是「当前来源根本没有房间实现」还是「来源对了但没登录」。
     *
     * <p>分开的理由：两种情况要给的不是同一个入口——前者该去来源面板，后者该去账号面板。
     * 合成一句「不是网易云就去换源」的话，酷狗登录着的时候点这颗按钮会被踢去换源。</p>
     */
    private boolean needsSourceSwitch() {
        MusicPlatform platform = MusicServices.getCurrentPlatform();
        return platform != MusicPlatform.NETEASE && platform != MusicPlatform.KUGOU;
    }

    // ──────────────────────────── 连接中 ────────────────────────────

    private void buildConnecting(final Panel host) {
        PanelLoadingWidget loading = new PanelLoadingWidget(ListenTogetherService::getStatusText);
        host.addChild(loading);
        loading.setClickable(false);
        loading.setBeforeRenderCallback(() -> {
            loading.setBounds(Math.max(1, host.getWidth()), 120);
            loading.setPosition(0, 74);
        });
    }

    private void showOfficialPage() {
        beginPage();
        page = Page.OFFICIAL;
        inviteField = null;

        if (!ListenTogetherService.isAvailable()) {
            Panel login = sheet(394, () -> 156, SPlayerStyle::bright);
            addTitle(login, "音乐平台一起听", needsSourceSwitch() ? "支持网易云音乐和酷狗音乐" : "使用平台账号和好友同步听歌");
            homeButton(login, 86, 0, 1, true, this::unavailableActionLabel, () -> {
                dispose();
                if (needsSourceSwitch()) NCMScreen.getInstance().openMusicSourceManager();
                else NCMScreen.getInstance().openAccountManager();
            }, PartyIcons.PERSON);
            return;
        }
        final Panel dialog = sheet(394, () -> 202.0, SPlayerStyle::bright);
        addTitle(dialog, "官方一起听 · " + ListenTogetherService.backendLabel(),
                "用你的 " + ListenTogetherService.backendLabel() + " 账号开房，或加入好友的房间");

        var list = feed(body(dialog, () -> 66, () -> 12));
        route(strip(list, 58), 0, PartyIcons.ADD, "创建房间",
                () -> ListenTogetherService.ownedByKuGou()
                        ? "生成邀请码，将播放、暂停和切歌同步给好友"
                        : "生成分享链接，将播放、暂停和切歌同步给好友",
                () -> {
                    ListenTogetherService.createRoom();
                    showOverview();
                });
        route(strip(list, 58), 1, PartyIcons.KEY, "加入房间",
                () -> ListenTogetherService.ownedByKuGou()
                        ? "粘贴好友发来的酷狗邀请码"
                        : "粘贴分享链接或填写房间号", this::showJoinPage);
    }

    private void openDirectRoom() {
        // 与服务器房间同款跳法：先收掉自己再开下一层，两层模态叠在一起会抢键盘与点击。
        dispose();
        NCMScreen.getInstance().openMpDirect();
    }

    private void openRelayRoom() {
        if (!MpRelay.engaged() && !RelayAccess.loggedIn()) {
            roomError = "请先登录 IRC 账号，再使用好友房间";
            return;
        }
        dispose();
        NCMScreen.getInstance().openMpRelay();
    }

    // ──────────────────────────── 加入房间页 ────────────────────────────

    private void showJoinPage() {
        beginPage();
        page = Page.JOIN;
        // 两家的邀请形态不是一回事：网易云有官方分享链接（也能只填房间号#邀请人ID），
        // 酷狗没有链接 scheme，只有本机面板上那串 kugou: 开头的短码。
        boolean kugouRoom = ListenTogetherService.ownedByKuGou();
        joinHint = kugouRoom
                ? "粘贴好友面板上的邀请码（kugou: 开头那一串）"
                : "支持整条分享链接、房间号#邀请人ID，或只有房间号";
        joinError = false;

        final Panel dialog = form(394, 214);
        subHeader(dialog, back(this::showOfficialPage), () -> "加入房间",
                () -> ListenTogetherService.backendLabel() + " · 粘贴好友发来的邀请", ListenTogetherOverlay::accent);

        var field = entry(dialog, kugouRoom ? "kugou:……" : "分享链接或房间号#邀请人ID", 512);
        final LabelWidget hint = new LabelWidget(() -> joinHint, FontManager.pf12);
        dialog.addChild(hint);
        hint.setClickable(false);
        hint.setBeforeRenderCallback(() -> {
            hint.setColor(joinError ? ERROR_COLOR : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            hint.setMaxWidth(Math.max(1, dialog.getWidth() - 32));
            hint.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            hint.setPosition(16, inkTop(hint, 128));
        });

        submit = () -> {
            String invite = field.getText() == null ? "" : field.getText().trim();
            if (invite.isEmpty()) {
                joinHint = "请先粘贴分享链接或邀请码";
                joinError = true;
                return;
            }
            ListenTogetherService.joinRoom(invite, 0L);
            back(this::showOverview).run();
        };
        SheetButton confirm = new SheetButton(dialog, () -> "加入房间", FontManager.pf16bold, 16, submit);
        confirm.useTonalStyle(() -> PartyIcons.KEY, 16);
        confirm.tone(SheetButton.Tone.PRIMARY);
        confirm.setBeforeRenderCallback(() -> confirm.place(dialog.getHeight() - 56, 0, 1, 34));
    }

    private Panel form(double width, double height) {
        Panel shell = sheet(width, () -> height, SPlayerStyle::bright);
        return strip(feed(body(shell, () -> 0, () -> 0)), height);
    }

    private TextFieldWidget entry(Panel dialog, String placeholder, int limit) {
        final RoundedRectWidget surface = new RoundedRectWidget();
        dialog.addChild(surface);
        surface.setGlassRim(GlassLook.Surface.PLAYER);
        surface.setClickable(false);
        surface.setRadius(9);
        surface.setBeforeRenderCallback(() -> {
            surface.setBounds(Math.max(1, dialog.getWidth() - 32), 36);
            surface.setPosition(16, 72);
            surface.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
            surface.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        final TextFieldWidget field = new TextFieldWidget(FontManager.pf16);
        dialog.addChild(field);
        field.getTextField().setMaxStringLength(limit);
        field.setEnabled(true).setFocused(true);
        field.setPlaceholder(placeholder);
        stroke(surface, 9, ListenTogetherOverlay::accent, () -> field.isFocused() ? .6 : 0);
        field.drawUnderline(false);
        field.setBeforeRenderCallback(() -> {
            field.setBounds(Math.max(1, surface.getWidth() - 12), Math.max(1, surface.getHeight() - 8));
            field.setPosition(surface.getRelativeX() + 6, surface.getRelativeY() + 4);
            field.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            field.setDisabledTextColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        });
        inviteField = field;

        return field;
    }

    private void addTitle(Panel dialog, String titleText, String subtitleText) {
        subHeader(dialog, hasGameUi() ? back(this::showOverview) : this::dispose,
                () -> titleText, () -> subtitleText, ListenTogetherOverlay::accent);
    }
}
