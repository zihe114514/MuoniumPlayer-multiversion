package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.download.DownloadCatalog.Item;
import com.muoniumplayer.core.download.DownloadCatalog.Status;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.utils.logging.PrivateData;
import com.muoniumplayer.render.skija.SkijaGfx;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 一个组件绑定一行，滚动、刷新和筛选都不再丢掉进度和操作反馈。 */
final class DownloadManagerRow extends Panel {
    private final DownloadManagerOverlay owner;
    private final DownloadMotion motion = new DownloadMotion();
    private final Tween hover = new Tween(0, 165, SettingsMotion.EASE_OUT);
    private final Tween actionHover = new Tween(0, 125, SettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();
    private final Panel action;
    private Item item;
    private String info, detail, tip, label = "";
    private boolean disabled;
    private long now;
    private int slot;
    private boolean finishing;
    private long completedAt;
    private boolean small;

    DownloadManagerRow(DownloadManagerOverlay owner) {
        this.owner = owner;
        setClickable(false);
        setTooltip(() -> tip);
        action = new Panel() {
            @Override public void onRender(double mx, double my) {
                drawAction(testHovered(mx, my) && owner.interactive());
            }
        };
        addChild(action);
        action.useClickBounds();
        action.setShouldOverrideMouseCursor(true).setOnClickCallback((x, y, button) -> {
            if (button != 0 || !owner.interactive()) return false;
            // 只执行画面上确实显示的动作。下载恰好结束时，取消键不能变成卸载键。
            if (!label.equals(owner.actionText(item))) return true;
            press.trigger(frameNanos());
            owner.manage(item);
            return true;
        });
    }

    void bind(Item next, long time) {
        if (item != null && item.running() && DownloadMotion.ready(next.status())) {
            finishing = true;
            completedAt = time;
        } else if (!DownloadMotion.ready(next.status())) {
            finishing = false;
        }
        motion.sample(next.status(), next.progress(), time);
        item = next;
        disabled = item.disabled();
        detail = item.pendingRemoval() ? "等待全部实例退出后卸载"
                : disabled ? "已停用 · 不再自动下载" : item.detail();
        String location = item.location();
        tip = item.status() == Status.FAILED && !item.message().isBlank()
                ? PrivateData.redact(item.message()) : location == null ? "" : location;
        String scope = item.scope();
        info = (item.footprint() > 0 ? MediaCache.size(item.footprint()) : item.optional() ? "按需" : "基础")
                + (scope.isEmpty() ? "" : "  ·  " + scope);
    }

    boolean finishing(long time) { return finishing && time - completedAt < 960_000_000L; }

    private double exit;

    void layout(int index, double width, long time, boolean tasks) {
        now = time;
        slot = index;
        small = width < 490;
        exit = tasks && finishing ? NcmPromptMotion.reveal(completedAt + 710_000_000L, time, 250) : 0;
        setBounds(width, (small ? 98 : 88) * (1 - exit));
        motion.sample(item.status(), item.progress(), time);
        label = tasks && finishing ? "" : owner.actionText(item);
        action.setHidden(label.isEmpty());
        double w = small ? 84 : 104;
        action.setBounds(width - w - 12, small ? 11 : 26, w, small ? 31 : 35);
    }

    @Override protected boolean shouldClickChildren(double x, double y) {
        return owner.interactive() && testHovered(x, y);
    }

    @Override public void onRender(double mx, double my) {
        var p = NcmExpressivePalette.live();
        double t = owner.reveal(slot);
        setAlpha((float) (t * Math.max(0, 1 - exit * 2.5)));
        if (getAlpha() <= .001f) return;
        float alpha = getAlpha();
        double hot = hover.update(shouldClickChildren(mx, my) ? 1 : 0, now);
        double shift = (1 - t) * 10;
        double x = getX(), y = getY() + shift, w = getWidth(), h = (small ? 98 : 88) - shift;
        int tone = tone(p);
        double flash = motion.flash(now);
        fill(x, y, w, h, 15, a(mix(p.container(), tone, .055 * hot + .105 * flash), .95, alpha));
        stroke(x, y, w, h, 15, 1, a(tone, .055 + .22 * hot + .32 * flash, alpha));
        if (FontManager.pf34bold == null || FontManager.pf25 == null || FontManager.pf25bold == null) return;
        double r = small ? 14 : 19;
        double cx = x + 14 + r, cy = small ? y + 26 : y + 41;
        drawIcon(cx, cy, r, hot, tone, alpha);
        double left = small ? 51 : 66;
        double available = w - left - (label.isEmpty() ? 16 : action.getWidth() + 27);
        text(FontManager.pf34bold, item.name(), x + left,
                y + (small ? 26 : 21), Math.max(1, available), a(p.text(), 1, alpha));
        if (small) {
            left = 15;
            available = w - 30;
        }
        text(FontManager.pf25, detail, x + left, y + (small ? 52 : 44),
                Math.max(1, available), a(mix(p.muted(), p.text(), .12), 1, alpha));
        String state = disabled ? (item.pendingRemoval() ? "待卸载" : "已停用") : stateText(item.status());
        if (item.running() && item.progress() >= 0) state += "  " + Math.min(100, item.progress()) + "%";
        double baseline = y + (small ? 73 : 65);
        double stateWidth = FontManager.pf25bold.getStringWidthD(state);
        text(FontManager.pf25bold, state, x + left, baseline, Math.max(1, available), a(tone, 1, alpha));
        if (available > stateWidth + 42) {
            circle(x + left + stateWidth + 10, baseline, 1.5, a(p.muted(), .62, alpha));
            text(FontManager.pf25, info, x + left + stateWidth + 20, baseline,
                    available - stateWidth - 20, a(p.muted(), .92, alpha));
        }
        if (motion.visibility() > 0) drawBar(x + left, y + h - 8, w - left - 16, tone, alpha);
    }

    private void drawIcon(double cx, double cy, double r, double hot, int tone, float alpha) {
        double rise = motion.arrival(now);
        double size = r * (1 + hot * .06 + motion.flash(now) * .1);
        fill(cx - size, cy - size, size * 2, size * 2, r * .64 + hot * 4, a(tone, .13 + hot * .06, alpha));
        String glyph = switch (item.status()) {
            case INSTALLED -> SPlayerIcons.CHECK;
            case RESTART_REQUIRED -> SPlayerIcons.ROTATE_CW;
            case INSTALLING -> SPlayerIcons.LOADER;
            case FAILED -> SPlayerIcons.TRIANGLE_ALERT;
            case WAITING_NETWORK -> SPlayerIcons.CLOUD_OFF;
            case DOWNLOADING -> SPlayerIcons.DOWNLOAD;
            default -> DownloadManagerOverlay.icon(item.group());
        };
        if (disabled) glyph = SPlayerIcons.CIRCLE_CLOSE;
        SkijaGfx.pushMatrix();
        try {
            double bounce = item.status() == Status.DOWNLOADING ? Math.sin(now / 195_000_000.0) * 1.6 : 0;
            SkijaGfx.translate(cx, cy + bounce);
            if (item.status() == Status.INSTALLING) SkijaGfx.rotateZ((float) ((now / 2_400_000.0) % 360));
            SPlayerIcons.draw(glyph, 0, 0, size * (.78 + rise * .32), a(tone, .5 + .5 * rise, alpha));
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    private void drawBar(double x, double y, double w, int tone, float alpha) {
        alpha *= (float) motion.visibility();
        fill(x, y, w, 3, 1.5, a(tone, .14, alpha));
        if (motion.indeterminate()) {
            if (item.status() == Status.WAITING_NETWORK) return;
            double shift = .36 * (1 - Math.cos(now / 310_000_000.0));
            fill(x + w * shift, y, w * .28, 3, 1.5, a(tone, .90, alpha));
        } else if (motion.fraction() > 0) {
            double end = w * motion.fraction();
            fill(x, y, end, 3, 1.5, a(tone, .93, alpha));
            if (item.status() == Status.DOWNLOADING) {
                circle(x + end, y + 1.5, 3, a(tone, 1, alpha));
                circle(x + end, y + 1.5, 5 + Math.sin(now / 170_000_000.0), a(tone, .19, alpha));
            }
        }
    }

    private void drawAction(boolean over) {
        var p = NcmExpressivePalette.live();
        double hot = actionHover.update(over ? 1 : 0, now);
        double down = press.value(now);
        double w = action.getWidth(), h = action.getHeight();
        double x = action.getX(), y = action.getY();
        float alpha = action.getAlpha();
        boolean confirm = owner.confirming(item);
        boolean quiet = item.removable() && !disabled && !confirm;
        int color = confirm ? p.error() : quiet ? mix(p.muted(), p.error(), hot)
                : item.running() ? p.muted() : p.primary();
        double d = down * 2;
        fill(x + d, y + d, w - 2 * d, h - 2 * d, 10 + hot * 2,
                a(color, (quiet ? .075 : .135) + .075 * hot + .10 * down, alpha));
        if (confirm) fill(x + 10, y + h - 3, (w - 20) * owner.confirmRemaining(), 2, 1, a(color, .7, alpha));
        if (FontManager.pf25bold != null) textCentered(FontManager.pf25bold, label, x, y + h / 2 + down - hot * .6,
                w, a(color, 1, alpha));
    }

    private int tone(NcmExpressivePalette p) {
        if (disabled) return p.muted();
        return switch (item.status()) {
            case INSTALLED -> p.success();
            case FAILED -> p.error();
            case RESTART_REQUIRED, WAITING_NETWORK -> p.warning();
            case UNSUPPORTED -> p.muted();
            default -> p.primary();
        };
    }

    private static String stateText(Status status) {
        return switch (status) {
            case INSTALLED -> "已就绪";
            case DOWNLOADING -> "正在下载";
            case WAITING_NETWORK -> "等待网络";
            case INSTALLING -> "校验安装中";
            case RESTART_REQUIRED -> "重启生效";
            case FAILED -> "需要处理";
            case UNSUPPORTED -> "平台不支持";
            case NOT_INSTALLED -> "未安装";
        };
    }
}
