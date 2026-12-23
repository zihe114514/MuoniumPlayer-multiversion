package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.party.ui.PartyIcons;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 模态确认：确认之前不执行操作，取消与退场都不触发待执行回调。 */
public final class ConfirmationOverlay extends NCMPanel {
    private static final int MAX_MESSAGE_LINES = 8;
    private static final double MESSAGE_INSET = 40.0;
    private static final double MESSAGE_TOP = 156.0;

    private final String title;
    private final String message;
    private final String confirmText;
    private final Runnable onConfirm;
    private final boolean consent;
    /** 只读信息面板（如播放栏的「输出信息」）：正文按给定行原样排，底部只有「关闭」，不触发回调。 */
    private final String[] infoLines;
    private final java.util.BitSet noticeHeaders = new java.util.BitSet();
    private boolean noticeHistory;
    private int labelCount;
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
        Panel content = new Panel();
        labelCount = 0;
        setBeforeRenderCallback(() -> {
            presentation = TransitionCurveCache.MOTION.at(clock.tick());
            wrapMessage(Math.max(1, NcmExpressive.dialogWidth(this, 560) - MESSAGE_INSET * 2));
            if (noticeHistory) ensureLabels(content, messageLines.length);
        });
        Panel dialog = NcmExpressive.shell(this, 560,
                () -> MESSAGE_TOP + messageBlockHeight + actionReserve(NcmExpressive.dialogWidth(this, 560)) + 20,
                () -> presentation, this::cancel);
        NcmExpressive.header(dialog, this.infoLines != null ? PartyIcons.INFO : consent ? PartyIcons.SYNC : PartyIcons.WARNING,
                this::kickerLabel, () -> title, null);

        // 正文可滚动，矮视口下也能读完授权说明；按钮区始终独立留在底部。
        ScrollPanel body = new ScrollPanel();
        dialog.addChild(body);
        body.setAlignment(ScrollPanel.Alignment.VERTICAL).setScrollStrength(28).setIndicatorInsideViewport();
        body.setBeforeRenderCallback(() -> {
            double top = NcmExpressive.headerHeight(dialog) + 14;
            double available = Math.max(1, dialog.getHeight() - top - actionReserve(dialog.getWidth()));
            body.setBounds(Math.max(1, dialog.getWidth() - 48),
                    Math.max(1, available - (messageBlockHeight > available ? 40 : 0)));
            body.setPosition(24, top);
        });
        body.addChild(content);
        content.setBeforeRenderCallback(() -> content.setBounds(Math.max(1, body.getWidth()), messageBlockHeight));
        NcmExpressive.surface(content, 0, 0,
                content::getWidth, () -> messageBlockHeight, 20, () -> NcmExpressivePalette.live().container());
        // 信息面板的行数由调用方决定，不设 8 行上限；正文区本来就可滚动。
        int rowCount = this.infoLines == null ? MAX_MESSAGE_LINES : this.infoLines.length;
        ensureLabels(content, rowCount);
        Panel readControls = new Panel() {
            @Override
            protected boolean shouldClickChildren(double mouseX, double mouseY) {
                return getWidgetAlpha() > 0;
            }
        };
        dialog.addChild(readControls);
        readControls.setBeforeRenderCallback(() -> {
            boolean overflow = messageBlockHeight > body.getHeight() + 1;
            readControls.setPosition(Math.max(0, dialog.getWidth() - 108),
                    Math.max(0, dialog.getHeight() - actionReserve(dialog.getWidth()) - 36));
            readControls.setBounds(84, 36);
            readControls.setAlpha(overflow ? 1 : 0);
            readControls.setClickable(overflow);
        });
        NcmExpressive.hitSurface(readControls, () -> 0, () -> 0, () -> 36, () -> 36, 18,
                () -> NcmExpressivePalette.live().container(),
                () -> body.scrollToOffsetImmediately(body.targetScrollOffset - Math.max(24, body.getHeight() * .75)));
        NcmExpressive.icon(readControls, PartyIcons.CHEVRON_LEFT, NcmSheet.ICON_M,
                () -> 18, () -> 18, () -> NcmExpressivePalette.live().primary());
        NcmExpressive.hitSurface(readControls, () -> 44, () -> 0, () -> 36, () -> 36, 18,
                () -> NcmExpressivePalette.live().container(),
                () -> body.scrollToOffsetImmediately(body.targetScrollOffset + Math.max(24, body.getHeight() * .75)));
        NcmExpressive.icon(readControls, PartyIcons.CHEVRON_RIGHT, NcmSheet.ICON_M,
                () -> 62, () -> 18, () -> NcmExpressivePalette.live().primary());
        NcmExpressive.rule(dialog, () -> 24, () -> dialog.getHeight() - actionReserve(dialog.getWidth()) + 8,
                () -> dialog.getWidth() - 48, () -> NcmExpressivePalette.live().outline());
        if (this.infoLines != null) {
            // 信息面板：整行一颗「关闭」，没有第二个动作，也就没有任何可误触的确认。
            NcmExpressive.action(dialog, null, () -> "关闭", NcmExpressive.ActionStyle.NEUTRAL,
                    () -> 24, () -> dialog.getHeight() - 74, () -> dialog.getWidth() - 48,
                    () -> NcmExpressive.BUTTON_HEIGHT, this::cancel);
            return;
        }
        NcmExpressive.action(dialog, null,
                () -> "取消收藏歌曲？".equals(title) ? "保留收藏" : "取消", NcmExpressive.ActionStyle.NEUTRAL,
                () -> 24, () -> dialog.getWidth() < 420 ? dialog.getHeight() - 132 : dialog.getHeight() - 74,
                () -> dialog.getWidth() < 420 ? dialog.getWidth() - 48 : (dialog.getWidth() - 60) * .40,
                () -> NcmExpressive.BUTTON_HEIGHT, this::cancel);
        NcmExpressive.action(dialog, consent ? PartyIcons.SYNC : null, () -> confirmText,
                consent ? NcmExpressive.ActionStyle.PRIMARY : NcmExpressive.ActionStyle.DANGER,
                () -> dialog.getWidth() < 420 ? 24 : 36 + (dialog.getWidth() - 60) * .40,
                () -> dialog.getHeight() - 74,
                () -> dialog.getWidth() < 420 ? dialog.getWidth() - 48 : (dialog.getWidth() - 60) * .60,
                () -> NcmExpressive.BUTTON_HEIGHT, () -> resolve(true));
    }

    private void ensureLabels(Panel content, int count) {
        while (labelCount < count) {
            final int lineIndex = labelCount++;
            NcmExpressive.label(content,
                    () -> lineIndex < messageLines.length ? messageLines[lineIndex] : "", FontManager.pf32,
                    () -> 16, () -> 20 + lineIndex * lineHeight() + noticeSpacing(lineIndex),
                    () -> content.getWidth() - 32,
                    () -> noticeHeaders.get(lineIndex) ? NcmExpressivePalette.live().primary()
                            : NcmExpressivePalette.live().containerInk());
        }
    }

    private double noticeSpacing(int index) {
        if (!noticeHistory) return 0;
        int gaps = -1;
        for (int i = noticeHeaders.nextSetBit(0); i >= 0 && i <= index; i = noticeHeaders.nextSetBit(i + 1)) gaps++;
        return Math.max(0, gaps) * 14.0;
    }

    private static double actionReserve(double width) {
        return width < 420 ? 156 : 98;
    }

    /** 抬头那一行小字：信息面板、授权说明、普通确认各说各的。 */
    private String kickerLabel() {
        if (noticeHistory) return "本次运行 · 最近 12 条";
        if (this.infoLines != null) return "播放与输出";
        return this.consent ? "账号与隐私" : "操作确认";
    }

    private static double lineHeight() {
        return Math.max(24, (FontManager.pf32 == null ? 16 : FontManager.pf32.getFontHeight()) + 6);
    }

    private void wrapMessage(double contentWidth) {
        if (noticeHistory) {
            long revision = FontManager.pf32 == null ? -1 : FontManager.pf32.metricsRevision();
            if (wrappedFontRevision != revision || Math.abs(contentWidth - wrappedForWidth) >= .5) {
                wrappedForWidth = contentWidth;
                wrappedFontRevision = revision;
                noticeHeaders.clear();
                List<String> lines = new ArrayList<>();
                for (String notice : infoLines) {
                    if (notice.contains("\n")) noticeHeaders.set(lines.size());
                    Collections.addAll(lines, NcmExpressive.wrap(FontManager.pf32, notice, contentWidth));
                }
                messageLines = lines.toArray(new String[0]);
            }
            messageBlockHeight = messageLines.length * lineHeight() + noticeSpacing(messageLines.length) + 20;
            return;
        }
        if (this.infoLines != null) {
            // 信息面板：行由调用方断好，这里只量高度；行数不设上限，正文区本来就可滚动。
            messageLines = this.infoLines;
            messageBlockHeight = Math.max(48, messageLines.length * lineHeight() + 16);
            return;
        }
        boolean glyphsReady = FontManager.pf32 != null && FontManager.pf32.areGlyphsLoaded(message);
        long revision = FontManager.pf32 == null ? -1 : FontManager.pf32.metricsRevision();
        if (!wrappedWithLoadedGlyphs || wrappedFontRevision != revision || Math.abs(contentWidth - wrappedForWidth) >= .5) {
            wrappedForWidth = contentWidth;
            wrappedWithLoadedGlyphs = glyphsReady;
            wrappedFontRevision = revision;
            List<String> lines = new ArrayList<>();
            Collections.addAll(lines, NcmExpressive.wrap(FontManager.pf32, message, contentWidth));
            if (lines.isEmpty()) lines.add("");
            if (lines.size() > MAX_MESSAGE_LINES) {
                lines = new ArrayList<>(lines.subList(0, MAX_MESSAGE_LINES));
                String last = lines.get(MAX_MESSAGE_LINES - 1);
                lines.set(MAX_MESSAGE_LINES - 1, (FontManager.pf32 == null ? last
                        : FontManager.pf32.trim(last, Math.max(1, contentWidth - 16))) + "…");
            }
            messageLines = lines.toArray(new String[0]);
        }
        messageBlockHeight = Math.max(48, messageLines.length * lineHeight() + 16);
    }

    private void resolve(boolean confirmed) {
        if (resolved) return;
        resolved = true;
        clock.requestDismiss();
        if (confirmed && onConfirm != null) onConfirm.run();
    }
}
