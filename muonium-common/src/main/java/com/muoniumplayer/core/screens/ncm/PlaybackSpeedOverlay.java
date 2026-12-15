package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.PlaybackSpeed;
import com.muoniumplayer.core.ncm.music.PlaybackSpeedMath;
import com.muoniumplayer.core.rendering.font.CFontRenderer;

/**
 * 参考 SPlayer 的 {@code SpeedDialog.vue} 样式的「播放速度」对话框。
 */
public final class PlaybackSpeedOverlay extends SPlayerDialog {

    private static final double DESIGN_WIDTH = 440;
    private static final double PRESET_HEIGHT = SPlayerStyle.px(32);
    private static final double PRESET_GAP = SPlayerStyle.px(6);
    private static final double PRESET_RADIUS = SPlayerStyle.px(6);
    private static final double TRACK = SPlayerStyle.px(4);
    private static final double TRACK_HOVER = SPlayerStyle.px(6);
    private static final double THUMB = SPlayerStyle.px(14);
    private static final double SLIDER_HIT = SPlayerStyle.px(28);
    private static final double SWITCH_W = SPlayerStyle.px(40);
    private static final double SWITCH_H = SPlayerStyle.px(22);
    private static final double BUTTON_HEIGHT = SPlayerStyle.px(36);
    private static final double BUTTON_RADIUS = SPlayerStyle.px(6);
    private static final double TITLE_TOP = SPlayerStyle.px(16);
    private static final double TITLE_LINE = SPlayerStyle.px(28);
    private static final double TITLE_BOTTOM = SPlayerStyle.px(12);
    private static final double FOOTER_TOP = SPlayerStyle.px(12);
    private static final double FOOTER_BOTTOM = SPlayerStyle.px(16);
    private static final double GAP = SPlayerStyle.px(20);
    private static final double GAP_SPEED = SPlayerStyle.px(10);
    private static final double GAP_TIGHT = SPlayerStyle.px(8);
    private static final double REASON_LINE = SPlayerStyle.px(20);

    private float localSpeed = PlaybackSpeed.speed();
    private int localSemis = PlaybackSpeed.semitones();
    private boolean draggingSpeed;
    private boolean draggingPitch;

    private final SPlayerSettingsMotion.Tween pitchDim =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CARD_MS, SPlayerSettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Tween speedHover =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CHEVRON_MS, SPlayerSettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Tween pitchHover =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CHEVRON_MS, SPlayerSettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Tween switchHover =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.HOVER_MS, SPlayerSettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Tween switchKnob =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.SWITCH_MS, SPlayerSettingsMotion.SWITCH);
    private final SPlayerSettingsMotion.Tween switchTrack =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.SWITCH_MS, SPlayerSettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Tween resetHover =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.HOVER_MS, SPlayerSettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Tween[] presetHover = new SPlayerSettingsMotion.Tween[PlaybackSpeedMath.SPEED_PRESETS.length];

    private double contentLeft, contentRight;
    private double presetTop, speedSliderTop, switchTop, pitchLabelTop, pitchSliderTop, resetTop, resetLeft, resetWidth;
    private double mouseInX, mouseInY;
    private boolean blocked;

    public PlaybackSpeedOverlay() {
        super(DESIGN_WIDTH);
        for (int i = 0; i < this.presetHover.length; i++) {
            this.presetHover[i] = new SPlayerSettingsMotion.Tween(
                    0, SPlayerSettingsMotion.CHEVRON_MS, SPlayerSettingsMotion.EASE_OUT);
        }
    }

    @Override
    protected void build() {
        closeIcon(this::requestClose);
    }

    private static double labelLine() {
        return SPlayerStyle.px(20);
    }

    private static CloudMusic.SpeedUnavailable unavailable() {
        return CloudMusic.speedUnavailableNow();
    }

    @Override
    protected double measureHeight() {
        double title = TITLE_TOP + TITLE_LINE + TITLE_BOTTOM;
        double reason = unavailable() != null ? REASON_LINE + GAP_TIGHT : 0;
        double speed = labelLine() + GAP_SPEED + PRESET_HEIGHT + GAP_SPEED + SLIDER_HIT;
        double sync = SWITCH_H + SPlayerStyle.px(16);
        double pitch = labelLine() + GAP_TIGHT + SLIDER_HIT;
        // 音高只能近似时，音调行下面多一行说明（见 approximatedSemis）。
        double note = approximatedSemis() == null ? 0 : GAP_TIGHT + REASON_LINE;
        return title + reason + speed + GAP + sync + GAP + pitch + note
                + FOOTER_TOP + BUTTON_HEIGHT + FOOTER_BOTTOM;
    }

    /**
     * 这一组「速度 × 音调」的音高保不住精确值时，返回它实际会落到的半音数；保得住时返回 {@code null}。
     *
     * <p>本项目的伸缩层只到 [0.5, 2.0]：给定音调后，速度只有在它的 0.5～2 倍之间才保得住音高。
     * 「2× + 降 12 半音」这种组合够不着，音高只能取可达范围里离目标最近的一个（见
     * {@link PlaybackSpeedMath#compose}）。SPlayer 用的引擎没有这个限制，所以它的对话框不需要这一行。</p>
     *
     * <p>纯计算，不看正在播的 deck：拖动过程中就能告诉用户「松手后会落在哪」。同步关着时音高本来
     * 就跟着速度走，那是预期的磁带效果，不算近似。</p>
     */
    private Integer approximatedSemis() {
        if (!PlaybackSpeed.isPitchSynced()) return null;
        PlaybackSpeedMath.Engine engine = PlaybackSpeedMath.compose(
                this.localSpeed, this.localSemis, true, 1f, 1f, true, 1f, 1f);
        if (!engine.pitchApproximated) return null;
        return PlaybackSpeedMath.ratioToSemitones(engine.pitchRatio);
    }

    @Override
    protected void clickDialog(double mouseX, double mouseY, int mouseButton) {
        if (mouseButton != 0) {
            super.clickDialog(mouseX, mouseY, mouseButton);
            return;
        }
        double x = mouseX - getX();
        double y = mouseY - getY();
        this.mouseInX = x;
        this.mouseInY = y;
        if (this.blocked) {
            super.clickDialog(mouseX, mouseY, mouseButton);
            return;
        }

        double width = presetWidth();
        for (int i = 0; i < PlaybackSpeedMath.SPEED_PRESETS.length; i++) {
            double left = contentLeft + i * (width + PRESET_GAP);
            if (inside(x, y, left, presetTop, width, PRESET_HEIGHT)) {
                this.localSpeed = PlaybackSpeedMath.SPEED_PRESETS[i];
                PlaybackSpeed.setSpeed(this.localSpeed);
                return;
            }
        }
        if (inside(x, y, contentLeft, speedSliderTop, contentRight - contentLeft, SLIDER_HIT)) {
            this.draggingSpeed = true;
            this.localSpeed = speedFromX(x);
            return;
        }
        if (inside(x, y, contentRight - SWITCH_W, switchTop, SWITCH_W, SWITCH_H)) {
            PlaybackSpeed.setPitchSynced(!PlaybackSpeed.isPitchSynced());
            return;
        }
        if (PlaybackSpeed.isPitchSynced()
                && inside(x, y, contentLeft, pitchSliderTop, contentRight - contentLeft, SLIDER_HIT)) {
            this.draggingPitch = true;
            this.localSemis = semisFromX(x);
            return;
        }
        if (inside(x, y, resetLeft, resetTop, resetWidth, BUTTON_HEIGHT)) {
            PlaybackSpeed.reset();
            this.localSpeed = PlaybackSpeed.speed();
            this.localSemis = PlaybackSpeed.semitones();
            return;
        }
        super.clickDialog(mouseX, mouseY, mouseButton);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        this.mouseInX = mouseX - getX();
        this.mouseInY = mouseY - getY();
        boolean down = Mouse.isButtonDown(0);
        if (this.draggingSpeed) {
            if (TouchGestures.get().isVerticalDrag()) {
                this.draggingSpeed = false;
                this.localSpeed = PlaybackSpeed.speed();
            } else if (down) {
                this.localSpeed = speedFromX(this.mouseInX);
            } else {
                this.draggingSpeed = false;
                PlaybackSpeed.setSpeed(this.localSpeed);
            }
        }
        if (this.draggingPitch) {
            if (TouchGestures.get().isVerticalDrag()) {
                this.draggingPitch = false;
                this.localSemis = PlaybackSpeed.semitones();
            } else if (down) {
                this.localSemis = semisFromX(this.mouseInX);
            } else {
                this.draggingPitch = false;
                PlaybackSpeed.setSemitones(this.localSemis);
            }
        }
        super.onRender(mouseX, mouseY);
    }

    /**
     * 退场开始：把还在拖的那一个滑块结算掉。
     *
     * <p>拖动中只改本地值、松手才写进 {@link PlaybackSpeed}（参考 SPlayer 的
     * {@code @drag-end}）。ESC、点遮罩、右上角叉、宿主关闭都算「松手」——用户已经看见
     * 滑块停在那个位置上了，关掉之后却弹回原值才是错的。</p>
     */
    @Override
    protected void onCloseRequested() {
        if (this.draggingSpeed) {
            this.draggingSpeed = false;
            PlaybackSpeed.setSpeed(this.localSpeed);
        }
        if (this.draggingPitch) {
            this.draggingPitch = false;
            PlaybackSpeed.setSemitones(this.localSemis);
        }
    }

    private static boolean inside(double x, double y, double left, double top, double width, double height) {
        return x >= left && x <= left + width && y >= top && y <= top + height;
    }

    private double presetWidth() {
        int count = PlaybackSpeedMath.SPEED_PRESETS.length;
        return (contentRight - contentLeft - PRESET_GAP * (count - 1)) / count;
    }

    private float speedFromX(double x) {
        double ratio = clamp01((x - contentLeft) / Math.max(1.0, contentRight - contentLeft));
        return PlaybackSpeedMath.sanitizeSpeed(
                (float) (PlaybackSpeedMath.MIN_SPEED + ratio * (PlaybackSpeedMath.MAX_SPEED - PlaybackSpeedMath.MIN_SPEED)));
    }

    private int semisFromX(double x) {
        double ratio = clamp01((x - contentLeft) / Math.max(1.0, contentRight - contentLeft));
        int span = PlaybackSpeedMath.MAX_SEMITONES - PlaybackSpeedMath.MIN_SEMITONES;
        return PlaybackSpeedMath.sanitizeSemitones(
                Math.round(PlaybackSpeedMath.MIN_SEMITONES + ratio * span));
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    @Override
    protected void renderDialog(long now, float alpha) {
        NcmExpressivePalette palette = NcmExpressivePalette.live();
        CloudMusic.SpeedUnavailable unavailable = unavailable();
        this.blocked = unavailable != null;
        if (!this.draggingSpeed) this.localSpeed = PlaybackSpeed.speed();
        if (!this.draggingPitch) this.localSemis = PlaybackSpeed.semitones();
        boolean synced = PlaybackSpeed.isPitchSynced();

        this.contentLeft = dialogX() + INSET;
        this.contentRight = dialogX() + dialogWidth() - INSET;
        double left = this.contentLeft;
        double right = this.contentRight;
        double width = right - left;

        SPlayerStyle.text(SPlayerStyle.textLg(), "播放速度", left, dialogY() + TITLE_TOP + TITLE_LINE * .5,
                width - SPlayerStyle.px(32), SPlayerStyle.a(palette.text(), 1.0, alpha));

        double y = dialogY() + TITLE_TOP + TITLE_LINE + TITLE_BOTTOM;
        if (this.blocked) {
            SPlayerStyle.text(SPlayerStyle.textSm(false), unavailable.reason(), left, y + REASON_LINE * .5,
                    width, SPlayerStyle.a(palette.warning(), 1.0, alpha));
            y += REASON_LINE + GAP_TIGHT;
        }

        double labelCy = y + labelLine() * .5;
        SPlayerStyle.text(SPlayerStyle.textSm(false), "速度", left, labelCy, width,
                SPlayerStyle.a(palette.text(), 1.0, alpha));
        String speedText = PlaybackSpeedMath.formatSpeed(this.localSpeed);
        CFontRenderer valueFont = SPlayerStyle.textSm(false);
        SPlayerStyle.text(valueFont, speedText, right - valueFont.getStringWidthD(speedText), labelCy, width,
                SPlayerStyle.a(palette.primary(), 1.0, alpha));
        y += labelLine() + GAP_SPEED;

        this.presetTop = y;
        drawPresets(now, alpha, palette);
        y += PRESET_HEIGHT + GAP_SPEED;

        this.speedSliderTop = y;
        drawSlider(now, alpha, palette, y, false);
        y += SLIDER_HIT + GAP;

        this.switchTop = y;
        double textCy = y + SWITCH_H * .5 - SPlayerStyle.px(8);
        SPlayerStyle.text(SPlayerStyle.textSm(false), "音调同步", left, textCy,
                width - SWITCH_W - GAP_TIGHT, SPlayerStyle.a(palette.text(), 1.0, alpha));
        SPlayerStyle.text(SPlayerStyle.textXs(false), "变速时保持原音调", left, textCy + SPlayerStyle.px(16),
                width - SWITCH_W - GAP_TIGHT, SPlayerStyle.a(palette.muted(), .70, alpha));
        drawSwitch(now, alpha, palette, right - SWITCH_W, y, synced);
        y += SWITCH_H + SPlayerStyle.px(16) + GAP;

        this.pitchLabelTop = y;
        drawPitch(now, alpha, palette, y, synced);

        this.resetTop = dialogY() + dialogHeight() - FOOTER_BOTTOM - BUTTON_HEIGHT;
        this.resetWidth = SPlayerStyle.px(72);
        this.resetLeft = right - this.resetWidth;
        drawReset(now, alpha, palette);
    }

    private void drawPresets(long now, float alpha, NcmExpressivePalette palette) {
        int count = PlaybackSpeedMath.SPEED_PRESETS.length;
        double width = presetWidth();
        CFontRenderer font = SPlayerStyle.textSm(false);
        for (int i = 0; i < count; i++) {
            float preset = PlaybackSpeedMath.SPEED_PRESETS[i];
            double px = contentLeft + i * (width + PRESET_GAP);
            boolean active = PlaybackSpeedMath.sameSpeed(preset, this.localSpeed);
            boolean hover = !this.blocked && inside(mouseInX, mouseInY, px, presetTop, width, PRESET_HEIGHT);
            double h = this.presetHover[i].update(hover ? 1 : 0, now);
            SPlayerStyle.fill(px, presetTop, width, PRESET_HEIGHT, PRESET_RADIUS,
                    active ? SPlayerStyle.a(palette.primary(), .16 + .06 * h, alpha)
                            : SPlayerStyle.a(palette.text(), .08 * h, alpha));
            if (active) {
                SPlayerStyle.stroke(px, presetTop, width, PRESET_HEIGHT, PRESET_RADIUS, SPlayerStyle.px(1),
                        SPlayerStyle.a(palette.primary(), .15 + .06 * h, alpha));
            }
            SPlayerStyle.textCentered(font, PlaybackSpeedMath.formatPreset(preset), px,
                    presetTop + PRESET_HEIGHT * .5, width,
                    SPlayerStyle.a(active ? palette.primary() : palette.text(), this.blocked ? .45 : 1.0, alpha));
        }
    }

    /** 参考 SPlayer 的 {@code SSlider}：轨道、填充、滑块、气泡；{@code centerFill} 从中心向两侧填。 */
    private void drawSlider(long now, float alpha, NcmExpressivePalette palette, double top, boolean centerFill) {
        double ratio = centerFill ? ratioPitch() : ratioSpeed();
        boolean disabled = this.blocked || (centerFill && !PlaybackSpeed.isPitchSynced());
        SPlayerSettingsMotion.Tween hover = centerFill ? this.pitchHover : this.speedHover;
        boolean dragging = centerFill ? this.draggingPitch : this.draggingSpeed;
        boolean over = !disabled && inside(mouseInX, mouseInY, contentLeft, top, contentRight - contentLeft, SLIDER_HIT);
        double shown = hover.update(dragging || over ? 1 : 0, now);
        double trackH = TRACK + (TRACK_HOVER - TRACK) * shown;
        double cy = top + SLIDER_HIT * .5;
        double span = contentRight - contentLeft;
        int fillColor = SPlayerStyle.a(palette.primary(), disabled ? .40 : 1.0, alpha);
        int trackColor = SPlayerStyle.a(palette.text(), .12, alpha);

        SPlayerStyle.fill(contentLeft, cy - trackH * .5, span, trackH, trackH * .5, trackColor);
        if (centerFill) {
            double mid = contentLeft + span * .5;
            double at = contentLeft + span * ratio;
            SPlayerStyle.fill(mid - SPlayerStyle.px(1), cy - (TRACK + SPlayerStyle.px(6)) * .5,
                    SPlayerStyle.px(2), TRACK + SPlayerStyle.px(6), SPlayerStyle.px(1),
                    SPlayerStyle.a(palette.text(), .20, alpha));
            SPlayerStyle.fill(Math.min(mid, at), cy - trackH * .5, Math.abs(at - mid), trackH, trackH * .5, fillColor);
        } else {
            SPlayerStyle.fill(contentLeft, cy - trackH * .5, span * ratio, trackH, trackH * .5, fillColor);
        }
        SPlayerStyle.circle(contentLeft + span * ratio, cy, THUMB * .5, fillColor);

        if (shown > .003) {
            String text = centerFill ? PlaybackSpeedMath.formatSemitones(this.localSemis)
                    : PlaybackSpeedMath.formatSpeed(this.localSpeed);
            CFontRenderer font = SPlayerStyle.textXs(true);
            double w = font.getStringWidthD(text) + SPlayerStyle.px(16);
            double h = SPlayerStyle.px(22);
            double bx = Math.max(contentLeft, Math.min(contentLeft + span * ratio - w * .5, contentRight - w));
            double by = top - SPlayerStyle.px(8) - h + SPlayerStyle.px(4) * (1 - shown);
            SPlayerStyle.fill(bx, by + SPlayerStyle.px(2), w, h, SPlayerStyle.px(8),
                    SPlayerStyle.a(0x000000, .12 * shown, alpha));
            SPlayerStyle.fill(bx, by, w, h, SPlayerStyle.px(8),
                    SPlayerStyle.a(palette.container(), shown, alpha));
            SPlayerStyle.stroke(bx, by, w, h, SPlayerStyle.px(8), SPlayerStyle.px(1),
                    SPlayerStyle.a(palette.outline(), .30 * shown, alpha));
            SPlayerStyle.text(font, text, bx + SPlayerStyle.px(8), by + h * .5, w - SPlayerStyle.px(16),
                    SPlayerStyle.a(palette.text(), shown, alpha));
        }
    }

    private void drawPitch(long now, float alpha, NcmExpressivePalette palette, double top, boolean synced) {
        double dim = this.pitchDim.update(synced ? 0 : 1, now);
        float ink = (float) ((this.blocked ? .45 : 1.0) * (1 - dim * .5));
        double labelCy = top + labelLine() * .5;
        SPlayerStyle.text(SPlayerStyle.textSm(false), "音调", contentLeft, labelCy, contentRight - contentLeft,
                SPlayerStyle.a(palette.text(), ink, alpha));
        String text = PlaybackSpeedMath.formatSemitones(this.localSemis);
        CFontRenderer font = SPlayerStyle.textSm(false);
        SPlayerStyle.text(font, text, contentRight - font.getStringWidthD(text), labelCy,
                contentRight - contentLeft, SPlayerStyle.a(palette.primary(), ink, alpha));
        this.pitchSliderTop = top + labelLine() + GAP_TIGHT;
        drawSlider(now, alpha, palette, this.pitchSliderTop, true);

        // 音高只能近似时说清楚落在哪：不说的话，用户选了「降 12 半音」却听到别的，只能以为功能坏了。
        Integer actual = approximatedSemis();
        if (actual != null) {
            String note = "这组速度与音调超出了保音调的范围，实际音调 " + PlaybackSpeedMath.formatSemitones(actual);
            SPlayerStyle.text(SPlayerStyle.textXs(false), note, contentLeft,
                    this.pitchSliderTop + SLIDER_HIT + GAP_TIGHT + REASON_LINE * .5, contentRight - contentLeft,
                    SPlayerStyle.a(palette.warning(), this.blocked ? .6 : 1.0, alpha));
        }
    }

    /** 参考 SPlayer 的 {@code SSwitch}：胶囊轨道 + 圆形滑块。 */
    private void drawSwitch(long now, float alpha, NcmExpressivePalette palette, double x, double y, boolean on) {
        boolean hover = !this.blocked && inside(mouseInX, mouseInY, x, y, SWITCH_W, SWITCH_H);
        double h = this.switchHover.update(hover ? 1 : 0, now);
        double slid = this.switchKnob.update(on ? 1 : 0, now);
        double tinted = this.switchTrack.update(on ? 1 : 0, now);
        double squashed = hover && Mouse.isButtonDown(0) ? 1 : 0;
        SPlayerStyle.fill(x, y, SWITCH_W, SWITCH_H, SWITCH_H * .5,
                SPlayerStyle.a(SPlayerStyle.mix(palette.text(), palette.primary(), tinted),
                        .20 + .60 * tinted + .04 * h, alpha));
        double size = SPlayerStyle.px(16) + SPlayerStyle.px(4) * squashed;
        SPlayerStyle.circle(x + SPlayerStyle.px(3) + size * .5 + (SWITCH_W - size - SPlayerStyle.px(6)) * slid,
                y + SWITCH_H * .5, size * .5, SPlayerStyle.a(0xFFFFFF, 1.0, alpha));
    }

    /** 参考 SPlayer 的 {@code SButton secondary}。 */
    private void drawReset(long now, float alpha, NcmExpressivePalette palette) {
        boolean idle = PlaybackSpeed.isIdentity();
        boolean hover = !this.blocked && !idle
                && inside(mouseInX, mouseInY, resetLeft, resetTop, resetWidth, BUTTON_HEIGHT);
        double h = this.resetHover.update(hover ? 1 : 0, now);
        SPlayerStyle.fill(resetLeft, resetTop, resetWidth, BUTTON_HEIGHT, BUTTON_RADIUS,
                SPlayerStyle.a(palette.text(), (.12 + .06 * h) * (idle ? .5 : 1.0), alpha));
        SPlayerStyle.textCentered(SPlayerStyle.textSm(false), "重置", resetLeft,
                resetTop + BUTTON_HEIGHT * .5, resetWidth,
                SPlayerStyle.a(palette.text(), idle || this.blocked ? .45 : 1.0, alpha));
    }

    private double ratioSpeed() {
        double span = PlaybackSpeedMath.MAX_SPEED - PlaybackSpeedMath.MIN_SPEED;
        return clamp01((this.localSpeed - PlaybackSpeedMath.MIN_SPEED) / span);
    }

    private double ratioPitch() {
        int span = PlaybackSpeedMath.MAX_SEMITONES - PlaybackSpeedMath.MIN_SEMITONES;
        return clamp01((this.localSemis - PlaybackSpeedMath.MIN_SEMITONES) / (double) span);
    }
}
