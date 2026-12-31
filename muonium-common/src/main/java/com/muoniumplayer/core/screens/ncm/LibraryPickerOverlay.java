package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.screens.ncm.panels.PanelLoadingWidget;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 选择器在桌面等候时，游戏仍可逐帧绘制和处理取消。 */
final class LibraryPickerOverlay extends SPlayerDialog {
    private final LibraryFileDialog picker;
    private final String title;

    LibraryPickerOverlay(LibraryFileDialog picker, String title) {
        super(360);
        this.picker = picker;
        this.title = title;
    }

    @Override protected void build() {
        SPlayerButton cancel = SPlayerButton.pill(null, "取消", SPlayerButton.Variant.TERTIARY);
        SPlayerButton focus = SPlayerButton.pill(SPlayerIcons.EXTERNAL, "显示窗口", SPlayerButton.Variant.SECONDARY)
                .iconSize(px(16)).iconMotion(1, -1, 0);
        cancel.onPrimaryClick(this::requestClose);
        focus.onPrimaryClick(picker::focus);
        cancel.setBeforeRenderCallback(() -> layout(cancel, false));
        focus.setBeforeRenderCallback(() -> layout(focus, true));
        addChild(cancel, focus);
    }

    private void layout(SPlayerButton button, boolean focus) {
        double width = Math.max(2, dialogWidth() - INSET * 2 - px(10));
        double left = dialogX() + INSET + (focus ? width * .38 + px(10) : 0);
        button.setBounds(left, dialogY() + dialogHeight() - px(54), width * (focus ? .62 : .38), px(36));
        button.setAlpha(dialogAlpha());
    }

    @Override protected double measureHeight() {
        return px(146);
    }

    @Override protected void renderDialog(long now, float alpha) {
        double left = dialogX() + INSET;
        double width = dialogWidth() - 2 * INSET;
        double cy = dialogY() + px(30);
        PanelLoadingWidget.paintRotorArgb(left + px(9), cy, px(18),
                (now % 1_200_000_000L) * .00000030f, a(primary(), 1, alpha));
        text(textBase(true), title, left + px(30), cy, width - px(30), a(onSurface(), 1, alpha));
        if (dialogHeight() >= px(132))
            text(textSm(false), "请在文件选择窗口中完成操作", left, dialogY() + px(60),
                    width, a(onSurfaceVariant(), .9, alpha));
    }

    @Override protected void onCloseRequested() {
        picker.cancel();
    }
}
