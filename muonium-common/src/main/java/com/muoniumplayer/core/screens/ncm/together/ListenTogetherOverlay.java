package com.muoniumplayer.core.screens.ncm.together;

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
    private static final int OK_COLOR = 0x53C68C;
    private static final int ERROR_COLOR = 0xF1767D;

    private enum Page { OVERVIEW, OFFICIAL, JOIN }
    private Page page = Page.OVERVIEW;
    private Panel home, connecting, officialRoom;
    private String roomError = "";
    private boolean builtWithRoom;
    private boolean builtWithRelay;

    private TextFieldWidget inviteField;
    private String joinHint = "支持整条分享链接、房间号#邀请人ID，或只有房间号";
    private int joinHintColor = 0xAEB5C4;

    public void onInit() {
        showOverview();
    }

    public void handleEscape() {
        if (page != Page.OVERVIEW) {
            // NcmSheet#back(Runnable) 把这次翻页标成反向，让 pageDelta 朝负向滑回总览页。
            back(this::showOverview).run();
        } else {
            dispose();
        }
    }

    @Override
    public boolean onKeyTypedReceived(char typedChar, int keyCode) {
        // ESC 必须留给 NCMScreen 的模态链路（回总览 / 关弹窗），不能被输入框吃掉。
        if (keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_ESCAPE) return false;
        if (page == Page.JOIN && inviteField != null && inviteField.isFocused()) {
            inviteField.onKeyTyped(typedChar, keyCode);
            return true;
        }
        return false;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (page == Page.OVERVIEW && home != null) {
            if (builtWithRoom != (MpRelay.engaged() || otherRoom())
                    || builtWithRelay != RelayAccess.available()) showOverview();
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
        beginPage();
        page = Page.OVERVIEW;
        roomError = "";
        inviteField = null;
        builtWithRoom = MpRelay.engaged() || otherRoom();
        builtWithRelay = RelayAccess.available();
        Panel dialog = sheet(476, () -> ListenTogetherService.isActive() ? 544.0 :
                builtWithRoom || builtWithRelay ? 408.0 : 302.0);
        Panel full = section(dialog);
        header(full, PartyIcons.HEADPHONES, "一起听", () -> {
            if (ListenTogetherService.isActive()) return ListenTogetherService.backendLabel() + " · 已连接";
            if (builtWithRoom) return "与房间成员同步播放";
            return builtWithRelay ? "创建房间，或用朋友发来的房间号加入" : "选择一种连接方式";
        }, ListenTogetherOverlay::accent);
        full.setBeforeRenderCallback(() -> {
            full.setBounds(0, 0, dialog.getWidth(), 64);
            full.setAlpha(dialog.getHeight() >= 240 ? 1f : 0f);
        });
        Panel compact = section(dialog);
        compact.setBeforeRenderCallback(() -> {
            compact.setBounds(0, 0, dialog.getWidth(), 39);
            compact.setAlpha(dialog.getHeight() < 240 ? 1f : 0f);
        });
        icon(compact, PartyIcons.HEADPHONES, ICON_M, () -> 30, () -> 19, ListenTogetherOverlay::accent);
        line(compact, () -> "一起听", 46, 19, 90, true);
        line(compact, () -> "滚动查看更多连接方式", 112, 19, 14, false);
        connecting = section(dialog);
        buildConnecting(connecting);
        officialRoom = section(dialog);
        room.build(officialRoom);
        home = section(dialog);
        buildHome(home);
        addStatusLine(dialog);
    }

    private boolean otherRoom() {
        return MpPartyClient.inRoom() || MpDirect.isActive() || MpDirect.isPendingJoin();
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
        boolean relayAvailable = RelayAccess.available();
        boolean inSession = MpRelay.engaged() || otherRoom();
        var list = feed(body(host, () -> host.getHeight() < 240 ? 38 : 64, () -> 25));
        if (inSession || relayAvailable) {
            var row = strip(list, 122);
            var panel = plain(card(row, 0, () -> 3, () -> 111,
                    () -> mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND), accent(), .12)));
            icon(panel, PartyIcons.GROUP, ICON_L, () -> 28, () -> 31, ListenTogetherOverlay::accent);
            line(panel, this::summary, 51, 21, 96, true);
            line(panel, () -> {
                if (!inSession) return "不必在同一个游戏服务器，分享六位房间号即可";
                if (MpRelay.engaged() && MpRelay.instance().isPending()) return "可以返回连接页取消";
                var song = MpPartyClient.currentTrack();
                return song == null ? "去房间点一首歌" : "正在听  " + song.name;
            }, 51, 44, 12, false);
            pill(panel, null, () -> inSession ? (MpRelay.engaged() && MpRelay.instance().isPending()
                    ? "连接中" : "已连接") : "跨服", ListenTogetherOverlay::accent,
                    () -> panel.getWidth() - 14, () -> 21);
            Panel controls = new Panel();
            panel.addChild(controls);
            controls.setBeforeRenderCallback(() -> controls.setBounds(0, 0, panel.getWidth(), panel.getHeight()));
            if (inSession) {
                homeButton(controls, 63, 0, MpRelay.engaged() ? 2 : 1, true, () -> "返回房间", this::openCurrent);
                if (MpRelay.engaged()) homeButton(controls, 63, 1, 2, false,
                        () -> MpRelay.instance().isPending() ? "查看连接" : "邀请好友", this::openRelayRoom);
            } else {
                homeButton(controls, 63, 0, 2, true, () -> "创建好友房间", () -> {
                    if (MpRelay.engaged() || otherRoom()) { openCurrent(); return; }
                    if (!RelayAccess.loggedIn()) { roomError = "请先登录 IRC 账号，再创建好友房间"; return; }
                    openRelayRoom();
                    NCMScreen.getInstance().mpPartyOverlay.createFriendRoom();
                });
                homeButton(controls, 63, 1, 2, false, () -> "输入邀请码", this::openRelayRoom);
            }
        }
        sectionLabel(strip(list, 24), inSession ? "切换房间前请先退出当前房间" : "更多连接方式",
                () -> 5, ListenTogetherOverlay::accent);
        route(strip(list, 56), 1, PartyIcons.GROUP, "本服与局域网",
                () -> MpPartyClient.serverPresent() ? "查看大厅、房间和邀请" : "进入支持一起听的服务器或开放局域网",
                () -> {
                    if (MpRelay.engaged() || MpDirect.isActive() || MpDirect.isPendingJoin())
                        roomError = "请先退出当前房间，再进入本服房间";
                    else openServerRoom();
                });
        route(strip(list, 56), 2, PartyIcons.LINK, "直连房间", () -> "自己开端口，或使用房主的地址加入",
                () -> {
                    if (MpRelay.engaged() || MpPartyClient.inRoom() && !MpDirect.isActive())
                        roomError = "请先退出当前房间，再使用直连";
                    else openDirectRoom();
                });
        route(strip(list, 56), 3, PartyIcons.NOTE, "音乐平台一起听",
                () -> ListenTogetherService.isAvailable() ? ListenTogetherService.backendLabel() + " · 使用平台邀请链接或邀请码"
                        : needsSourceSwitch() ? "切换到网易云音乐或酷狗音乐" : unavailableActionLabel(), () -> {
            if (MpRelay.engaged() || otherRoom()) { roomError = "请先退出当前房间，再使用官方一起听"; return; }
            if (ListenTogetherService.isAvailable()) { showOfficialPage(); return; }
            dispose();
            if (needsSourceSwitch()) NCMScreen.getInstance().openMusicSourceManager();
            else NCMScreen.getInstance().openAccountManager();
        });
    }

    private void line(AbstractWidget<?> host, Supplier<String> text, double x, double y, double right, boolean title) {
        LabelWidget value = label(host, text, title ? FontManager.pf14bold : FontManager.pf12);
        value.setBeforeRenderCallback(() -> {
            value.setColor(NCMScreen.getColor(title ? NCMScreen.ColorType.PRIMARY_TEXT : NCMScreen.ColorType.SECONDARY_TEXT));
            value.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            value.setMaxWidth(Math.max(1, host.getWidth() - x - right));
            value.setPosition(x, inkTop(value, y));
        });
    }

    private void route(Panel host, int slot, String glyph, String title, Supplier<String> detail, Runnable open) {
        var tile = card(host, slot, () -> 2, () -> 49,
                () -> NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND));
        tile.setClickable(true).setShouldOverrideMouseCursor(true);
        tile.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            roomError = "";
            open.run();
            return true;
        });
        icon(tile, glyph, ICON_M, () -> 25, () -> 24, ListenTogetherOverlay::accent);
        line(tile, () -> title, 46, 16, 34, true);
        line(tile, detail, 46, 34, 34, false);
        icon(tile, PartyIcons.CHEVRON_RIGHT, ICON_M, () -> tile.getWidth() - 18, () -> 24,
                () -> NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
    }

    private void openCurrent() {
        if (MpRelay.engaged() && MpRelay.instance().isPending()) openRelayRoom();
        else if (MpDirect.isPendingJoin()) openDirectRoom();
        else openServerRoom();
    }

    private void homeButton(Panel host, double y, int column, int count, boolean primary,
                            Supplier<String> text, Runnable action) {
        SheetButton button = new SheetButton(host, text, FontManager.pf12bold, 9, () -> {
            roomError = "";
            action.run();
        });
        button.tone(primary ? SheetButton.Tone.PRIMARY : SheetButton.Tone.NORMAL);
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

    private void addStatusLine(final Panel dialog) {
        LabelWidget status = new LabelWidget(() -> {
            if (!roomError.isEmpty()) return roomError;
            if (ListenTogetherService.isEngaged() || ListenTogetherService.isStatusError()) return ListenTogetherService.getStatusText();
            if (MpRelay.engaged()) return "好友房间由房主维持，房主离开后房间关闭";
            return builtWithRelay ? "登录 IRC 后，凭 6 位邀请码加入好友房间" : "安装匹配的 Muonium IRC 并登录后可使用跨服房间";
        }, FontManager.pf12);
        dialog.addChild(status);
        status.setClickable(false);
        status.setBeforeRenderCallback(() -> {
            status.setColor(!roomError.isEmpty() || ListenTogetherService.isStatusError() ? ERROR_COLOR
                    : ListenTogetherService.isActive() ? OK_COLOR
                    : NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            status.setMaxWidth(Math.max(1, dialog.getWidth() - 32));
            status.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            status.setPosition(PAD + CARD_INSET, inkTop(status, dialog.getHeight() - 13));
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

        final Panel dialog = sheet(452, () -> 232.0);
        addTitle(dialog, "官方一起听 · " + ListenTogetherService.backendLabel(),
                "用你的 " + ListenTogetherService.backendLabel() + " 账号开房，或加入好友的房间");

        LabelWidget createTitle = new LabelWidget("创建房间", FontManager.pf14bold);
        dialog.addChild(createTitle);
        createTitle.setClickable(false);
        createTitle.setBeforeRenderCallback(() -> {
            createTitle.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            createTitle.setPosition(16, 66);
        });
        LabelWidget createSub = new LabelWidget(
                ListenTogetherService.ownedByKuGou()
                        ? "生成房间与邀请码，你的播放、暂停、切歌同步给好友"
                        : "生成房间与分享链接，你的播放、暂停、切歌同步给好友",
                FontManager.pf12);
        dialog.addChild(createSub);
        createSub.setClickable(false);
        createSub.setBeforeRenderCallback(() -> {
            createSub.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            createSub.setMaxWidth(Math.max(1, dialog.getWidth() - 32));
            createSub.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            createSub.setPosition(16, 88);
        });

        LabelWidget joinTitle = new LabelWidget("加入房间", FontManager.pf14bold);
        dialog.addChild(joinTitle);
        joinTitle.setClickable(false);
        joinTitle.setBeforeRenderCallback(() -> {
            joinTitle.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            joinTitle.setPosition(16, 118);
        });
        LabelWidget joinSub = new LabelWidget("粘贴好友发来的分享链接或邀请码", FontManager.pf12);
        dialog.addChild(joinSub);
        joinSub.setClickable(false);
        joinSub.setBeforeRenderCallback(() -> {
            joinSub.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            joinSub.setMaxWidth(Math.max(1, dialog.getWidth() - 32));
            joinSub.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            joinSub.setPosition(16, 140);
        });

        SheetButton create = new SheetButton(dialog, () -> "创建房间", FontManager.pf12bold, 8, () -> {
            ListenTogetherService.createRoom();
            showOverview();
        });
        create.tone(SheetButton.Tone.PRIMARY);
        create.setBeforeRenderCallback(() -> create.place(dialog.getHeight() - 56, 0, 2, 34));

        SheetButton join = new SheetButton(dialog, () -> "加入房间", FontManager.pf12bold, 8, this::showJoinPage);
        join.setBeforeRenderCallback(() -> join.place(dialog.getHeight() - 56, 1, 2, 34));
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
        joinHintColor = 0xAEB5C4;

        final Panel dialog = sheet(452, () -> 262.0);
        addTitle(dialog, "加入房间",
                ListenTogetherService.backendLabel() + "房间的加入页 · 粘贴对方发来的邀请码");

        final RoundedRectWidget surface = new RoundedRectWidget();
        dialog.addChild(surface);
        surface.setGlassRim(GlassLook.Surface.PLAYER);
        surface.setClickable(false);
        surface.setRadius(7);
        surface.setBeforeRenderCallback(() -> {
            surface.setBounds(Math.max(1, dialog.getWidth() - 32), 34);
            surface.setPosition(16, 86);
            surface.setColor(NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND));
            surface.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        final TextFieldWidget field = new TextFieldWidget(FontManager.pf12);
        dialog.addChild(field);
        field.getTextField().setMaxStringLength(512);
        field.setEnabled(true).setFocused(true);
        field.setPlaceholder(kugouRoom
                ? "kugou:……"
                : "https://st.music.163.com/listen-together/share/?… 或 房间号#邀请人ID");
        field.drawUnderline(false);
        field.setBeforeRenderCallback(() -> {
            field.setBounds(Math.max(1, surface.getWidth() - 12), Math.max(1, surface.getHeight() - 8));
            field.setPosition(surface.getRelativeX() + 6, surface.getRelativeY() + 4);
            field.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            field.setDisabledTextColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
        });
        inviteField = field;

        final LabelWidget hint = new LabelWidget(() -> joinHint, FontManager.pf12);
        dialog.addChild(hint);
        hint.setClickable(false);
        hint.setBeforeRenderCallback(() -> {
            hint.setColor(joinHintColor);
            hint.setMaxWidth(Math.max(1, dialog.getWidth() - 32));
            hint.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            hint.setPosition(16, 132);
        });

        SheetButton confirm = new SheetButton(dialog, () -> "加入房间", FontManager.pf12bold, 8, () -> {
            String invite = field.getText() == null ? "" : field.getText().trim();
            if (invite.isEmpty()) {
                joinHint = "请先粘贴分享链接或邀请码";
                joinHintColor = ERROR_COLOR;
                return;
            }
            ListenTogetherService.joinRoom(invite, 0L);
            back(this::showOverview).run();
        });
        confirm.tone(SheetButton.Tone.PRIMARY);
        confirm.setBeforeRenderCallback(() -> confirm.place(dialog.getHeight() - 56, 0, 1, 34));
    }

    private void addTitle(Panel dialog, String titleText, String subtitleText) {
        subHeader(dialog, back(this::showOverview), () -> titleText, () -> subtitleText, ListenTogetherOverlay::accent);
    }
}
