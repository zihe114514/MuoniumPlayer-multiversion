package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.kugou.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.texture.AccountAvatar;
import com.muoniumplayer.core.rendering.texture.ITextureObject;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.NcmSheet;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetHeroRelay;

/** 顶栏每帧只取一次身份，同一份数据用于测量、绘制和点击。 */
final class SidebarAccountPill extends Panel {
    private MusicPlatform platform;
    private boolean online, expired;
    private String name = "", badge, letter;
    private double nameWidth, badgeWidth;
    private final WidgetFeedback.Pulse feedback = new WidgetFeedback.Pulse();
    private final IconGesture identity = new IconGesture();
    private float reveal;
    private final RoundedImageWidget avatar;
    private ITextureObject avatarTexture;

    private final PlayerEntrance entrance;

    SidebarAccountPill(PlayerEntrance entrance) {
        this.entrance = entrance;
        setShouldOverrideMouseCursor(true);
        setTooltip(() -> platform == MusicPlatform.GD ? "GD 音乐台 · " + name + " · 账号管理"
                : platform.getDisplayName() + " · " + name + " · 右键管理账号");
        avatar = new RoundedImageWidget(() -> online && avatarTexture != null
                ? MusicServices.getAccountAvatarLocation(platform) : null, 0, 0, 0, 0);
        avatar.fadeIn();
        avatar.setClickable(false);
        avatar.setLinearFilter(true);
        avatar.setBeforeRenderCallback(() -> {
            double size = Math.max(0, getHeight() - SPlayerStyle.px(8));
            avatar.setBounds(SPlayerStyle.px(4), SPlayerStyle.px(4), size, size);
            avatar.setRadius(size * .5);
            avatar.setAlpha(.6f + .4f * reveal);
        });
        addChild(avatar);
        setOnClickCallback((x, y, button) -> {
            if (button != 0 && button != 1) return false;
            feedback.click();
            identity.fire();
            NCMScreen screen = NCMScreen.getInstance();
            screen.openAccountManager(SheetHeroRelay.from(getX(), getY(), getWidth(), getHeight(),
                    getHeight() * .5, platform::getBrandColor));
            if (button == 0 && !online && platform != MusicPlatform.GD) {
                screen.accountManagerOverlay.openPlatform(platform);
            }
            return true;
        });
    }

    boolean refresh() {
        HeaderAccount account = HeaderAccount.current();
        MusicPlatform current = account.platform();
        boolean loggedIn = account.online();
        boolean stale = account.expired();
        String next = account.name();
        boolean changed = platform != current || online != loggedIn || expired != stale || !next.equals(name);
        if (changed) {
            platform = current;
            online = loggedIn;
            expired = stale;
            name = next;
            letter = online ? NcmSheet.initial(name) : "";
            reveal = 0;
        }
        ITextureObject texture = online ? AccountAvatar.textureOrNull() : null;
        String badge = membershipBadgeText();
        if (!online) badge = null;
        changed |= avatarTexture != texture || !java.util.Objects.equals(this.badge, badge);
        avatarTexture = texture;
        this.badge = badge;
        nameWidth = Math.min(SPlayerStyle.px(112), SPlayerStyle.textSm(false).getStringWidthD(name));
        badgeWidth = this.badge == null ? 0 : FontManager.pf12bold.getStringWidthD(this.badge) + SPlayerStyle.px(12);
        return !changed && reveal == 1;
    }

    boolean hoverActive() {
        return identity.moving() || feedback.hover() > 0 || feedback.press() > 0;
    }

    double preferredWidthFor(double height) {
        return height + SPlayerStyle.px(18) + nameWidth + (badge == null ? 0 : badgeWidth + SPlayerStyle.px(8));
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        feedback.update(testHovered(mouseX, mouseY));
        if (identity.moving()) identity.advance(SPlayerStyle.frameNanos(), SheetClock.speed());
        reveal = SPlayerStyle.approach(reveal, 1);
        float alpha = getAlpha() * (.6f + .4f * reveal);
        double h = getHeight(), x = getX(), cy = getY() + h * .5;
        double size = Math.max(0, h - SPlayerStyle.px(8));
        int ink = SPlayerStyle.onSurface();
        int brand = platform.getBrandColor();
        HeaderPill.draw(x, getY(), getWidth(), h, brand, alpha, feedback);
        SPlayerStyle.circle(x + h * .5, cy, size * .5, SPlayerStyle.a(brand, .16, alpha));
        if (identity.moving()) {
            double r = size * (.50 + .15 * identity.middle());
            SPlayerStyle.stroke(x + h * .5 - r, cy - r, 2 * r, 2 * r, r, SPlayerStyle.px(1.5),
                    SPlayerStyle.a(brand, identity.lead() * .65, alpha));
        }
        if (online) {
            SPlayerStyle.textCentered(SPlayerStyle.textSm(true), letter, x, cy, h, SPlayerStyle.a(ink, 1, alpha));
        } else {
            identity.paint(platform == MusicPlatform.GD ? SPlayerIcons.RADIO : SPlayerIcons.USER_ROUND,
                    x + h * .5, cy, Math.min(size, SPlayerStyle.px(17)), SPlayerStyle.a(ink, .88, alpha), false);
        }
        if (getWidth() <= h) return;
        double cursor = x + h + SPlayerStyle.px(5);
        entrance.line(SPlayerStyle.textSm(false), name, cursor, cy, nameWidth + .5, ink, alpha, .38, .89);
        if (badge != null) {
            cursor += nameWidth + SPlayerStyle.px(8);
            float label = entrance.phase(.54, 1);
            alpha *= label;
            cy += PlayerEntrance.lift(label) * .6;
            double bh = SPlayerStyle.px(16);
            SPlayerStyle.fill(cursor, cy - bh * .5, badgeWidth, bh, bh * .5, SPlayerStyle.a(NcmSheet.VIP_COLOR, .18, alpha));
            SPlayerStyle.textCentered(FontManager.pf12bold, badge, cursor, cy, badgeWidth,
                    SPlayerStyle.a(NcmSheet.VIP_COLOR, 1, alpha));
        }
    }

    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        double h = getHeight();
        if (h < 10) return;
        double x = getX() + h * .79, y = getY() + h * .79;
        SPlayerStyle.circle(x, y, h * .132, SPlayerStyle.a(SPlayerStyle.bright(), 1, getAlpha()));
        SPlayerStyle.circle(x, y, h * .095, SPlayerStyle.a(expired ? 0xEDA449 : platform.getBrandColor(), 1, getAlpha()));
    }

    /**
     * 当前是不是「网易云 + 已登录 + 会员」。
     *
     * <p>三个条件缺一不可：QQ 没有对应的会员字段，而 {@code CloudMusic.profile} 在切到别的
     * 来源之后仍然留着上一次的网易云资料，只看 profile 会让 QQ 来源下也挂着一枚网易云会员标。</p>
     */
    private static boolean isNeteaseVip() {
        return MusicServices.getCurrentPlatform() == MusicPlatform.NETEASE
                && CloudMusic.profile != null && CloudMusic.profile.isVipMember();
    }

    /**
     * 账号行右端会员徽标的文案；当前平台没有会员身份时返回 {@code null}（徽标不亮）。
     *
     * <p>网易云沿用 {@link #isNeteaseVip()}；汽水按账号权益取「SVIP」（vip_stage 含 svip）
     * 与「VIP」（其余会员档）；酷狗按四条产品线取最高的一级（超级 → 豪华 → 概念 → 畅听），
     * 判据在 {@link KuGouMusicService#membershipBadgeText()}。免费账号与未登录不亮——普通用户
     * 挂一枚「普通」标是噪音，账号身份这件事没有信息可说就不说。数据源全是 volatile 快照，
     * 每帧调用安全、不发请求。</p>
     */
    private static String membershipBadgeText() {
        MusicPlatform platform = MusicServices.getCurrentPlatform();
        if (platform == MusicPlatform.NETEASE) return isNeteaseVip() ? "VIP" : null;
        if (platform == MusicPlatform.QISHUI) {
            return QishuiMusicService.membershipBadgeText();
        }
        if (platform == MusicPlatform.KUGOU) {
            return KuGouMusicService.membershipBadgeText();
        }
        if (platform == MusicPlatform.BODIAN && BodianMusicService.isVipAccount()) return "VIP";
        return null;
    }
}
