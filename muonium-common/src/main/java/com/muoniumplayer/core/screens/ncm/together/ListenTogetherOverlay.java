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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.concurrent.CompletableFuture;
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

    private enum Page { OVERVIEW, OFFICIAL, JOIN, FRIENDS, FRIEND_DETAIL, ADD }
    private Page page = Page.OVERVIEW;
    private Panel home, connecting, officialRoom;
    private String roomError = "";
    private boolean builtWithRoom;
    private boolean builtWithRelay;
    private boolean builtWithFriends;
    private boolean builtForKugou;

    private TextFieldWidget inviteField;
    private String joinHint = "支持整条分享链接、房间号#邀请人ID，或只有房间号";
    private boolean joinError;
    private boolean inviting;
    private Runnable submit;
    private final java.util.Set<String> sentTo = new java.util.HashSet<>();
    private String invitingId = "";
    private String invitationCode = "";
    private long copiedUntil;

    @Override
    protected LabelWidget icon(AbstractWidget<?> host, Supplier<String> glyph, double size,
                               DoubleSupplier x, DoubleSupplier y, IntSupplier tint) {
        return ListeningGlyph.add(host, glyph, size, x, y, tint);
    }

    public void onInit() {
        showOverview();
    }

    public void handleEscape() {
        if (closing) return;
        if (page == Page.OVERVIEW && room.cancelLeave()) return;
        if (page == Page.FRIENDS && inviting) {
            returnFromFriends();
        } else if (page == Page.JOIN) {
            back(this::showOfficialPage).run();
        } else if (page == Page.FRIEND_DETAIL || page == Page.ADD) {
            back(this::returnToFriends).run();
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
        if ((page == Page.JOIN || page == Page.ADD) && inviteField != null && inviteField.isFocused()) {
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
            if (builtWithRoom != (MpRelay.engaged() || otherRoom())
                    || builtWithRelay != RelayAccess.available() || builtWithFriends != PlayerSocial.installed()
                    || builtForKugou != ListenTogetherService.ownedByKuGou()) showOverview();
            boolean busy = ListenTogetherService.getPhase() == ListenTogetherService.Phase.CONNECTING;
            boolean active = ListenTogetherService.isActive();
            connecting.setHidden(!busy);
            officialRoom.setHidden(!active);
            home.setHidden(busy || active);
            room.update(active);
        }
        if (!closing && (page == Page.FRIENDS || page == Page.ADD || page == Page.FRIEND_DETAIL)) updateFriends();
        super.onRender(mouseX, mouseY);
    }

    private void showOverview() {
        beginPage();
        page = Page.OVERVIEW;
        inviting = false;
        submit = null;
        friendList = null;
        pending = null;
        roster = null;
        roomError = "";
        inviteField = null;
        builtWithRoom = MpRelay.engaged() || otherRoom();
        builtWithRelay = RelayAccess.available();
        builtWithFriends = PlayerSocial.installed();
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
        if (builtWithFriends) {
            SheetButton friends = actionButton(header, PartyIcons.GROUP, "好友中心", this::openFriends);
            friends.setBeforeRenderCallback(() -> {
                boolean show = !ListenTogetherService.isEngaged();
                friends.setClickable(show);
                friends.setAlpha(show ? 1 : 0);
                friends.setBounds(dialog.getWidth() - 125, 10, 80, 26);
            });
        }
        SheetButton close = actionButton(header, PartyIcons.CLOSE, "", this::dispose);
        close.setTooltip("关闭");
        close.setBeforeRenderCallback(() -> close.setBounds(dialog.getWidth() - 41, 10, 26, 26));
        connecting = section(dialog);
        buildConnecting(connecting);
        officialRoom = section(dialog);
        var content = feed(body(officialRoom, () -> 48, () -> 68));
        room.build(strip(content, 312), officialRoom);
        home = section(dialog);
        buildHome(home);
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
        boolean relayAvailable = RelayAccess.available();
        boolean inSession = MpRelay.engaged() || otherRoom();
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
            homeButton(controls, 63, 0, 2, true, () -> "创建好友房间", () -> {
                if (MpRelay.engaged() || otherRoom()) { openCurrent(); return; }
                if (!RelayAccess.loggedIn()) { roomError = "请先登录 IRC 账号，再创建好友房间"; return; }
                openRelayRoom();
                NCMScreen.getInstance().mpPartyOverlay.createFriendRoom();
            }, PartyIcons.ADD);
            homeButton(controls, 63, 1, 2, false, () -> "输入邀请码", this::openRelayRoom, PartyIcons.KEY);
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

    private void openFriends() {
        socialLogin = PlayerSocial.login();
        if (socialLogin.isEmpty()) { roomError = "登录 IRC 后即可查看好友"; return; }
        friendPage = 0;
        roster = null;
        notice = "";
        showFriends();
        fetchFriends();
    }

    public void openInvitations() {
        if (!MpRelay.engaged() || MpRelay.instance().isPending()) return;
        inviting = true;
        socialLogin = PlayerSocial.login();
        friendPage = 0;
        notice = "";
        sentTo.clear();
        invitationCode = MpRelay.instance().roomCode();
        roster = null;
        showFriends();
        if (!socialLogin.isEmpty()) fetchFriends();
    }

    private boolean invitationActive() {
        MpRelay relay = MpRelay.instance();
        return relay != null && relay.isReady() && !invitationCode.isEmpty() && invitationCode.equals(relay.roomCode());
    }

    private void returnFromFriends() {
        if (inviting && MpPartyClient.inRoom()) openServerRoom();
        else back(this::showOverview).run();
    }

    private String socialLogin = "", notice = "";
    private int friendPage;
    private com.muoniumplayer.core.rendering.ui.container.ScrollPanel friendList;
    private long refreshAt;
    private JsonObject roster;
    private CompletableFuture<String> pending;
    private boolean polling;

    private void fetchFriends() {
        if (pending != null) return;
        polling = true;
        pending = PlayerSocial.call("list", Integer.toString(friendPage));
    }

    private void changeFriend(String action, String value) {
        if (!socialLogin.equals(PlayerSocial.login()) || pending != null && !polling) return;
        polling = false;
        notice = "处理中…";
        pending = PlayerSocial.call(action, value);
    }

    // Only consume futures on the UI thread. Never apply a prior login's reply.
    private void updateFriends() {
        if (inviting && !invitationActive()) {
            showOverview();
            roomError = "好友房间已关闭";
            return;
        }
        if (!socialLogin.equals(PlayerSocial.login())) {
            showOverview();
            roomError = "登录状态已变化，请重新打开好友中心";
            return;
        }
        long now = System.nanoTime();
        if (pending == null) {
            if (page == Page.FRIENDS && !socialLogin.isEmpty() && now - refreshAt >= 0) fetchFriends();
            return;
        }
        if (!pending.isDone()) return;
        var done = pending;
        pending = null;
        refreshAt = now + 12_000_000_000L;
        try {
            JsonObject result = JsonParser.parseString(done.join()).getAsJsonObject();
            if (!polling) {
                if (inviting) sentTo.add(invitingId);
                notice = inviting ? "邀请已发送" : page == Page.ADD ? "已发送好友申请" : "操作成功";
                if (!inviting) friendPage = 0;
            }
            if (inviting && !polling) return;
            if (!result.has("peers")) {
                if (inviting) return;
                returnToFriends();
                return;
            }
            if (polling && result.equals(roster)) {
                notice = "";
                return;
            }
            double offset = polling && roster != null && friendList != null ? friendList.actualScrollOffset : 0;
            roster = result;
            showFriends();
            friendList.actualScrollOffset = friendList.targetScrollOffset = offset;
        } catch (RuntimeException failure) {
            Throwable reason = failure.getCause() == null ? failure : failure.getCause();
            notice = reason.getMessage() == null ? "操作失败，请稍后再试" : reason.getMessage();
            if (polling) { roster = null; showFriends(); }
        }
    }

    private void returnToFriends() {
        showFriends();
        if (pending == null) fetchFriends();
    }

    private void flipFriends(int delta) {
        if (pending != null && !polling) return;
        pending = null;
        friendPage += delta;
        roster = null;
        notice = "";
        returnToFriends();
    }

    private void showFriends() {
        beginPage();
        page = Page.FRIENDS;
        inviteField = null;
        var dialog = sheet(394, () -> inviting ? inviteHeight() : 356, SPlayerStyle::bright);
        var list = feed(body(dialog, () -> 64, () -> 12));
        friendList = list;
        if (inviting) {
            buildInvitationList(dialog, list);
            return;
        }
        var actions = strip(list, 44);
        homeButton(actions, 2, 0, 2, true, () -> "添加好友", () -> {
            if (pending == null || polling) addFriend();
        }, PartyIcons.PERSON_ADD);
        homeButton(actions, 2, 1, 2, false, () -> "刷新列表", () -> { notice = ""; fetchFriends(); }, PartyIcons.SYNC);
        if (roster == null) {
            subHeader(dialog, back(this::showOverview), () -> "好友中心",
                    () -> notice.isEmpty() ? "正在加载好友…" : notice, ListenTogetherOverlay::accent);
            if (friendPage > 0) homeButton(strip(list, 44), 2, 0, 1, false, () -> "上一页", () -> flipFriends(-1), PartyIcons.CHEVRON_LEFT);
            return;
        }
        boolean only = roster.get("friendsOnly").getAsBoolean();
        boolean supported = roster.has("listeningSupported") && roster.get("listeningSupported").getAsBoolean();
        var groups = new java.util.TreeMap<Integer,java.util.List<JsonObject>>();
        for (var element : roster.getAsJsonArray("peers")) {
            var peer = element.getAsJsonObject();
            int group = switch (peer.get("relation").getAsString()) {
                case "received" -> 0;
                case "sent" -> 3;
                default -> peer.get("online").getAsBoolean() ? 1 : 2;
            };
            groups.computeIfAbsent(group, ignored -> new java.util.ArrayList<>()).add(peer);
        }
        String[] headings = {"收到的申请", "在线好友", "离线好友", "已发送的申请"};
        int online = groups.containsKey(1) ? groups.get(1).size() : 0;
        int received = groups.containsKey(0) ? groups.get(0).size() : 0;
        String summary = "第 " + (friendPage + 1) + " 页    ·    本页 " + online + " 人在线    ·    " + received + " 条待处理";
        subHeader(dialog, back(this::showOverview), () -> "好友中心",
                () -> notice.isEmpty() ? summary : notice, ListenTogetherOverlay::accent);
        if (groups.isEmpty()) sectionLabel(strip(list, 36), "还没有好友，输入用户名或账号 ID 发送申请", () -> 6, ListenTogetherOverlay::accent);
        for (var entry : groups.entrySet()) {
            int group = entry.getKey();
            sectionLabel(strip(list, 26), headings[group] + "  " + entry.getValue().size(), () -> 5, ListenTogetherOverlay::accent);
            for (var peer : entry.getValue()) {
                String name = peer.get("name").getAsString();
                String detail = peer.has("track") ? "正在听  " + peer.get("track").getAsString()
                        : switch (group) {
                            case 0 -> "想添加你为好友 · 查看申请";
                            case 1 -> "在线";
                            case 2 -> "离线";
                            default -> "等待对方通过";
                        };
                route(strip(list, 56), 1, peer.has("track") ? PartyIcons.NOTE : group == 0 ? PartyIcons.PERSON_ADD : PartyIcons.PERSON,
                        name, () -> detail, () -> {
                    if (pending == null || polling) friendDetail(peer, group, detail);
                });
            }
        }
        boolean more = roster.get("more").getAsBoolean();
        if (more || friendPage > 0) {
            var nav = strip(list, 44);
            int count = more && friendPage > 0 ? 2 : 1;
            if (friendPage > 0) homeButton(nav, 2, 0, count, false, () -> "上一页", () -> flipFriends(-1), PartyIcons.CHEVRON_LEFT);
            if (more) homeButton(nav, 2, count - 1, count, false, () -> "下一页", () -> flipFriends(1), PartyIcons.CHEVRON_RIGHT);
        }
        sectionLabel(strip(list, 26), "隐私设置", () -> 5, ListenTogetherOverlay::accent);
        if (supported) route(strip(list, 56), 2, PartyIcons.NOTE, "分享正在听",
                () -> !PlayerSocial.warning.isEmpty() ? PlayerSocial.warning : PlayerSocial.sharing()
                        ? "已开启 · 本次登录仅好友可见，排除本地与系统播放器" : "已关闭 · 点击仅在本次登录向好友分享歌名和艺人",
                PlayerSocial::toggle);
        route(strip(list, 56), 2, PartyIcons.LOCK, "私信与房间邀请",
                () -> only ? "仅好友可发送 · 点击允许所有人" : "所有人可发送 · 点击改为仅好友",
                () -> changeFriend("privacy", Boolean.toString(!only)));
    }

    private double inviteHeight() {
        if (roster == null || !roster.has("peers")) return 202;
        int rows = 0;
        for (var item : roster.getAsJsonArray("peers")) if (invitable(item.getAsJsonObject())) rows++;
        boolean paging = friendPage > 0 || roster.has("more") && roster.get("more").getAsBoolean();
        return Math.min(356, 150 + Math.max(1, rows) * 44 + (paging ? 42 : 0));
    }

    private boolean invitable(JsonObject peer) {
        String relation = peer.get("relation").getAsString();
        return !relation.equals("sent") && !relation.equals("received") && peer.get("online").getAsBoolean();
    }

    private void buildInvitationList(Panel dialog, com.muoniumplayer.core.rendering.ui.container.ScrollPanel list) {
        subHeader(dialog, this::returnFromFriends, () -> "邀请好友",
                () -> notice.isEmpty() ? "复制邀请码，或直接邀请在线好友" : notice, ListenTogetherOverlay::accent);
        var codeRow = strip(list, 59);
        line(codeRow, () -> "邀请码   " + MpRelay.instance().roomCode(), 22, 22, 130, true);
        homeButtonAtRight(codeRow, () -> System.nanoTime() < copiedUntil ? "已复制" : "复制邀请码",
                SPlayerIcons.COPY, () -> {
                    if (!invitationActive()) return;
                    String code = invitationCode;
                    if (code.isEmpty()) return;
                    KeyboardUtils.setClipboardString(code);
                    copiedUntil = System.nanoTime() + 1_400_000_000L;
                });
        divider(codeRow, () -> 50);
        int online = 0;
        if (roster != null) for (var item : roster.getAsJsonArray("peers")) {
            JsonObject peer = item.getAsJsonObject();
            if (!invitable(peer)) continue;
            online++;
            String id = peer.get("id").getAsString();
            String name = peer.get("name").getAsString();
            var row = strip(list, 44);
            icon(row, PartyIcons.PERSON, 16, () -> 31, () -> 22, ListenTogetherOverlay::accent);
            line(row, () -> name, 50, 22, 124, true);
            homeButtonAtRight(row, () -> sentTo.contains(id) ? "已邀请" : "邀请", PartyIcons.PERSON_ADD, () -> {
                if (!invitationActive() || pending != null && !polling) return;
                if (sentTo.contains(id)) return;
                invitingId = id;
                changeFriend("invite", MpRelay.instance().roomCode() + ":" + id);
            });
        }
        if (online == 0) centered(strip(list, 48), () -> pending != null ? "正在查找在线好友…" :
                "本页暂无在线好友，可以把邀请码发给朋友", 22, false);
        boolean more = roster != null && roster.get("more").getAsBoolean();
        if (friendPage > 0 || more) {
            var nav = strip(list, 42);
            if (friendPage > 0) homeButton(nav, 3, 0, 2, false, () -> "上一页", () -> flipFriends(-1), PartyIcons.CHEVRON_LEFT);
            if (more) homeButton(nav, 3, 1, 2, false, () -> "下一页", () -> flipFriends(1), PartyIcons.CHEVRON_RIGHT);
        }
    }

    private void homeButtonAtRight(Panel row, Supplier<String> title, String glyph, Runnable action) {
        var button = new SheetButton(row, title, FontManager.pf16bold, 14, action);
        button.useTonalStyle(() -> glyph, 14);
        button.tone(SheetButton.Tone.ACCENT);
        button.setBeforeRenderCallback(() -> button.setBounds(row.getWidth() - 116, 8, 96, 28));
    }

    private void friendDetail(JsonObject peer, int group, String detail) {
        pending = null;
        notice = "";
        beginPage();
        page = Page.FRIEND_DETAIL;
        String id = peer.get("id").getAsString();
        var dialog = sheet(394, () -> group == 1 ? 214 : 170, SPlayerStyle::bright);
        subHeader(dialog, back(this::returnToFriends), () -> peer.get("name").getAsString(),
                () -> notice.isEmpty() ? detail : notice, ListenTogetherOverlay::accent);
        var list = feed(body(dialog, () -> 64, () -> 10));
        line(strip(list, 34), () -> "ID   " + id, 20, 15, 20, false);
        if (group == 0) {
            var actions = strip(list, 44);
            homeButton(actions, 2, 0, 2, true, () -> "通过申请", () -> changeFriend("accept", id), PartyIcons.CHECK);
            homeButton(actions, 2, 1, 2, false, () -> "拒绝申请", () -> changeFriend("decline", id), PartyIcons.CLOSE);
        } else if (group == 3) {
            homeButton(strip(list, 44), 2, 0, 1, false, () -> "撤回申请", () -> changeFriend("cancel", id), PartyIcons.CANCEL);
        } else {
            if (group == 1) homeButton(strip(list, 44), 2, 0, 1, true, () -> "邀请一起听", () -> {
                if (!MpRelay.engaged() || MpRelay.instance().isPending()) { notice = "请先创建或加入好友房间"; return; }
                changeFriend("invite", MpRelay.instance().roomCode() + ":" + id);
            }, PartyIcons.HEADPHONES);
            boolean[] confirm = {false};
            homeButton(strip(list, 44), 2, 0, 1, false, () -> confirm[0] ? "确认删除好友" : "删除好友", () -> {
                if (confirm[0]) changeFriend("remove", id);
                else { confirm[0] = true; notice = "再次点击将解除双方好友关系"; }
            }, PartyIcons.SWEEP);
        }
    }

    private void addFriend() {
        pending = null;
        notice = "";
        beginPage();
        page = Page.ADD;
        var dialog = form(394, 188);
        subHeader(dialog, back(this::returnToFriends), () -> "添加好友",
                () -> notice.isEmpty() ? "对方通过申请后，你们可以互相查看在线状态" : notice, ListenTogetherOverlay::accent);
        var field = entry(dialog, "输入 IRC 用户名或账号 ID", 64);
        submit = () -> {
            String name = field.getText().strip();
            if (name.isEmpty()) notice = "请输入用户名或账号 ID";
            else changeFriend("request", name);
        };
        homeButton(dialog, 128, 0, 1, true, () -> "发送好友申请", submit, PartyIcons.MAIL);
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
        subHeader(dialog, back(this::showOverview), () -> titleText, () -> subtitleText, ListenTogetherOverlay::accent);
    }
}
