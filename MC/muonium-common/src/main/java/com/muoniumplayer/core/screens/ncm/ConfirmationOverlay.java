package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.party.ui.PartyIcons;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 模态确认：确认之前不执行操作，取消与退场都不触发待执行回调。 */
public final class ConfirmationOverlay extends NCMPanel {
    private final String title;
    private final String message;
    private final String confirmText;
    private final Runnable onConfirm;
    private final boolean consent;
    /** 只读信息面板（如播放栏的「输出信息」）：正文按给定行原样排，底部只有「关闭」，不触发回调。 */
    private final String[] infoLines;
    private final java.util.BitSet noticeHeaders = new java.util.BitSet();
    private boolean noticeHistory;
    private CFontRenderer wrappedFont;
    private boolean resolved;
    private final NcmExpressiveLayout layout = new NcmExpressiveLayout();
    private final SheetClock clock = new SheetClock();
    private double presentation;
    private String[] messageLines = new String[0];
    private double wrappedForWidth = -1.0;
    private double messageBlockHeight = 48.0;
    private boolean wrappedWithLoadedGlyphs;
    private long wrappedFontRevision = -1;

    public ConfirmationOverlay(String title, String message, String confirmText, Runnable onConfirm) {
        this(title, message, confirmText, onConfirm, null);
    }

    private ConfirmationOverlay(String title, String message, String confirmText, Runnable onConfirm,
                                String[] infoLines) {
        this.title = title == null ? "请确认操作" : title;
        this.message = message == null ? "此操作无法直接撤销。" : message;
        this.confirmText = confirmText == null ? "确认" : confirmText;
        this.onConfirm = onConfirm;
        this.consent = "我已了解，开启".equals(this.confirmText);
        this.infoLines = infoLines;
    }

    static ConfirmationOverlay notices(List<String> notices) {
        ConfirmationOverlay overlay = info("最近提醒", notices);
        overlay.noticeHistory = true;
        return overlay;
    }

    /** 只读信息默认按原行展示，最近提醒另按可用宽度排版。 */
    public static ConfirmationOverlay info(String title, List<String> lines) {
        return new ConfirmationOverlay(title, "", "关闭", null,
                lines == null ? new String[0] : lines.toArray(new String[0]));
    }

    @Override
    protected boolean isDismissing() {
        return clock.isDismissing();
    }

    public boolean shouldClose() {
        return clock.isGone();
    }

    public void cancel() {
        resolve(false);
    }

    @Override
    public void renderWidget(double mouseX, double mouseY, int dWheel) {
        layout.render(this, mouseX, mouseY, dWheel, (x, y, wheel) -> {
            super.renderWidget(x, y, 0);
            if (wheel != 0 && !isDismissing()) super.onDWheelReceived(x, y, wheel);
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
        boolean readOnly = infoLines != null;
        boolean unlike = "取消收藏".equals(confirmText);
        boolean danger = !readOnly && !consent && (unlike || destructive(title, confirmText));
        String icon = noticeHistory ? SPlayerIcons.HISTORY : readOnly ? SPlayerIcons.INFO
                : consent ? SPlayerIcons.LOCK : unlike ? SPlayerIcons.HEART_OFF
                : danger ? SPlayerIcons.TRIANGLE_ALERT : SPlayerIcons.CHECK_SQUARE;
        setBeforeRenderCallback(() -> {
            presentation = TransitionCurveCache.MOTION.at(clock.tick());
            wrapMessage(Math.max(1, width() - 88));
        });
        Panel dialog = NcmExpressive.shell(this, readOnly ? 618 : 526,
                () -> headingHeight() + Math.min(324, messageBlockHeight) + actionReserve(),
                () -> presentation, this::cancel);
        useClickBounds();
        dialog.useClickBounds();
        new PlayerPromptHeader(dialog, this::headingHeight, icon, () -> title, this::kickerLabel,
                () -> danger ? NcmExpressivePalette.live().error() : NcmExpressivePalette.live().primary(), null);

        ScrollPanel body = new ScrollPanel();
        body.setAlignment(ScrollPanel.Alignment.VERTICAL).setScrollStrength(32).setIndicatorInsideViewport();
        body.setBeforeRenderCallback(() -> {
            double available = dialog.getHeight() - headingHeight() - actionReserve();
            body.setBounds(24, headingHeight(), Math.max(1, dialog.getWidth() - 48), Math.max(1, available));
            body.setAlpha((float) clock.layer(.06, .74));
        });
        Panel content = new Panel() {
            @Override public void onRender(double mx, double my) {
                var p = NcmExpressivePalette.live();
                if (wrappedFont == null) return;
                double y = getY() + 16 + lineHeight() * .5;
                int headers = -1;
                for (int i = 0; i < messageLines.length; i++) {
                    boolean heading = noticeHeaders.get(i);
                    if (heading && ++headers > 0) {
                        SPlayerStyle.fill(getX() + 16, y - 6, getWidth() - 32, 1, 0,
                                SPlayerStyle.a(p.text(), .085, getAlpha()));
                        y += 14;
                    }
                    if (y > body.getY() + body.getHeight() + lineHeight()) break;
                    if (y > body.getY() - lineHeight()) {
                        double rise = clock.layer(.08 + Math.min(4, i) * .055, .87);
                        SPlayerStyle.text(wrappedFont, messageLines[i], getX() + 16, y + (1 - rise) * 7,
                                wrappedForWidth, SPlayerStyle.a(heading ? p.primary() : p.containerInk(), rise, getAlpha()));
                    }
                    y += lineHeight();
                }
            }
        };
        // 底色固定在视口，正文和长授权说明可以完整滚动。
        Panel plate = new Panel() {
            @Override public void onRender(double mx, double my) {
                var p = NcmExpressivePalette.live();
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), 15,
                        SPlayerStyle.a(p.container(), .95, getAlpha()));
            }
        };
        dialog.addChild(plate, body);
        plate.setClickable(false).setBeforeRenderCallback(() -> plate.setBounds(24, headingHeight(),
                Math.max(1, dialog.getWidth() - 48), Math.max(1, dialog.getHeight() - headingHeight() - actionReserve())));
        body.addChild(content);
        content.setClickable(false).setBeforeRenderCallback(() -> content.setBounds(body.getWidth(), messageBlockHeight));

        Panel footer = new Panel();
        dialog.addChild(footer);
        footer.setClickable(false).setBeforeRenderCallback(() -> {
            footer.setBounds(24, dialog.getHeight() - actionReserve(), dialog.getWidth() - 48, actionReserve());
            footer.setAlpha((float) clock.layer(.16, .88));
        });
        var prev = new AnnouncementButton(footer, NcmExpressive::labelFont, AnnouncementButton.Style.CLOSE,
                SPlayerIcons.CHEVRON_UP, () -> "", () -> page(body, -1));
        var next = new AnnouncementButton(footer, NcmExpressive::labelFont, AnnouncementButton.Style.CLOSE,
                SPlayerIcons.CHEVRON_DOWN, () -> "", () -> page(body, 1));
        prev.setTooltip("向上翻页");
        next.setTooltip("向下翻页");
        prev.setBeforeRenderCallback(() -> placeArrow(prev, body, 0));
        next.setBeforeRenderCallback(() -> placeArrow(next, body, 36));
        if (!readOnly) {
            NcmExpressive.action(footer, null, () -> unlike ? "保留收藏" : "取消",
                    NcmExpressive.ActionStyle.NEUTRAL, () -> footer.getWidth() - confirmWidth() - cancelWidth() - 10,
                    this::buttonTop, this::cancelWidth, () -> 40, this::cancel);
        }
        NcmExpressive.action(footer, readOnly || consent || danger ? null : PartyIcons.CHECK,
                () -> confirmText, readOnly ? NcmExpressive.ActionStyle.NEUTRAL
                        : danger ? NcmExpressive.ActionStyle.DANGER : NcmExpressive.ActionStyle.PRIMARY,
                () -> footer.getWidth() - confirmWidth(), this::buttonTop, this::confirmWidth, () -> 40,
                () -> { if (readOnly) cancel(); else resolve(true); });
    }

    static boolean destructive(String title, String action) {
        return title.contains("清空") || title.contains("移除") || title.contains("删除")
                || action.contains("取消收藏") || action.contains("移除") || action.contains("删除")
                || action.contains("清空") || action.contains("恢复") || action.contains("取消订阅");
    }

    private double width() { return NcmExpressive.dialogWidth(this, infoLines != null ? 618 : 526); }
    private double headingHeight() { return getHeight() < 330 ? 64 : 84; }
    private boolean extraRow() {
        return infoLines == null && width() - 58 - confirmWidth() - cancelWidth() < 80
                && messageBlockHeight > Math.min(324, getHeight() - 30 - headingHeight() - 77);
    }
    private double actionReserve() { return extraRow() ? 110 : 77; }
    private double buttonTop() { return actionReserve() - 60; }
    private double confirmWidth() {
        double room = width() - 48;
        if (infoLines != null) return Math.min(116, room * .6);
        return Math.max(1, Math.min(consent ? 172 : 140, (room - 10) * (consent ? .65 : .58)));
    }
    private double cancelWidth() { return Math.max(1, Math.min(106, width() - 58 - confirmWidth())); }

    private void placeArrow(AnnouncementButton button, ScrollPanel body, double x) {
        boolean show = messageBlockHeight > body.getHeight() + 1;
        button.place(SPlayerStyle.frameNanos(), x, extraRow() ? 7 : 21, show ? 32 : 0, show ? 32 : 0);
        button.setClickable(show);
        button.setAlpha(show ? 1 : 0);
    }

    private void page(ScrollPanel body, int direction) {
        body.scrollToOffsetImmediately(body.targetScrollOffset + direction * Math.max(24, body.getHeight() * .75));
    }

    private String kickerLabel() {
        if (noticeHistory) return "本次运行 · 最近 12 条";
        if (infoLines != null) return "播放与输出";
        if (consent) return "网易云音乐 · 账号与隐私";
        return "取消收藏".equals(confirmText) ? "我的收藏" : "操作确认";
    }

    private static double lineHeight() { return 25; }

    private void wrapMessage(double contentWidth) {
        CFontRenderer font = FontManager.pf32;
        long revision = font == null ? -1 : font.metricsRevision();
        if (wrappedWithLoadedGlyphs && wrappedFont == font && wrappedFontRevision == revision
                && Math.abs(contentWidth - wrappedForWidth) < .5) return;
        wrappedForWidth = contentWidth;
        wrappedFont = font;
        wrappedFontRevision = revision;
        wrappedWithLoadedGlyphs = font != null;
        noticeHeaders.clear();
        List<String> lines = new ArrayList<>();
        int headers = 0;
        for (String line : infoLines == null ? new String[]{message} : infoLines) {
            if (line == null) continue;
            if (noticeHistory && line.contains("\n")) {
                noticeHeaders.set(lines.size());
                headers++;
            }
            if (font != null && !font.areGlyphsLoaded(line)) wrappedWithLoadedGlyphs = false;
            if (line.isEmpty()) lines.add("");
            else Collections.addAll(lines, NcmExpressive.wrap(font, line, contentWidth));
        }
        messageLines = lines.toArray(new String[0]);
        messageBlockHeight = Math.max(1, messageLines.length) * lineHeight() + Math.max(0, headers - 1) * 14 + 32;
    }

    private void resolve(boolean confirmed) {
        if (resolved) return;
        resolved = true;
        clock.requestDismiss();
        if (confirmed && onConfirm != null) onConfirm.run();
    }
}
