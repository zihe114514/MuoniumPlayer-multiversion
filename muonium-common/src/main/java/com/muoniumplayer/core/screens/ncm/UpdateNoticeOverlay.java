package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.update.UpdateChecker;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaShapes;
import java.net.URI;
import static com.muoniumplayer.core.screens.ncm.AnnouncementButton.Style;
import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/**
 * 主菜单更新提示的 Skija 本体；宿主只转发尺寸、输入与关闭结果。
 *
 * <p>普通更新可无限暂缓；关键更新每个版本最多暂缓
 * {@link UpdateChecker#MAX_SKIP_COUNT} 次。只有按钮与 ESC 消费一次额度，遮罩只吞点击。
 * 额度用尽后只有下载主行动，打开浏览器或复制地址也不能收起提示。</p>
 */
public final class UpdateNoticeOverlay extends NCMPanel {

    private static final String PARAGRAPH_BREAK = "\n";
    private static final double LINE = UpdateNoticeLayout.LINE;
    private final boolean networkFailure;
    private final boolean forcedUpdate;
    private final NcmExpressiveLayout layout = new NcmExpressiveLayout();
    private final SheetClock clock = new SheetClock();
    private final Tween versionHover = new Tween(0, 180, SettingsMotion.CSS_EASE);
    private final SPlayerSettingsMotion.Press pulse = new SPlayerSettingsMotion.Press();
    private Panel dialog, header, version, bodyContent, footer;
    private ScrollPanel bodyViewport;
    private AnnouncementButton primary, secondary, copy;
    private LoaderPromotionCard promotion;
    private UpdateNoticeLayout box;
    private boolean closing, resolved, retryPending;
    private double presentation;
    private long now, feedbackStart, retryStart;
    private String status, detail, policy;
    private int remaining;
    private boolean warning;
    private String wrappedSource;
    private double wrappedForWidth;
    private CFontRenderer wrappedFont;
    private long wrappedFontRevision;
    private boolean wrappedWithLoadedGlyphs;
    private String[] bodyLines = new String[0];

    public UpdateNoticeOverlay() {
        networkFailure = UpdateChecker.state() == UpdateChecker.STATE_CHECK_FAILED;
        forcedUpdate = !networkFailure && UpdateChecker.mustUpdate();
    }

    @Override
    protected boolean isDismissing() {
        return closing;
    }

    public boolean shouldClose() {
        return clock.isGone();
    }

    /** 下载（未锁定时）与重试成功可以收起，不消费暂缓额度。 */
    public void cancel() {
        if (forcedUpdate || resolved) return;
        resolved = true;
        closing = true;
        clock.requestDismiss();
    }

    /** 包括退场期间重复 ESC 在内，一次收起请求最多扣一次额度。 */
    public void dismissForNow() {
        if (forcedUpdate || resolved) return;
        if (!networkFailure) UpdateChecker.noteSkippedOnce();
        cancel();
    }

    public void handleEscape() {
        dismissForNow();
    }

    public boolean blocksClosing() {
        return forcedUpdate;
    }

    /**
     * 独立宿主传入的滚轮量是 0，沿现有 compat 累加器读一次；未来宿主显式转发时不再读它。
     * 控件树不分发同一格滚轮多次，退场时只清掉输入，不让它留给回到的主菜单。
     */
    @Override
    public void renderWidget(double mouseX, double mouseY, int dWheel) {
        int wheel = dWheel == 0 ? Mouse.getDWheel() : dWheel;
        layout.render(this, mouseX, mouseY, wheel, (x, y, input) -> {
            super.renderWidget(x, y, 0);
            if (!closing && input != 0 && bodyViewport != null) bodyViewport.forwardWheel(input);
        });
    }

    @Override
    public void onMouseClickReceived(double mouseX, double mouseY, int button) {
        layout.dispatch(this, mouseX, mouseY, button, (x, y, input) -> super.onMouseClickReceived(x, y, input));
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        layout.dispatch(this, mouseX, mouseY, dWheel, (x, y, input) -> super.onDWheelReceived(x, y, input));
    }

    @Override
    public void onInit() {
        setBeforeRenderCallback(() -> {
            now = frameNanos();
            presentation = TransitionCurveCache.MOTION.at(clock.tick());
        });
        dialog = NcmExpressive.shell(this, 640, () -> 480, () -> presentation, null);
        setOnClickCallback((x, y, button) -> true);
        dialog.setBeforeRenderCallback(this::layoutDialog);
        if (!networkFailure && UpdateChecker.isCritical()) remaining = UpdateChecker.remainingSkips();
        policy = buildPolicy();
        header = new Panel() {
            @Override public void onRender(double mx, double my) { drawHeader(); }
        };
        dialog.addChild(header);
        if (!networkFailure) {
            promotion = new LoaderPromotionCard(false);
            dialog.addChild(promotion);
        }
        header.setClickable(false);
        if (!networkFailure) {
            version = new Panel() {
                @Override public void onRender(double mx, double my) {
                    drawVersions(testHovered(mx, my));
                }
            };
            dialog.addChild(version);
            version.setClickable(false).setTooltip(() -> UpdateChecker.currentVersion() + " → " + UpdateChecker.latestVersion());
        }
        bodyViewport = new ScrollPanel();
        dialog.addChild(bodyViewport);
        bodyViewport.setAlignment(ScrollPanel.Alignment.VERTICAL).setSpacing(0)
                .setScrollStrength(42).setIndicatorInsideViewport();
        bodyContent = new Panel() {
            @Override public void onRender(double mx, double my) { drawNotes(); }
        };
        bodyViewport.addChild(bodyContent);
        bodyContent.setClickable(false);
        footer = new Panel() {
            @Override public void onRender(double mx, double my) { drawFeedback(); }
        };
        dialog.addChild(footer);
        footer.setClickable(false).setTooltip(() -> status == null ? policy : detail);
        copy = new AnnouncementButton(footer, NcmExpressive::labelFont, Style.LINK, SPlayerIcons.COPY,
                () -> box.iconOnly() ? "" : "复制链接", this::copyPage);
        copy.setTooltip(() -> networkFailure ? "复制更新页地址" : "复制下载链接");
        if (!forcedUpdate) {
            secondary = new AnnouncementButton(footer, NcmExpressive::labelFont, Style.SECONDARY,
                    networkFailure ? SPlayerIcons.CHECK : SPlayerIcons.CLOCK,
                    () -> networkFailure ? "知道了" : "稍后更新", this::dismissForNow);
        }
        primary = new AnnouncementButton(footer, NcmExpressive::actionFont, Style.DONE,
                networkFailure ? SPlayerIcons.REFRESH : SPlayerIcons.DOWNLOAD,
                () -> networkFailure ? (retryPending ? "检查中" : "重新检查") : "前往下载",
                () -> { if (networkFailure) beginRetry(); else openDownloadPage(); });
    }

    private void layoutDialog() {
        pollRetry();
        double width = UpdateNoticeLayout.width(getWidth());
        wrapBody(width - 2 * UpdateNoticeLayout.inset(width) - 10);
        double inset = UpdateNoticeLayout.inset(width);
        double extra = promotion == null ? 0 : promotion.place(inset, 0, width - 2 * inset, getHeight());
        box = UpdateNoticeLayout.fit(width, getHeight() - extra, bodyLines.length, networkFailure, forcedUpdate);
        dialog.setBounds(width, box.height() + extra);
        if (extra > 0) promotion.setPosition(inset, box.height() - box.footer() + 6);
        dialog.center();
        dialog.setPosition(dialog.getRelativeX(), dialog.getRelativeY() + 20 * (1 - presentation));
        dialog.setAlpha((float) presentation);
        double pad = box.pad(), inner = box.inner();
        header.setBounds(pad, 0, inner, box.heading());
        if (version != null) {
            version.setHidden(box.versions() == 0);
            version.setBounds(pad, box.heading(), inner, box.versions());
            version.setAlpha((float) clock.layer(.05, .68));
        }
        bodyViewport.setBounds(pad, box.top(), inner, box.viewport());
        bodyViewport.setAlpha((float) clock.layer(.12, .79));
        bodyContent.setBounds(inner, Math.max(1, bodyLines.length) * LINE + UpdateNoticeLayout.NOTES_PADDING);
        footer.setBounds(pad, box.height() + extra - box.footer(), inner, box.footer());
        footer.setAlpha((float) clock.layer(.16, .84));
        double y = box.buttonTop();
        copy.place(now, 0, y, box.copyWidth(), 38);
        if (secondary != null) secondary.place(now, box.secondaryX(), y, box.actionWidth(), 38);
        primary.place(now, box.primaryX(), y + (box.stacked() ? 44 : 0), box.primaryWidth(), 38);
        primary.angle = retryPending ? ((now - retryStart) / 2_500_000.0) % 360 : 0;
    }

    private void drawHeader() {
        var p = NcmExpressivePalette.live();
        float alpha = header.getAlpha();
        double x = header.getX(), cy = header.getY() + box.heading() / 2;
        boolean small = box.heading() < 70;
        double r = small ? 17 : 22;
        double t = clock.layer(0, .72);
        int tone = networkFailure || UpdateChecker.isCritical() ? p.warning() : p.primary();
        fill(x, cy - r, 2 * r, 2 * r, 13, a(tone, .14, alpha));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(x + r, cy);
            SkijaGfx.rotateZ((float) (-18 * (1 - t) + 6 * pulse.value(now)));
            String icon = networkFailure ? SPlayerIcons.CLOUD_OFF : forcedUpdate ? SPlayerIcons.LOCK : SPlayerIcons.SPARKLES;
            SPlayerIcons.draw(icon, 0, 0, r * (1 + .1 * pulse.value(now)), a(tone, t, alpha));
        } finally {
            SkijaGfx.popMatrix();
        }
        String title = networkFailure ? "无法检查更新" : forcedUpdate ? "需要更新才能继续"
                : UpdateChecker.isCritical() ? "发现关键更新" : "发现新版本";
        double left = x + 2 * r + 12;
        double limit = box.inner() - (left - x);
        write(small ? FontManager.pf34bold : NcmExpressive.dialogTitleFont(), title,
                left, cy - (small ? 0 : 10), limit, a(p.text(), 1, alpha));
        if (!small) write(NcmExpressive.captionFont(), "MuoniumPlayer  ·  " + UpdateChecker.channel(),
                left, cy + 14, limit, a(p.muted(), 1, alpha));
        if (!networkFailure) {
            double baseline = bodyViewport.getY() - 17;
            write(NcmExpressive.labelFont(), "更新说明", x, baseline, box.inner(), a(p.text(), 1, alpha));
            if (small && box.inner() > 160) {
                textRight(box.versions() == 0 ? UpdateChecker.latestVersion() : UpdateChecker.channel(), x + box.inner(), baseline, box.inner() - 88, a(p.muted(), 1, alpha));
            }
        }
    }

    private void drawVersions(boolean hovered) {
        var p = NcmExpressivePalette.live();
        float alpha = version.getAlpha();
        double hot = versionHover.update(hovered || primary.isHovering() ? 1 : 0, now);
        double t = clock.layer(.06, .86);
        double x = version.getX(), y = version.getY() + (1 - t) * 7;
        double w = box.inner(), h = box.versions(), cx = x + w / 2, cy = y + h / 2;
        boolean shortRow = h < 62;
        SkijaShapes.roundedRectGradient(x, y, w, h, 15, a(p.container(), .95, alpha),
                a(mix(p.container(), p.primary(), .115 + .065 * hot), .95, alpha), true);
        stroke(x, y, w, h, 15, 1, a(p.primary(), .12 + .14 * hot, alpha));
        double gap = w > 430 ? 78 : 24;
        double column = w / 2 - gap - 10;
        for (int i = 0; i < 2; i++) {
            double left = i == 0 ? x + 10 : cx + gap;
            if (!shortRow) centered(NcmExpressive.captionFont(), i == 0 ? "当前版本" : "最新版本",
                    left, cy - 15, column, a(p.muted(), 1, alpha));
            String value = i == 0 ? UpdateChecker.currentVersion() : UpdateChecker.latestVersion();
            centered(shortRow || column < 105 ? FontManager.pf34bold : NcmExpressive.titleFont(),
                    value.isEmpty() ? "获取中…" : value, left, cy + (shortRow ? 0 : 11),
                    column, a(i == 0 ? p.text() : p.primary(), 1, alpha));
        }
        double swing = pulse.value(now);
        if (w > 430) for (int i = -12; i <= 12; i++) {
            if (Math.abs(i) < 4) continue;
            double wave = Math.sin(.93 * i + 5 * t + hot * 2 + swing);
            double size = 3 + t * wave * wave * (15 - Math.abs(i)) * (1 + hot + swing);
            fill(cx + i * 5 - 1, cy - size / 2, 2.4, size, 1.2, a(p.primary(), .55, alpha));
        }
        SPlayerIcons.draw(SPlayerIcons.CHEVRON_RIGHT, cx + hot * 3 - (1 - t) * 8, cy, 23, a(p.primary(), t, alpha));
    }

    private void drawNotes() {
        float alpha = bodyContent.getAlpha();
        var p = NcmExpressivePalette.live();
        double offset = bodyViewport.actualScrollOffset;
        int first = Math.max(0, (int) (offset / LINE) - 1);
        int last = Math.min(bodyLines.length, (int) Math.ceil((offset + box.viewport()) / LINE) + 1);
        for (int i = first; i < last; i++) {
            double rise = clock.layer(.12 + Math.min(i, 4) * .04, .85);
            write(wrappedFont, bodyLines[i], bodyContent.getX(), bodyContent.getY() + 4 + (i + .5) * LINE
                    + (1 - rise) * 6, wrappedForWidth, a(mix(p.text(), p.muted(), .32), rise, alpha));
        }
    }

    private void drawFeedback() {
        var p = NcmExpressivePalette.live();
        float alpha = footer.getAlpha();
        double x = footer.getX(), y = footer.getY(), width = box.inner();
        double overflow = bodyContent.getHeight() - box.viewport();
        double scroll = bodyViewport.actualScrollOffset;
        int clear = p.surface() & 0xFFFFFF;
        if (scroll > 0) SkijaShapes.roundedRectGradient(x, bodyViewport.getY(), width, 12, 0,
                a(clear, Math.min(1, scroll / 12), alpha), clear, false);
        if (overflow > scroll) SkijaShapes.roundedRectGradient(x, bodyViewport.getY() + box.viewport() - 16,
                width, 16, 0, clear, a(clear, Math.min(1, (overflow - scroll) / 16), alpha), false);
        fill(x, y, width, 1, 0, a(p.text(), .08, alpha));
        if (overflow > 0) fill(x, y, width * scroll / overflow, 2, 1, a(p.primary(), .72, alpha));
        long elapsed = now - feedbackStart;
        if (status != null && !retryPending && elapsed >= 3_200_000_000L) status = null;
        double enter = status == null ? 0 : NcmPromptMotion.reveal(feedbackStart, now, 155);
        double fade = retryPending ? 1 : 1 - NcmPromptMotion.reveal(feedbackStart + 3_000_000_000L, now, 200);
        double amount = enter * fade;
        double cy = y + box.buttonTop() / 2;
        // 文案错开淡入淡出，避免复制回执和暂缓提示叠字。
        if (amount < .5) {
            int color = UpdateChecker.isCritical() && !networkFailure ? p.warning() : p.muted();
            String icon = forcedUpdate ? SPlayerIcons.LOCK : SPlayerIcons.INFO;
            float ink = (float) (alpha * (1 - 2 * amount));
            hint(icon, policy, cy - amount * 10, color, ink);
            if (remaining > 0 && width > 340) {
                for (int i = 0; i < UpdateChecker.MAX_SKIP_COUNT; i++) {
                    double rise = clock.layer(.15 + i * .06, .93);
                    double left = x + width - 17 - (UpdateChecker.MAX_SKIP_COUNT - 1 - i) * 22;
                    fill(left, cy - 2, 17 * rise, 4, 2, a(color, i < remaining ? .88 : .18, ink));
                }
            }
        }
        if (amount > .5) hint(retryPending ? SPlayerIcons.REFRESH : warning ? SPlayerIcons.TRIANGLE_ALERT : SPlayerIcons.CHECK,
                status, cy + (1 - amount) * 10, warning ? p.warning() : retryPending ? p.primary() : p.success(),
                (float) (alpha * (2 * amount - 1)));
    }

    private void hint(String icon, String message, double cy, int color, float alpha) {
        double x = footer.getX();
        SPlayerIcons.draw(icon, x + 8, cy, 15, a(color, 1, alpha));
        write(NcmExpressive.captionFont(), message, x + 23, cy, box.inner() - 23, a(color, 1, alpha));
    }

    private static void write(CFontRenderer font, String value, double x, double cy, double width, int ink) {
        if (font != null && width > 0) text(font, value, x, cy, width, ink);
    }

    private static void centered(CFontRenderer font, String value, double x, double cy, double width, int ink) {
        if (font != null && width > 0) textCentered(font, value, x, cy, width, ink);
    }

    private static void textRight(String value, double right, double cy, double width, int ink) {
        var font = NcmExpressive.captionFont();
        if (font != null) write(font, value, right - Math.min(width, font.getStringWidthD(value)), cy, width, ink);
    }

    private String buildBody() {
        if (networkFailure) return "连续 " + UpdateChecker.failureCount() + " 次启动未能获取版本信息。"
                + PARAGRAPH_BREAK + "请检查网络、代理或 DNS 设置，也可以复制链接手动查看更新。";
        String notes = UpdateChecker.releaseNotes();
        return notes == null || notes.isBlank() ? "这个版本暂未提供更新说明。" : notes;
    }

    private String buildPolicy() {
        if (networkFailure) return "检查失败不影响当前版本的使用";
        if (forcedUpdate) return "暂缓次数已用完，请装好新版本再进游戏";
        if (UpdateChecker.isCritical()) return "此版本还能暂缓 " + remaining + " 次";
        return "本次更新不强制，可以稍后安装";
    }

    /** 原文、宽度、字形就绪与字体度量共同作键；异步清单与换字体都能立即重排。 */
    private void wrapBody(double contentWidth) {
        String source = buildBody();
        CFontRenderer font = NcmExpressive.bodyFont();
        boolean glyphsReady = font != null && font.areGlyphsLoaded(source);
        long revision = font == null ? -1 : font.metricsRevision();
        if (!wrappedWithLoadedGlyphs || glyphsReady != wrappedWithLoadedGlyphs
                || !source.equals(wrappedSource) || Math.abs(contentWidth - wrappedForWidth) >= .5
                || font != wrappedFont || revision != wrappedFontRevision) {
            wrappedForWidth = contentWidth;
            wrappedSource = source;
            wrappedWithLoadedGlyphs = glyphsReady;
            wrappedFont = font;
            wrappedFontRevision = revision;
            bodyLines = wrapParagraphs(source, contentWidth, font);
        }
    }

    private static String[] wrapParagraphs(String source, double contentWidth, CFontRenderer font) {
        return UpdateNoticeText.wrap(source.split(PARAGRAPH_BREAK, -1), contentWidth, font);
    }

    private void feedback(String message, String tooltip, boolean alert) {
        status = message;
        detail = tooltip;
        warning = alert;
        feedbackStart = frameNanos();
        pulse.trigger(feedbackStart);
    }

    private void copyPage() {
        String page = networkFailure ? UpdateChecker.DOWNLOAD_PAGE : UpdateChecker.downloadPage();
        KeyboardUtils.setClipboardString(page);
        feedback("链接已复制", page, false);
    }

    /** 重试只有 UpdateChecker 的判重入口能发起；等待期间不叠检查线程。 */
    private void beginRetry() {
        if (resolved) return;
        if (retryPending || !UpdateChecker.retryCheck()) {
            feedback("检查仍在进行中", "请等待本次检查完成", false);
            return;
        }
        retryPending = true;
        retryStart = frameNanos();
        feedback("正在检查更新…", "正在重新获取版本信息", false);
    }

    private void pollRetry() {
        if (!retryPending || resolved) return;
        int now = UpdateChecker.state();
        if (now == UpdateChecker.STATE_UNKNOWN) return;
        if (now == UpdateChecker.STATE_CHECK_FAILED) {
            retryPending = false;
            feedback("连接失败，请稍后重试", "请检查网络、代理或 DNS 设置", true);
            return;
        }
        retryPending = false;
        UpdateChecker.allowNoticeAgain();
        cancel();
    }

    private void openDownloadPage() {
        String page = UpdateChecker.downloadPage();
        if (isAllowedAndBrowsable(page)) {
            if (forcedUpdate) {
                feedback("已打开下载页，请安装新版本", page, false);
                return;
            }
            cancel();
            return;
        }
        KeyboardUtils.setClipboardString(page);
        feedback("浏览器未打开，链接已复制", page, true);
    }

    /** 沿用已有浏览器兼容链路，不引入新的宿主或加载器调用。 */
    private static boolean isAllowedAndBrowsable(String page) {
        if (!UpdateChecker.isAllowedPage(page)) return false;
        try {
            Class<?> desktopClass = Class.forName("java.awt.Desktop");
            Object desktop = desktopClass.getMethod("getDesktop").invoke(null);
            desktopClass.getMethod("browse", URI.class).invoke(desktop, new URI(page));
            return true;
        } catch (Throwable ignored) {
        }
        try {
            return com.muoniumplayer.compat.lwjgl2.Sys.openURL(page);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
