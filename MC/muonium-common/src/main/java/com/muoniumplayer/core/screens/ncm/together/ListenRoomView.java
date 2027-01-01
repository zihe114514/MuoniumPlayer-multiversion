package com.muoniumplayer.core.screens.ncm.together;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.ListenTogetherService;
import com.muoniumplayer.core.ncm.music.ListenTogetherSettings;
import com.muoniumplayer.core.ncm.music.QRCodeGenerator;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.texture.DynamicTexture;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.motion.ExponentialFollow;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.NcmSheet;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.party.ui.PartyIcons;
import com.muoniumplayer.core.screens.ncm.controls.SheetButton;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Supplier;

/** 官方房间内的成员、邀请和房间操作。一个弹层实例持有一份房间展示状态。 */
final class ListenRoomView {
    /** 成员行数上限。房间人数超过这个数时，标题里的总人数仍然是真实值。 */
    private static final int MEMBER_ROWS = 4;

    private static final Location QR_TEXTURE = Location.of("muonium/textures/listen/together_qr.png");

    private static final int WARN_COLOR = 0xD5A44A;

    /** 「已复制」提示的存在时长。 */
    private static final long COPIED_HINT_MILLIS = 1400L;
    private String bakedQrContent = "";
    private volatile boolean bakingQr;
    private final ExponentialFollow qrReveal = new ExponentialFollow(0);

    private long copiedAtMillis;
    private String leavingRoom;
    private ListenTogetherService.Role leavingRole;
    private boolean leavingKugou;

    boolean cancelLeave() {
        if (leavingRoom == null) return false;
        leavingRoom = null;
        return true;
    }

    private boolean confirmingLeave() {
        return leavingRoom != null && leavingRoom.equals(ListenTogetherService.getRoomId())
                && leavingRole == ListenTogetherService.getRole()
                && leavingKugou == ListenTogetherService.ownedByKuGou();
    }
    private Supplier<String> copiedRow;
    private final ExponentialFollow[] memberReveal = new ExponentialFollow[MEMBER_ROWS];

    ListenRoomView() {
        for (int i = 0; i < MEMBER_ROWS; i++) memberReveal[i] = new ExponentialFollow(0);
    }

    void update(boolean active) {
        if (active) {
            if (!confirmingLeave()) cancelLeave();
            ensureQrTexture();
        } else {
            for (ExponentialFollow slot : memberReveal) slot.jump(0);
            qrReveal.jump(0);
            copiedRow = null;
            cancelLeave();
        }
    }

    // ──────────────────────────── 房间进行中 ────────────────────────────

    /** 右侧二维码底板的边长；左侧文本列的可用宽度按它反推。 */
    private static final double QR_PLATE = 96.0;

    void build(Panel host, Panel footer) {
        buildRoomHeader(host);
        buildInvitation(host);
        buildMembers(host);
        addFooterButtons(footer);
    }

    private void buildRoomHeader(Panel host) {
        RoundedRectWidget card = new RoundedRectWidget();
        host.addChild(card);
        card.setGlassRim(GlassLook.Surface.PLAYER);
        card.setClickable(false);
        card.setRadius(10);
        card.setBeforeRenderCallback(() -> {
            card.setBounds(Math.max(1, host.getWidth() - 32), 58);
            card.setPosition(16, 2);
            card.setColor(NcmSheet.mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                    NCMScreen.getColor(NCMScreen.ColorType.ACCENT), .095));
            card.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        });

        PulseDot dot = new PulseDot();
        host.addChild(dot);
        dot.setClickable(false);
        dot.setBeforeRenderCallback(() -> {
            dot.setBounds(16, 16);
            dot.setPosition(32, 23);
        });

        LabelWidget roomTitle = new LabelWidget(
                () -> "房间 " + shortRoom(ListenTogetherService.getRoomId()), FontManager.pf18bold);
        host.addChild(roomTitle);
        roomTitle.setClickable(false);
        roomTitle.setBeforeRenderCallback(() -> {
            roomTitle.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            roomTitle.setMaxWidth(Math.max(1, host.getWidth() - 72));
            roomTitle.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            roomTitle.setPosition(56, 12);
        });

        LabelWidget role = new LabelWidget(this::roleDescription, FontManager.pf14);
        host.addChild(role);
        role.setClickable(false);
        role.setBeforeRenderCallback(() -> {
            role.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            role.setMaxWidth(Math.max(1, host.getWidth() - 72));
            role.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            role.setPosition(56, 34);
        });
    }

    private void buildInvitation(Panel host) {
        // 二维码：底板先 add、二维码后 add，靠声明顺序保证底板画在下面。
        RoundedRectWidget plate = new RoundedRectWidget();
        host.addChild(plate);
        plate.setClickable(false);
        plate.setRadius(10);
        plate.setBeforeRenderCallback(() -> {
            plate.setBounds(QR_PLATE, QR_PLATE);
            plate.setPosition(host.getWidth() - 16 - QR_PLATE, 70);
            plate.setColor(0xFFFFFF);
            plate.setAlpha((float) (.10 + .90 * qrReveal.value()));
        });

        RoundedImageWidget qr = new RoundedImageWidget(() -> QR_TEXTURE, 0, 0, QR_PLATE - 8, QR_PLATE - 8);
        host.addChild(qr);
        qr.setClickable(false);
        qr.setRadius(6);
        qr.setLinearFilter(true);
        qr.setBeforeRenderCallback(() -> {
            // 淡入时同步做 .94 → 1.0 的轻微放大，二维码是从底板里"长"出来的。
            double scale = .94 + .06 * qrReveal.value();
            double size = (QR_PLATE - 8) * scale;
            qr.setBounds(size, size);
            qr.setPosition(host.getWidth() - 16 - QR_PLATE + (QR_PLATE - size) * .5, 70 + (QR_PLATE - size) * .5);
            qr.setAlpha((float) qrReveal.value());
        });

        // 左侧文本列必须在二维码底板之前收住，否则长链接会压到二维码底下。
        double textRight = 16 + QR_PLATE + 12;
        // 酷狗的分享链接就是邀请码，仅提供一次复制操作。
        boolean kugou = ListenTogetherService.ownedByKuGou();
        if (!kugou) addCopyRow(host, 70, textRight, "分享链接", ListenTogetherService::getShareLink, "复制链接");
        addCopyRow(host, kugou ? 94 : 114, textRight, "邀请码", ListenTogetherService::getInviteCode, "复制邀请码");
    }

    private void buildMembers(Panel host) {
        LabelWidget membersLabel = new LabelWidget(() -> {
            int count = ListenTogetherService.getMembers().size();
            return count > MEMBER_ROWS ? "房间成员 · " + count + "（仅显示前 " + MEMBER_ROWS + " 位）"
                    : "房间成员 · " + count;
        }, FontManager.pf16bold);
        host.addChild(membersLabel);
        membersLabel.setClickable(false);
        membersLabel.setBeforeRenderCallback(() -> {
            membersLabel.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            // 右界 = 「自动跳过 VIP」开关（126 定宽贴右缘 16）的左缘再让 12：
            // 长文案「房间成员 · 8（仅显示前 5 位）」窄弹窗下不再压进开关。
            membersLabel.setMaxWidth(Math.max(1, host.getWidth() - 16 - 126 - 12 - 16));
            membersLabel.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            membersLabel.setPosition(16, 170);
        });

        if (!ListenTogetherService.ownedByKuGou()) addSkipToggle(host);

        for (int row = 0; row < MEMBER_ROWS; row++) addMemberRow(host, row);

        // 房里有非会员时才出现的一行说明。VIP 专享曲对他们只有 30 秒试听，
        // 这里把"为什么歌会自己跳掉"提前讲清楚，而不是等它跳了才在灵动岛解释。
        LabelWidget vipHint = new LabelWidget(this::vipHintText, FontManager.pf14);
        host.addChild(vipHint);
        vipHint.setClickable(false);
        vipHint.setBeforeRenderCallback(() -> {
            vipHint.setColor(WARN_COLOR);
            vipHint.setMaxWidth(Math.max(1, host.getWidth() - 32));
            vipHint.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            vipHint.setPosition(16, 286);
            vipHint.setAlpha(ListenTogetherService.hasNonVipMember() ? 1f : 0f);
        });

        LabelWidget empty = new LabelWidget("还没有人加入，把链接或邀请码发给好友吧。", FontManager.pf14);
        host.addChild(empty);
        empty.setClickable(false);
        empty.setBeforeRenderCallback(() -> {
            empty.setMaxWidth(Math.max(1, host.getWidth() - 32));
            empty.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            empty.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            empty.setPosition(16, 194);
            empty.setAlpha(ListenTogetherService.getMembers().isEmpty() ? 1f : 0f);
        });
    }

    /**
     * 自动跳过开关，右对齐挂在「房间成员」那一行上。
     *
     * <p>刻意不占独立一行：房间页纵向已经排满，而这个开关平时不需要看，只在"歌怎么自己跳了"
     * 的时候要能立刻找到。</p>
     */
    private void addSkipToggle(final Panel host) {
        SheetButton toggle = new SheetButton(host,
                () -> ListenTogetherSettings.isSkipVipWhenRoomHasNonVip()
                        ? "自动跳过 VIP 专享 · 开" : "自动跳过 VIP 专享 · 关",
                FontManager.pf10bold, 10, () -> ListenTogetherSettings.setSkipVipWhenRoomHasNonVip(
                        !ListenTogetherSettings.isSkipVipWhenRoomHasNonVip()));
        toggle.useTonalStyle(null, 0);
        toggle.setBeforeRenderCallback(() -> {
            toggle.tone(ListenTogetherSettings.isSkipVipWhenRoomHasNonVip()
                    ? SheetButton.Tone.PRIMARY : SheetButton.Tone.NORMAL);
            toggle.setBounds(126, 20);
            toggle.setPosition(host.getWidth() - 16 - 126, 166);
        });
    }

    private String vipHintText() {
        List<String> names = ListenTogetherService.getNonVipMemberNames();
        if (names.isEmpty()) return "";
        String who = names.size() == 1 ? names.get(0) : names.get(0) + " 等 " + names.size() + " 人";
        return ListenTogetherSettings.isSkipVipWhenRoomHasNonVip()
                ? who + " 不是会员：VIP 专享曲只有 30 秒试听，将自动跳过以保持同步"
                : who + " 不是会员：VIP 专享曲他们只能听 30 秒，房间会在那时脱队";
    }

    private String shortRoom(String roomId) {
        if (roomId == null || roomId.isEmpty()) return "—";
        return roomId.length() <= 18 ? roomId : roomId.substring(0, 18) + "…";
    }

    private String roleDescription() {
        ListenTogetherService.Role role = ListenTogetherService.getRole();
        if (role == ListenTogetherService.Role.HOST) return "主机 · 你的播放进度正在同步给房间成员";
        if (role == ListenTogetherService.Role.GUEST) return "参与者 · 需要手动「同步一次」对齐主机";
        return "房间已就绪";
    }

    private void addCopyRow(final Panel host, final double y, final double reservedRight,
                            final String labelText, final Supplier<String> valueSupplier,
                            final String buttonText) {
        LabelWidget caption = new LabelWidget(labelText, FontManager.pf10bold);
        host.addChild(caption);
        caption.setClickable(false);
        caption.setBeforeRenderCallback(() -> {
            caption.setColor(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT));
            caption.setPosition(16, y);
        });

        LabelWidget value = new LabelWidget(valueSupplier, FontManager.pf14);
        host.addChild(value);
        value.setClickable(false);
        value.setBeforeRenderCallback(() -> {
            value.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            value.setMaxWidth(Math.max(1, host.getWidth() - 16 - reservedRight - 92));
            value.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            value.setPosition(16, y + 14);
        });

        SheetButton copy = new SheetButton(host, () -> isCopiedHintVisible(valueSupplier) ? "已复制" : buttonText,
                FontManager.pf16bold, 13, () -> {
                    String text = valueSupplier.get();
                    if (text == null || text.isEmpty()) return;
                    KeyboardUtils.setClipboardString(text);
                    copiedRow = valueSupplier;
                    copiedAtMillis = System.currentTimeMillis();
                });
        copy.useTonalStyle(() -> isCopiedHintVisible(valueSupplier) ? PartyIcons.CHECK : SPlayerIcons.COPY, 13);
        copy.setBeforeRenderCallback(() -> {
            copy.setBounds(84, 26);
            copy.setPosition(host.getWidth() - reservedRight - 84, y + 4);
            copy.tone(isCopiedHintVisible(valueSupplier) ? SheetButton.Tone.CONFIRMED : SheetButton.Tone.NORMAL);
        });
    }

    private boolean isCopiedHintVisible(Supplier<String> row) {
        return row == copiedRow
                && System.currentTimeMillis() - copiedAtMillis < COPIED_HINT_MILLIS;
    }

    private void addMemberRow(final Panel host, final int row) {
        final double y = 190 + row * 24;
        final ExponentialFollow reveal = memberReveal[row];

        final Monogram avatar = new Monogram();
        host.addChild(avatar);
        avatar.setClickable(false);
        avatar.setBeforeRenderCallback(() -> {
            List<ListenTogetherService.Member> members = ListenTogetherService.getMembers();
            boolean present = row < members.size();
            // 错峰淡入：上一行露出 35% 之后本行才开始，自上而下形成瀑布感。
            boolean gate = row == 0 || memberReveal[row - 1].value() > .35;
            reveal.update(present && gate ? 1 : 0, 150 / SheetClock.speed(), SPlayerStyle.frameNanos());
            if (!present) {
                avatar.setAlpha(0f);
                return;
            }
            ListenTogetherService.Member member = members.get(row);
            avatar.setIdentity(member.userId, member.nickname);
            avatar.setBounds(18, 18);
            avatar.setPosition(16, y + (1.0 - reveal.value()) * 6.0);
            avatar.setAlpha((float) reveal.value());
        });

        final LabelWidget name = new LabelWidget("", FontManager.pf14);
        host.addChild(name);
        name.setClickable(false);
        name.setBeforeRenderCallback(() -> {
            List<ListenTogetherService.Member> members = ListenTogetherService.getMembers();
            if (row >= members.size()) {
                name.setAlpha(0f);
                return;
            }
            ListenTogetherService.Member member = members.get(row);
            String nickname = member.nickname == null || member.nickname.trim().isEmpty()
                    ? "用户 " + member.userId : member.nickname;
            name.setLabel(nickname);
            name.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            // 给右侧的「无 VIP」标记留位置，否则长昵称会压到标记底下。
            name.setMaxWidth(Math.max(1, host.getWidth() - 60 - 52));
            name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            name.setPosition(40, y + 5 + (1.0 - reveal.value()) * 6.0);
            name.setAlpha((float) reveal.value());
        });

        // 「无 VIP」标记右对齐：和列表里其它行的右侧控件共用一条竖线，长短昵称都不会让它左右跳。
        final RoundedRectWidget chip = new RoundedRectWidget();
        host.addChild(chip);
        chip.setClickable(false);
        chip.setRadius(5);
        chip.setBeforeRenderCallback(() -> {
            List<ListenTogetherService.Member> members = ListenTogetherService.getMembers();
            boolean flag = row < members.size()
                    && ListenTogetherService.isMemberNonVip(members.get(row).userId);
            if (!flag) {
                chip.setAlpha(0f);
                return;
            }
            chip.setBounds(44, 16);
            chip.setPosition(host.getWidth() - 16 - 44, y + 2 + (1.0 - reveal.value()) * 6.0);
            chip.setColor(NcmSheet.mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND), WARN_COLOR, .3));
            chip.setAlpha((float) reveal.value());
        });

        final LabelWidget chipText = new LabelWidget("无 VIP", FontManager.pf10bold);
        chip.addChild(chipText);
        chipText.setClickable(false);
        chipText.setBeforeRenderCallback(() -> {
            chipText.setColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
            chipText.setPosition(chip.getWidth() * .5 - chipText.getWidth() * .5,
                    Math.max(1.0, (chip.getHeight() - chipText.getHeight()) * .5));
        });
    }

    private void addFooterButtons(final Panel host) {
        SheetButton sync = new SheetButton(host, () -> confirmingLeave() ? "取消" : "同步一次",
                FontManager.pf16bold, 16,
                () -> confirmingLeave() || ListenTogetherService.getRole() == ListenTogetherService.Role.GUEST,
                () -> { if (!cancelLeave()) ListenTogetherService.syncOnce(); });
        sync.useTonalStyle(() -> confirmingLeave() ? PartyIcons.CLOSE : PartyIcons.SYNC, 16);
        sync.setBeforeRenderCallback(() -> {
            boolean visible = confirmingLeave() || ListenTogetherService.getRole() == ListenTogetherService.Role.GUEST;
            sync.tone(confirmingLeave() ? SheetButton.Tone.NORMAL : SheetButton.Tone.PRIMARY);
            sync.place(host.getHeight() - 62, 0, 2, 32);
            sync.setAlpha(visible ? 1f : 0f);
            sync.setClickable(visible);
        });

        SheetButton leave = new SheetButton(host, () -> {
            boolean owner = ListenTogetherService.getRole() == ListenTogetherService.Role.HOST;
            return confirmingLeave() ? (owner ? "确认结束房间" : "确认退出房间") : (owner ? "结束房间" : "退出房间");
        }, FontManager.pf16bold, 16, ListenTogetherService::isActive, () -> {
            if (confirmingLeave()) {
                cancelLeave();
                ListenTogetherService.leave();
            } else {
                leavingRoom = ListenTogetherService.getRoomId();
                leavingRole = ListenTogetherService.getRole();
                leavingKugou = ListenTogetherService.ownedByKuGou();
            }
        });
        leave.useTonalStyle(() -> PartyIcons.LOGOUT, 16);
        leave.tone(SheetButton.Tone.DESTRUCTIVE);
        leave.setBeforeRenderCallback(() -> {
            boolean pair = confirmingLeave() || ListenTogetherService.getRole() == ListenTogetherService.Role.GUEST;
            leave.place(host.getHeight() - 62, pair ? 1 : 0, pair ? 2 : 1, 32);
        });
    }

    /**
     * 分享链接变了才重新烘一张二维码。
     *
     * <p>由对话框的每帧回调调用，因此不需要单独的轮询线程；生成放后台，纹理提交回主线程。
     * 失败静默 —— 二维码只是便利入口，链接与邀请码照样能复制。</p>
     */
    private void ensureQrTexture() {
        if (!ListenTogetherService.isActive()) return;
        final String link = ListenTogetherService.getShareLink();
        if (link == null || link.isEmpty()) {
            qrReveal.jump(0);
            return;
        }
        if (link.equals(bakedQrContent)) {
            qrReveal.update(1, 180 / SheetClock.speed(), SPlayerStyle.frameNanos());
            return;
        }
        if (bakingQr) return;
        bakingQr = true;
        qrReveal.jump(0);
        MultiThreadingUtil.runAsync(() -> {
            try {
                final BufferedImage image = QRCodeGenerator.generateQRCode(link, 128, 128);
                if (image == null) throw new IllegalStateException("二维码图片为空");
                MultiThreadingUtil.runOnMainThread(() -> {
                    try {
                    if (!ListenTogetherService.isActive() || !link.equals(ListenTogetherService.getShareLink())) return;
                    TextureManager manager = TextureManager.getInstance();
                        if (manager.getTexture(QR_TEXTURE) != null) manager.deleteTexture(QR_TEXTURE);
                        manager.loadTexture(QR_TEXTURE, new DynamicTexture(image));
                        bakedQrContent = link;
                    } finally {
                        bakingQr = false;
                    }
                });
            } catch (Throwable throwable) {
                bakingQr = false;
            }
        });
    }

    // ──────────────────────────── 自绘控件 ────────────────────────────

    /** 房间在线指示：内圈常亮，外圈按正弦向外扩散并淡出。 */
    private static final class PulseDot extends AbstractWidget<PulseDot> {

        private double phase;

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            if (alpha <= .015f) return;
            // 与帧率无关：掉帧时走大步而不是变慢。
            phase = (phase + SPlayerStyle.frameMillis() / 1400.0) % 1.0;

            double centerX = this.getX() + this.getWidth() * .5;
            double centerY = this.getY() + this.getHeight() * .5;
            int accent = NCMScreen.getColor(NCMScreen.ColorType.ACCENT);

            double wave = Math.sin(phase * Math.PI * 2.0) * .5 + .5;
            double ring = 3.2 + wave * 4.6;
            this.roundedRect(centerX - ring, centerY - ring, ring * 2.0, ring * 2.0, ring,
                    reAlpha(accent, (float) ((1.0 - wave) * .42) * alpha));
            this.roundedRect(centerX - 3.0, centerY - 3.0, 6.0, 6.0, 3.0, reAlpha(accent, alpha));
        }
    }

    /**
     * 成员头像用字标圆点，<b>刻意不下载真头像</b>：每人一张贴图等于一次网络请求加一次 GL 上传，
     * 而这里只有 18px。底色按 userId 取模选，同一个人每次进房间颜色一致。
     */
    private static final class Monogram extends AbstractWidget<Monogram> {


        private long userId;
        private String nickname = "";

        void setIdentity(long userId, String nickname) {
            this.userId = userId;
            this.nickname = nickname == null ? "" : nickname;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            if (alpha <= .015f) return;
            double size = Math.max(1.0, Math.min(this.getWidth(), this.getHeight()));
            double radius = size * .5;
            int color = NcmSheet.mix(NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                    NCMScreen.getColor(NCMScreen.ColorType.ACCENT), .12 + .05 * Math.floorMod(userId, 4));
            this.roundedRect(this.getX(), this.getY(), size, size, radius, reAlpha(color, alpha));

            String initial = NcmSheet.initial(nickname);
            double textWidth = FontManager.pf10bold.getStringWidthD(initial);
            FontManager.pf10bold.drawString(initial,
                    this.getX() + radius - textWidth * .5,
                    this.getY() + radius - FontManager.pf10bold.getHeight() * .5 + 1.0,
                    reAlpha(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT), alpha));
        }
    }
}
